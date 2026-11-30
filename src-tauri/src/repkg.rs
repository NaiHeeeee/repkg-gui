use chrono::{DateTime, Utc};
use fs2::FileExt;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashSet;
use std::fs;
use std::io::{self, BufRead, Read, Seek, SeekFrom, Write};
use std::path::{Component, Path, PathBuf};
use std::process::Command;

#[derive(Serialize, Deserialize)]
pub struct ExtractOptions {
    pub output: String,
    pub folder_name: Option<String>,
    pub only_images: bool,
    pub single_dir: bool,
    pub no_tex_convert: bool,
    pub overwrite: bool,
}

const MEDIA_EXTENSIONS: &[&str] = &[
    "png", "jpg", "jpeg", "gif", "mp4", "webm", "bmp", "tif", "tiff", "webp", "avi", "mov", "mkv",
];

#[tauri::command]
pub async fn extract_pkg(
    tasks: tauri::State<'_, crate::ActiveTasks>,
    input: String,
    options: ExtractOptions,
) -> Result<ExtractionResult, String> {
    let guard = tasks.start();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = guard;
        extract_package(&get_repkg_path()?, &input, &options, &recovery_store()?)
    })
    .await
    .map_err(|error| error.to_string())?
}

#[tauri::command]
pub(crate) async fn retry_extract_recovery(
    tasks: tauri::State<'_, crate::ActiveTasks>,
    path: String,
) -> Result<RecoveryReport, String> {
    let guard = tasks.start();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = guard;
        let output = Path::new(&path);
        let canonical = output.canonicalize().map_err(|error| output_error(output, error))?;
        let store = recovery_store()?;
        let _lock = OutputPublishLock::acquire(&store)?;
        recover_pending_publications(&canonical, &store)
    })
    .await
    .map_err(|error| error.to_string())?
}

struct OutputPublishLock {
    _thread_guard: std::sync::MutexGuard<'static, ()>,
    file: fs::File,
}

impl OutputPublishLock {
    fn acquire(store: &Path) -> Result<Self, String> {
        static PUBLISH_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
        let thread_guard = PUBLISH_LOCK.lock().map_err(|error| error.to_string())?;
        let lock_path = store.join("publish.lock");
        let file = fs::OpenOptions::new()
            .create(true)
            .truncate(false)
            .read(true)
            .write(true)
            .open(&lock_path)
            .map_err(|error| output_error(&lock_path, error))?;
        file.lock_exclusive()
            .map_err(|error| output_error(&lock_path, error))?;
        Ok(Self {
            _thread_guard: thread_guard,
            file,
        })
    }
}

impl Drop for OutputPublishLock {
    fn drop(&mut self) {
        let _ = FileExt::unlock(&self.file);
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
struct FileVersion {
    digest: [u8; 32],
    len: u64,
    modified: Option<std::time::SystemTime>,
    #[cfg(windows)]
    file_id: Option<(u32, u64)>,
}

fn file_version(path: &Path) -> io::Result<FileVersion> {
    let mut file = fs::File::open(path)?;
    let metadata = file.metadata()?;
    let len = metadata.len();
    #[cfg(windows)]
    let file_id = {
        use std::os::windows::io::AsRawHandle;
        use windows_sys::Win32::Storage::FileSystem::{
            GetFileInformationByHandle, BY_HANDLE_FILE_INFORMATION,
        };
        let mut info: BY_HANDLE_FILE_INFORMATION = unsafe { std::mem::zeroed() };
        let ok = unsafe { GetFileInformationByHandle(file.as_raw_handle(), &mut info) };
        (ok != 0).then(|| {
            (
                info.dwVolumeSerialNumber,
                ((info.nFileIndexHigh as u64) << 32) | (info.nFileIndexLow as u64),
            )
        })
    };
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 256 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }

    Ok(FileVersion {
        digest: hasher.finalize().into(),
        len,
        modified: metadata.modified().ok(),
        #[cfg(windows)]
        file_id,
    })
}

const BACKUP_PREFIX: &str = ".repkg-backup-";

fn create_private_directory(path: &Path) -> Result<(), String> {
    let mut builder = fs::DirBuilder::new();
    builder.recursive(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        builder.mode(0o700);
    }
    builder.create(path).map_err(|error| output_error(path, error))?;
    let metadata = fs::symlink_metadata(path).map_err(|error| output_error(path, error))?;
    if !metadata.is_dir() {
        return Err(format!("无效的事务记录目录: {}", path.display()));
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        use windows_sys::Win32::Storage::FileSystem::FILE_ATTRIBUTE_REPARSE_POINT;
        if metadata.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0 {
            return Err(format!("事务记录目录已重定向: {}", path.display()));
        }
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        if metadata.permissions().mode() & 0o022 != 0 {
            return Err(format!("事务记录目录可由其他用户写入: {}", path.display()));
        }
    }
    Ok(())
}

fn recovery_store() -> Result<PathBuf, String> {
    let app = dirs::data_local_dir().ok_or("无法获取用户本地数据目录")?.join("repkg-gui");
    create_private_directory(&app)?;
    let store = app.join("publish-journals");
    create_private_directory(&store)?;
    store.canonicalize().map_err(|error| output_error(&store, error))
}

fn publication_path_key(path: &Path) -> PathBuf {
    #[cfg(windows)]
    {
        PathBuf::from(crate::workshop_preview::clean_windows_path(path).to_lowercase())
    }
    #[cfg(not(windows))]
    {
        path.to_path_buf()
    }
}

fn registry_path(store: &Path, output: &Path) -> PathBuf {
    let key = publication_path_key(output);
    let digest = Sha256::digest(key.as_os_str().as_encoded_bytes());
    store.join(format!("{digest:x}"))
}

const REGISTRY_OUTPUT: &str = "output.json";

fn read_registry_output(store: &Path, directory: &Path) -> Result<Option<PathBuf>, String> {
    let index = directory.join(REGISTRY_OUTPUT);
    match fs::symlink_metadata(&index) {
        Ok(metadata) if metadata.is_file() => (),
        Ok(_) => return Err(format!("事务索引不是普通文件: {}", index.display())),
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(output_error(&index, error)),
    }
    let file = fs::File::open(&index).map_err(|error| output_error(&index, error))?;
    let output: PathBuf = serde_json::from_reader(file)
        .map_err(|error| format!("无法读取事务索引 {}: {error}", index.display()))?;
    if output.is_absolute()
        && publication_path_key(&registry_path(store, &output)) == publication_path_key(directory)
    {
        Ok(Some(output))
    } else {
        Err(format!("事务索引与输出路径不匹配: {}", index.display()))
    }
}

fn write_registry_output(directory: &Path, output: &Path) -> Result<(), String> {
    let index = directory.join(REGISTRY_OUTPUT);
    let mut staged = tempfile::NamedTempFile::new_in(directory)
        .map_err(|error| output_error(&index, error))?;
    serde_json::to_writer(&mut staged, output)
        .map_err(|error| format!("无法写入事务索引 {}: {error}", index.display()))?;
    staged.as_file().sync_all().map_err(|error| output_error(&index, error))?;
    staged.persist(&index).map_err(|error| output_error(&index, error.error))?;
    Ok(())
}

fn registered_logs(store: &Path, output: &Path) -> Result<PathBuf, String> {
    let directory = registry_path(store, output);
    create_private_directory(&directory)?;
    if read_registry_output(store, &directory)?.is_none() {
        write_registry_output(&directory, output)?;
    }
    Ok(directory)
}

fn remove_empty_registry(directory: &Path) -> Result<(), String> {
    let entries = match fs::read_dir(directory) {
        Ok(entries) => entries,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(output_error(directory, error)),
    };
    for entry in entries {
        let entry = entry.map_err(|error| output_error(directory, error))?;
        if entry.file_name() != REGISTRY_OUTPUT {
            return Ok(());
        }
    }
    remove_if_present(&directory.join(REGISTRY_OUTPUT))?;
    match fs::remove_dir(directory) {
        Ok(()) => Ok(()),
        Err(error) if matches!(error.kind(), io::ErrorKind::DirectoryNotEmpty | io::ErrorKind::NotFound) => Ok(()),
        Err(error) => Err(output_error(directory, error)),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractionResult {
    output: String,
    recovery_conflicts: Vec<RecoveryConflict>,
    cleanup_warnings: Vec<String>,
    unreadable_logs: Vec<UnreadableLog>,
    skipped_paths: Vec<PathBuf>,
    published_files: usize,
}

#[derive(Serialize)]
struct RecoveryConflict {
    target: PathBuf,
    backup: Option<PathBuf>,
    message: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct UnreadableLog {
    path: PathBuf,
    message: String,
    blocked_paths: Option<Vec<PathBuf>>,
}

#[derive(Default, Serialize)]
pub(crate) struct RecoveryReport {
    #[serde(rename = "recoveryConflicts")]
    conflicts: Vec<RecoveryConflict>,
    #[serde(rename = "cleanupWarnings")]
    cleanup: Vec<String>,
    #[serde(rename = "unreadableLogs")]
    unreadable: Vec<UnreadableLog>,
}

struct PublishJournal {
    output: PathBuf,
    backup_dir: PathBuf,
    log_path: PathBuf,
    log: fs::File,
    scope: fs::File,
    created_dirs: Vec<PathBuf>,
    next_backup_id: usize,
    blocked: Vec<PathBuf>,
    skipped: Vec<PathBuf>,
    published: usize,
}

#[derive(Serialize, Deserialize)]
struct BackupRecord {
    id: usize,
    version: FileVersion,
}

#[derive(Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "snake_case")]
enum PublishRecord {
    Registered { output: PathBuf },
    Write {
        target: PathBuf,
        backup: Option<BackupRecord>,
        version: FileVersion,
    },
    Resolved { indices: Vec<usize> },
    Committed,
}

#[derive(Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "snake_case")]
enum ScopeRecord {
    Registered { output: PathBuf },
    Target { path: PathBuf },
    Committed,
}

fn write_publish_record(log: &mut fs::File, record: &impl Serialize) -> io::Result<()> {
    let mut line = serde_json::to_vec(record)?;
    line.push(b'\n');
    log.write_all(&line)?;
    log.sync_all()
}

impl PublishJournal {
    fn new(output: &Path, registry: &Path) -> Result<Self, String> {
        let backup_dir = tempfile::Builder::new()
            .prefix(BACKUP_PREFIX)
            .tempdir_in(output)
            .map_err(|error| output_error(output, error))?;
        let log_path = registry.join(backup_dir.path().file_name().unwrap()).with_extension("jsonl");
        let mut log = fs::File::create_new(&log_path)
            .map_err(|error| output_error(&log_path, error))?;
        let canonical = output.canonicalize().map_err(|error| output_error(output, error))?;
        let scope_path = log_path.with_extension("scope");
        let mut scope = fs::File::create_new(&scope_path)
            .map_err(|error| output_error(&scope_path, error))?;
        write_publish_record(&mut scope, &ScopeRecord::Registered { output: canonical.clone() })
            .map_err(|error| output_error(&scope_path, error))?;
        write_publish_record(&mut log, &PublishRecord::Registered { output: canonical })
            .map_err(|error| output_error(&log_path, error))?;
        Ok(Self {
            output: output.to_path_buf(),
            backup_dir: backup_dir.keep(),
            log_path,
            log,
            scope,
            created_dirs: Vec::new(),
            next_backup_id: 0,
            blocked: Vec::new(),
            skipped: Vec::new(),
            published: 0,
        })
    }

    fn append(&mut self, record: &PublishRecord) -> Result<(), String> {
        write_publish_record(&mut self.log, record).map_err(|error| output_error(&self.log_path, error))
    }

    fn record_write(
        &mut self,
        target: &Path,
        backup: Option<BackupRecord>,
        version: &FileVersion,
    ) -> Result<(u64, u64), String> {
        let offset = self.log.stream_position()
            .map_err(|error| output_error(&self.log_path, error))?;
        let relative = target.strip_prefix(&self.output).map_err(|error| error.to_string())?;
        let scope_offset = self.scope.stream_position()
            .map_err(|error| output_error(&self.log_path.with_extension("scope"), error))?;
        write_publish_record(&mut self.scope, &ScopeRecord::Target { path: relative.to_path_buf() })
            .map_err(|error| output_error(&self.log_path.with_extension("scope"), error))?;
        self.append(&PublishRecord::Write {
            target: relative.to_path_buf(),
            backup,
            version: version.clone(),
        })?;
        Ok((offset, scope_offset))
    }

    fn discard_write(&mut self, (offset, scope_offset): (u64, u64)) -> Result<(), String> {
        truncate_publish_log(&mut self.log, offset)
            .map_err(|error| output_error(&self.log_path, error))?;
        truncate_publish_log(&mut self.scope, scope_offset)
            .map_err(|error| output_error(&self.log_path.with_extension("scope"), error))
    }

    fn commit(mut self) -> Result<Vec<String>, String> {
        self.append(&PublishRecord::Committed)?;
        let scope_warning = write_publish_record(&mut self.scope, &ScopeRecord::Committed)
            .err().map(|error| output_error(&self.log_path.with_extension("scope"), error));
        drop(self.log);
        drop(self.scope);
        let mut warnings = match recover_publication(&self.output, &self.log_path, None) {
            Ok(report) => report.cleanup,
            Err(error) => vec![error],
        };
        warnings.extend(scope_warning);
        Ok(warnings)
    }

    fn rollback(self) -> Result<(), String> {
        drop(self.log);
        drop(self.scope);
        let result = recover_publication(&self.output, &self.log_path, None);
        for dir in self.created_dirs.into_iter().rev() {
            let _ = fs::remove_dir(&dir);
        }
        let report = result?;
        if report.conflicts.is_empty() && report.cleanup.is_empty() {
            Ok(())
        } else {
            let mut errors = report.conflicts.into_iter().map(|conflict| {
                match conflict.backup {
                    Some(backup) => format!(
                        "{}（备份: {}）",
                        conflict.message,
                        crate::workshop_preview::clean_windows_path(&backup),
                    ),
                    None => conflict.message,
                }
            }).collect::<Vec<_>>();
            errors.extend(report.cleanup);
            Err(errors.join("；"))
        }
    }
}

fn paths_overlap(left: &Path, right: &Path) -> bool {
    let left = publication_path_key(left);
    let right = publication_path_key(right);
    left.starts_with(&right) || right.starts_with(&left)
}

fn valid_relative_target(path: &Path) -> bool {
    !path.as_os_str().is_empty() && path.components().all(|part| matches!(part, Component::Normal(_)))
}

fn truncate_publish_log(log: &mut fs::File, length: u64) -> io::Result<()> {
    log.set_len(length)?;
    log.seek(SeekFrom::Start(length))?;
    log.sync_all()
}

struct PublicationScope {
    output: PathBuf,
    targets: Option<Vec<PathBuf>>,
    committed: bool,
}

fn read_publication_scope(log: &Path) -> io::Result<Option<PublicationScope>> {
    let scope_path = log.with_extension("scope");
    if !fs::symlink_metadata(&scope_path)?.is_file() {
        return Err(io::Error::other("事务范围记录不是普通文件"));
    }
    let mut reader = io::BufReader::new(fs::File::open(&scope_path)?);
    let mut line = Vec::new();
    let mut output = None;
    let mut targets = Vec::new();
    let mut committed = false;
    while reader.read_until(b'\n', &mut line)? != 0 {
        if line.last() != Some(&b'\n') {
            break;
        }
        match serde_json::from_slice(&line)? {
            ScopeRecord::Registered { output: root } if output.is_none() && root.is_absolute() => output = Some(root),
            ScopeRecord::Target { path } if output.is_some() && !committed && valid_relative_target(&path) => {
                targets.push(path);
            }
            ScopeRecord::Committed if output.is_some() && !committed => committed = true,
            _ => return Err(io::Error::other("无效的事务范围记录")),
        }
        line.clear();
    }
    let output = output.ok_or_else(|| io::Error::other("缺少事务范围登记"))?;
    Ok(Some(PublicationScope { output, targets: Some(targets), committed }))
}

fn read_legacy_publication_scope(log: &Path) -> io::Result<Option<PublicationScope>> {
    let mut first_line = Vec::new();
    io::BufReader::new(fs::File::open(log)?).read_until(b'\n', &mut first_line)?;
    if first_line.last() != Some(&b'\n') {
        return Ok(None);
    }
    match serde_json::from_slice(&first_line)? {
        PublishRecord::Registered { output } if output.is_absolute() => {
            Ok(Some(PublicationScope { output, targets: None, committed: false }))
        }
        _ => Err(io::Error::other("无法确定旧事务的输出目录")),
    }
}

impl RecoveryReport {
    fn report_unreadable(
        &mut self,
        path: &Path,
        message: impl ToString,
        blocked_paths: Option<Vec<PathBuf>>,
    ) {
        self.unreadable.push(UnreadableLog {
            path: path.to_path_buf(),
            message: message.to_string(),
            blocked_paths,
        });
    }
}

fn recover_pending_publications(output: &Path, store: &Path) -> Result<RecoveryReport, String> {
    let selected = output.canonicalize().map_err(|error| output_error(output, error))?;
    let mut report = RecoveryReport::default();
    let groups = match fs::read_dir(store) {
        Ok(groups) => groups,
        Err(error) => {
            report.report_unreadable(store, error, None);
            return Ok(report);
        }
    };
    for group in groups {
        match group {
            Ok(group) if group.file_name().to_str().is_some_and(|name|
                name.len() == 64 && name.bytes().all(|byte| byte.is_ascii_hexdigit())) => {
                inspect_registry(&group.path(), store, &selected, &mut report);
            }
            Ok(_) => (),
            Err(error) => report.report_unreadable(store, error, None),
        }
    }
    Ok(report)
}

fn inspect_registry(directory: &Path, store: &Path, selected: &Path, report: &mut RecoveryReport) {
    if !directory.canonicalize().is_ok_and(|path|
        publication_path_key(&path) == publication_path_key(directory))
    {
        report.report_unreadable(directory, "无法核对事务登记目录", None);
        return;
    }
    let indexed = read_registry_output(store, directory);
    if indexed.as_ref().ok().and_then(Option::as_deref).is_some_and(|output| !paths_overlap(output, selected)) {
        return;
    }

    let records = fs::read_dir(directory).and_then(|entries| {
        entries.map(|entry| entry.map(|entry| entry.path())).filter(|entry| {
            entry.as_ref().map_or(true, |path| {
                path.extension().is_some_and(|ext| ext == "jsonl" || ext == "scope")
                    && path.file_name().is_some_and(|name| name.to_string_lossy().starts_with(BACKUP_PREFIX))
            })
        }).collect::<io::Result<Vec<_>>>()
    });
    let records = match records {
        Ok(records) => records,
        Err(error) => return report.report_unreadable(directory, error, indexed.ok().flatten().map(|output| vec![output])),
    };
    let (logs, scopes): (Vec<_>, Vec<_>) = records.into_iter()
        .partition(|path| path.extension().is_some_and(|ext| ext == "jsonl"));
    for scope in scopes {
        // Older releases could delete the main log before clearing its scope file.
        match fs::symlink_metadata(scope.with_extension("jsonl")) {
            Err(error) if error.kind() == io::ErrorKind::NotFound => {
                if let Err(error) = remove_if_present(&scope) {
                    report.cleanup.push(error);
                }
            }
            Err(error) => report.cleanup.push(output_error(&scope, error)),
            Ok(_) => (),
        }
    }
    if logs.is_empty() {
        if let Err(error) = remove_empty_registry(directory) {
            report.cleanup.push(error);
        }
        return;
    }

    let output = match indexed {
        Ok(Some(output)) => output,
        // A readable record can establish the root for every legacy log in the same hash group.
        index => {
            let mut unreadable = Vec::new();
            let legacy = logs.iter().find_map(|log| match read_registered_scope(log) {
                Ok(Some(scope)) if publication_path_key(&registry_path(store, &scope.output))
                    == publication_path_key(directory) => Some(scope.output),
                Ok(Some(_)) => {
                    unreadable.push((log, "事务登记目录与输出路径不匹配".into()));
                    None
                }
                Ok(None) => None,
                Err(error) => {
                    unreadable.push((log, error));
                    None
                }
            });
            let Some(output) = legacy else {
                for (log, error) in unreadable {
                    report.report_unreadable(log, error, None);
                }
                return;
            };
            if matches!(index, Ok(None)) {
                // Recovery can proceed with the verified legacy root even if backfill fails.
                if let Err(error) = write_registry_output(directory, &output) {
                    report.cleanup.push(error);
                }
            }
            output
        }
    };
    if paths_overlap(&output, selected) {
        for log in logs {
            inspect_registered_publication(&log, &output, selected, report);
        }
    }
}

fn read_registered_scope(log: &Path) -> Result<Option<PublicationScope>, String> {
    let metadata = fs::symlink_metadata(log).map_err(|error| error.to_string())?;
    if !metadata.is_file() {
        return Err("事务日志不是普通文件".into());
    }
    read_publication_scope(log).or_else(|scope_error| {
        read_legacy_publication_scope(log).map_err(|error| {
            if scope_error.kind() == io::ErrorKind::NotFound {
                error.to_string()
            } else {
                format!("{scope_error}；{error}")
            }
        })
    })
}

fn inspect_registered_publication(log: &Path, output: &Path, selected: &Path, report: &mut RecoveryReport) {
    let scope = match read_registered_scope(log) {
        Ok(Some(scope)) => scope,
        Ok(None) => return,
        Err(error) => return report.report_unreadable(log, error, Some(vec![output.to_path_buf()])),
    };
    if publication_path_key(&scope.output) != publication_path_key(output) {
        return report.report_unreadable(log, "事务登记目录与输出路径不匹配", Some(vec![output.to_path_buf()]));
    }
    let blocked_paths = if scope.committed {
        Vec::new()
    } else {
        scope.targets.map(|targets| targets.into_iter().map(|path| output.join(path))
            .filter(|target| paths_overlap(target, selected)).collect::<Vec<_>>())
            .unwrap_or_else(|| vec![output.to_path_buf()])
    };
    if !scope.committed && blocked_paths.is_empty() {
        return;
    }
    match recover_publication(output, log, Some(selected)) {
        Ok(recovered) => {
            report.conflicts.extend(recovered.conflicts);
            report.cleanup.extend(recovered.cleanup);
        }
        Err(error) => report.report_unreadable(log, error, Some(blocked_paths)),
    }
}

fn recover_publication(output: &Path, log_path: &Path, selected: Option<&Path>) -> Result<RecoveryReport, String> {
    let mut report = RecoveryReport::default();
    let root = output.canonicalize().map_err(|error| output_error(output, error))?;
    let mut log = fs::OpenOptions::new().read(true).write(true).open(log_path)
        .map_err(|error| output_error(log_path, error))?;
    let mut reader = io::BufReader::new(&mut log);
    let mut writes = Vec::new();
    let mut registered = false;
    let mut valid_len = 0;
    let mut line = Vec::new();
    let mut committed = false;
    while reader.read_until(b'\n', &mut line).map_err(|error| output_error(log_path, error))? != 0 {
        // A torn final record cannot have authorized a write.
        if line.last() != Some(&b'\n') {
            break;
        }
        valid_len += line.len() as u64;
        let record = serde_json::from_slice::<PublishRecord>(&line)
            .map_err(|error| format!("无法读取事务日志 {}: {error}", log_path.display()))?;
        match record {
            PublishRecord::Registered { output } if !registered
                && publication_path_key(&output) == publication_path_key(&root) => registered = true,
            PublishRecord::Write { target, backup, version } if registered && !committed => {
                writes.push(Some((target, backup, version)));
            }
            PublishRecord::Resolved { indices } if registered && !committed
                && indices.iter().all(|&index| index < writes.len()) => {
                for index in indices {
                    writes[index] = None;
                }
            }
            PublishRecord::Committed if registered && !committed => committed = true,
            _ => return Err(format!("无效的事务记录: {}", log_path.display())),
        }
        line.clear();
    }
    drop(reader);
    // No completed registration means the application never started publishing.
    if !registered {
        return Ok(report);
    }

    let backup_dir = root.join(log_path.file_stem().ok_or("无效的备份目录名称")?);
    let canonical_backup = match backup_dir.canonicalize() {
        Ok(path) if publication_path_key(&path) == publication_path_key(&backup_dir) => Ok(()),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        _ => Err(format!("无法核对备份目录: {}", backup_dir.display())),
    };
    let mut resolved = Vec::new();
    let mut remaining = false;
    for (index, write) in writes.into_iter().enumerate().rev() {
        let Some((relative, backup, version)) = write else { continue };
        if !committed && selected.is_some_and(|path| !paths_overlap(&root.join(&relative), path)) {
            remaining = true;
            continue;
        }
        let backup_path = backup.as_ref().map(|record| backup_dir.join(format!("item-{}", record.id)));
        if committed {
            if let Some((path, record)) = backup_path.as_ref().zip(backup.as_ref()) {
                let cleanup = canonical_backup.clone().and_then(|()| match checked_version(path)? {
                    Some(actual) if actual == record.version => remove_if_present(path),
                    Some(_) => Err(format!("备份已变更: {}", path.display())),
                    None => Ok(()),
                });
                if let Err(error) = cleanup {
                    report.cleanup.push(error);
                }
            }
        } else {
            let result = if backup.is_some() { canonical_backup.clone() } else { Ok(()) }
                .and_then(|()| restore_publication(
                    &root,
                    &relative,
                    backup_path.as_deref().zip(backup.as_ref().map(|record| &record.version)),
                    &version,
                ));
            match result {
                Ok(()) => resolved.push(index),
                Err(message) => report.conflicts.push(RecoveryConflict {
                    target: root.join(relative),
                    backup: backup_path,
                    message,
                }),
            }
        }
    }
    if !resolved.is_empty() {
        // Record restored targets even when cleanup cannot finish.
        truncate_publish_log(&mut log, valid_len)
            .map_err(|error| output_error(log_path, error))?;
        write_publish_record(&mut log, &PublishRecord::Resolved { indices: resolved })
            .map_err(|error| output_error(log_path, error))?;
    }
    if remaining || !report.conflicts.is_empty() {
        return Ok(report);
    }
    if report.cleanup.is_empty() {
        if let Err(error) = canonical_backup.and_then(|()| match fs::remove_dir(&backup_dir) {
            Ok(()) => Ok(()),
            Err(error) if matches!(error.kind(), io::ErrorKind::DirectoryNotEmpty | io::ErrorKind::NotFound) => Ok(()),
            Err(error) => Err(output_error(&backup_dir, error)),
        }) {
            report.cleanup.push(error);
        }
        if report.cleanup.is_empty() {
            drop(log);
            if let Err(error) = remove_if_present(&log_path.with_extension("scope"))
                .and_then(|()| remove_if_present(log_path))
                .and_then(|()| remove_empty_registry(log_path.parent().ok_or("事务日志没有登记目录")?))
            {
                report.cleanup.push(error);
            }
        }
    }
    Ok(report)
}

fn remove_if_present(path: &Path) -> Result<(), String> {
    match fs::remove_file(path) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        Err(error) => Err(output_error(path, error)),
    }
}

fn checked_version(path: &Path) -> Result<Option<FileVersion>, String> {
    match fs::symlink_metadata(path) {
        Ok(metadata) if metadata.is_file() => file_version(path).map(Some)
            .map_err(|error| output_error(path, error)),
        Ok(_) => Err(format!("文件 {} 已被其他任务修改，已保留新版本", path.display())),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(output_error(path, error)),
    }
}

fn restore_publication(
    output: &Path,
    relative: &Path,
    backup: Option<(&Path, &FileVersion)>,
    version: &FileVersion,
) -> Result<(), String> {
    if !valid_relative_target(relative) {
        return Err(format!("无效的事务路径: {}", relative.display()));
    }
    let target = output.join(relative);
    let parent = target.parent().unwrap();
    match parent.canonicalize() {
        Ok(actual) if publication_path_key(&actual) == publication_path_key(parent) => (),
        Err(error) if error.kind() == io::ErrorKind::NotFound && backup.is_none() => return Ok(()),
        Err(error) => return Err(output_error(parent, error)),
        _ => return Err(format!("恢复路径已重定向: {}", target.display())),
    }
    let current = checked_version(&target)?;
    if let Some((path, original)) = backup {
        match checked_version(path)? {
            Some(actual) if &actual == original => (),
            // The backup move did not happen, or recovery already restored this entry.
            None if current.as_ref() == Some(original) => return Ok(()),
            _ => return Err(format!("无法核对原备份: {}", path.display())),
        }
    }
    match current {
        Some(current) if &current == version => remove_if_present(&target)?,
        Some(_) => return Err(format!("文件 {} 已被其他任务修改，已保留新版本", target.display())),
        None => (),
    }
    if let Some((path, _)) = backup {
        restore_backup(path.to_path_buf(), &target).map_err(|error| output_error(&target, error))?;
    }
    Ok(())
}

#[cfg(windows)]
fn restore_backup(backup: PathBuf, target: &Path) -> io::Result<()> {
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::Storage::FileSystem::MoveFileW;

    let wide = |path: &Path| path.as_os_str().encode_wide().chain([0]).collect::<Vec<_>>();
    let backup = wide(&backup);
    let target = wide(target);
    if unsafe { MoveFileW(backup.as_ptr(), target.as_ptr()) } == 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

#[cfg(not(windows))]
fn restore_backup(backup: PathBuf, target: &Path) -> io::Result<()> {
    let mut saved = tempfile::TempPath::from_path(backup);
    saved.disable_cleanup(true);
    saved.persist_noclobber(target).map_err(|error| error.error)
}

fn should_publish_file(path: &Path, options: &ExtractOptions) -> bool {
    let extension = path
        .extension()
        .unwrap_or_default()
        .to_string_lossy()
        .to_lowercase();
    !options.only_images
        || MEDIA_EXTENSIONS.contains(&extension.as_str())
        || (options.no_tex_convert && extension == "tex")
}

fn validate_publish_targets(
    source: &Path,
    destination: &Path,
    options: &ExtractOptions,
    planned_names: &mut HashSet<String>,
    blocked: &[PathBuf],
) -> Result<(), String> {
    let mut entries = fs::read_dir(source)
        .and_then(|entries| entries.collect::<io::Result<Vec<_>>>())
        .map_err(|error| output_error(source, error))?;
    entries.sort_by_key(|entry| entry.file_name());

    for entry in entries {
        let path = entry.path();
        let target = destination.join(entry.file_name());
        let kind = entry
            .file_type()
            .map_err(|error| output_error(&path, error))?;
        if kind.is_dir() {
            if options.single_dir {
                validate_publish_targets(&path, destination, options, planned_names, blocked)?;
            } else {
                if publication_is_blocked(&target, true, blocked) {
                    continue;
                }
                match fs::symlink_metadata(&target) {
                    Ok(meta) if meta.is_dir() => {
                        validate_publish_targets(&path, &target, options, planned_names, blocked)?;
                    }
                    Ok(_) => {
                        return Err(output_error(
                            &target,
                            io::Error::new(io::ErrorKind::AlreadyExists, "目标路径不是目录"),
                        ));
                    }
                    Err(error) if error.kind() == io::ErrorKind::NotFound => {
                        validate_publish_targets(&path, &target, options, planned_names, blocked)?;
                    }
                    Err(error) => return Err(output_error(&target, error)),
                }
            }
        } else if kind.is_file() && should_publish_file(&path, options) && options.overwrite {
            let candidate = next_candidate_path(&target, options, planned_names);
            if publication_is_blocked(&candidate, false, blocked) {
                continue;
            }
            match fs::symlink_metadata(&candidate) {
                Ok(meta) if meta.is_dir() => {
                    return Err(output_error(
                        &candidate,
                        io::Error::new(io::ErrorKind::AlreadyExists, "目标路径是目录"),
                    ));
                }
                Ok(_) => {}
                Err(error) if error.kind() == io::ErrorKind::NotFound => {}
                Err(error) => return Err(output_error(&candidate, error)),
            }
        }
    }
    Ok(())
}

fn publication_is_blocked(target: &Path, is_directory: bool, blocked: &[PathBuf]) -> bool {
    let key = publication_path_key(target);
    let resolved = target.canonicalize().ok()
        .or_else(|| Some(target.parent()?.canonicalize().ok()?.join(target.file_name()?)))
        .map(|path| publication_path_key(&path));
    let overlaps = |path: &Path| {
        blocked.iter().any(|conflict| path.starts_with(conflict) || (!is_directory && conflict.starts_with(path)))
    };
    overlaps(&key) || resolved.as_deref().is_some_and(overlaps)
}

fn next_candidate_path(
    target: &Path,
    options: &ExtractOptions,
    names: &mut HashSet<String>,
) -> PathBuf {
    let mut candidate = target.to_path_buf();
    let mut suffix = 1;
    loop {
        let name = candidate
            .file_name()
            .unwrap_or_default()
            .to_string_lossy()
            .to_lowercase();
        if !names.contains(&name) {
            if options.single_dir {
                names.insert(name);
            }
            return candidate;
        }
        candidate = suffixed_path(target, suffix);
        suffix += 1;
    }
}

fn extract_package(
    repkg_path: &Path,
    input: &str,
    options: &ExtractOptions,
    store: &Path,
) -> Result<ExtractionResult, String> {
    let input_path = Path::new(input);
    if !input_path.is_file() {
        return Err(format!("无法读取待提取文件: {input}"));
    }
    if options.output.trim().is_empty() {
        return Err("提取路径为空".into());
    }
    if let Some(name) = &options.folder_name {
        let mut parts = Path::new(name).components();
        if !matches!(parts.next(), Some(Component::Normal(part)) if part == name.as_str())
            || parts.next().is_some()
        {
            return Err(format!("无效的输出文件夹名称: {name}"));
        }
    }

    let output = std::path::absolute(&options.output).map_err(|error| error.to_string())?;
    fs::create_dir_all(&output).map_err(|error| output_error(&output, error))?;
    let canonical = output.canonicalize().map_err(|error| output_error(&output, error))?;
    let private = publication_path_key(store);
    if publication_path_key(&canonical).starts_with(&private) {
        return Err("提取目录不能位于应用程序的恢复记录目录中".into());
    }
    let staging = tempfile::Builder::new()
        .prefix(".repkg-")
        .tempdir_in(&output)
        .map_err(|error| output_error(&output, error))?;

    let staging_output = staging.path().to_string_lossy();
    let mut args = vec!["extract", "-o", &staging_output];
    let media_inputs;
    if options.only_images {
        // TEX is an input for converted images, even when raw TEX is omitted from the output.
        media_inputs = format!("{},tex", MEDIA_EXTENSIONS.join(","));
        args.extend(["-e", &media_inputs]);
    }
    if options.no_tex_convert {
        args.push("--no-tex-convert");
    }
    args.push(input);

    let result = run_repkg_command(repkg_path, &args)?;
    if result.lines().next() == Some("Input file not found") {
        return Err(format!("无法读取待提取文件: {input}"));
    }

    let _publish_lock = OutputPublishLock::acquire(store)?;
    let mut recovery = recover_pending_publications(&output, store)?;
    if recovery.unreadable.iter().any(|issue| issue.blocked_paths.is_none()) {
        return Ok(ExtractionResult {
            output: output.to_string_lossy().into_owned(),
            recovery_conflicts: recovery.conflicts,
            cleanup_warnings: recovery.cleanup,
            unreadable_logs: recovery.unreadable,
            skipped_paths: Vec::new(),
            published_files: 0,
        });
    }
    let registry = registered_logs(store, &canonical)?;
    let mut journal = PublishJournal::new(&output, &registry)?;
    journal.blocked.extend(recovery.conflicts.iter().map(|item| publication_path_key(&item.target)));
    journal.blocked.extend(recovery.unreadable.iter()
        .filter_map(|issue| issue.blocked_paths.as_ref())
        .flatten()
        .map(|path| publication_path_key(path)));
    journal.blocked.push(private);
    let destination = match &options.folder_name {
        Some(name) => {
            let target = output.join(name);
            if options.overwrite && publication_is_blocked(&target, true, &journal.blocked) {
                journal.rollback()?;
                return Ok(ExtractionResult {
                    output: output.to_string_lossy().into_owned(),
                    recovery_conflicts: recovery.conflicts,
                    cleanup_warnings: recovery.cleanup,
                    unreadable_logs: recovery.unreadable,
                    skipped_paths: vec![target],
                    published_files: 0,
                });
            }
            let (dir, created) = match reserve_output_folder(&output, name, options.overwrite) {
                Ok(folder) => folder,
                Err(error) => {
                    journal.rollback()?;
                    return Err(error);
                }
            };
            if created {
                journal.created_dirs.push(dir.clone());
            }
            dir
        }
        None => output,
    };
    if let Err(error) =
        validate_publish_targets(staging.path(), &destination, options, &mut HashSet::new(), &journal.blocked)
            .and_then(|()| {
                publish_files(
                    staging.path(),
                    &destination,
                    options,
                    &mut HashSet::new(),
                    &mut journal,
                )
            })
    {
        if let Err(rollback_error) = journal.rollback() {
            return Err(format!("{error}；回滚失败: {rollback_error}"));
        }
        return Err(error);
    }
    let skipped_paths = std::mem::take(&mut journal.skipped);
    let published_files = journal.published;
    recovery.cleanup.extend(journal.commit()?);
    Ok(ExtractionResult {
        output: destination.to_string_lossy().into_owned(),
        recovery_conflicts: recovery.conflicts,
        cleanup_warnings: recovery.cleanup,
        unreadable_logs: recovery.unreadable,
        skipped_paths,
        published_files,
    })
}

fn reserve_output_folder(
    output: &Path,
    name: &str,
    overwrite: bool,
) -> Result<(PathBuf, bool), String> {
    let mut destination = output.join(name);
    let mut suffix = 1;
    loop {
        match fs::create_dir(&destination) {
            Ok(()) => return Ok((destination, true)),
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists && !overwrite => {
                destination = output.join(format!("{name}_{suffix}"));
                suffix += 1;
            }
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
                return fs::symlink_metadata(&destination)
                    .and_then(|metadata| {
                        if metadata.is_dir() {
                            Ok((destination.clone(), false))
                        } else {
                            Err(error)
                        }
                    })
                    .map_err(|error| output_error(&destination, error));
            }
            Err(error) => return Err(output_error(&destination, error)),
        }
    }
}

fn publish_files(
    source: &Path,
    destination: &Path,
    options: &ExtractOptions,
    published_names: &mut HashSet<String>,
    journal: &mut PublishJournal,
) -> Result<(), String> {
    let mut entries = fs::read_dir(source)
        .and_then(|entries| entries.collect::<io::Result<Vec<_>>>())
        .map_err(|error| output_error(source, error))?;
    entries.sort_by_key(|entry| entry.file_name());

    for entry in entries {
        let path = entry.path();
        let target = destination.join(entry.file_name());
        let kind = entry
            .file_type()
            .map_err(|error| output_error(&path, error))?;
        if kind.is_dir() {
            if options.single_dir {
                publish_files(&path, destination, options, published_names, journal)?;
            } else {
                if publication_is_blocked(&target, true, &journal.blocked) {
                    journal.skipped.push(target);
                    continue;
                }
                let (_, created) =
                    reserve_output_folder(destination, &entry.file_name().to_string_lossy(), true)?;
                if created {
                    journal.created_dirs.push(target.clone());
                }
                publish_files(&path, &target, options, published_names, journal)?;
            }
        } else if kind.is_file() && should_publish_file(&path, options) {
            publish_file(path, target, options, published_names, journal)?;
        }
    }
    Ok(())
}

fn publish_file(
    source: PathBuf,
    target: PathBuf,
    options: &ExtractOptions,
    published_names: &mut HashSet<String>,
    journal: &mut PublishJournal,
) -> Result<(), String> {
    let source_version = file_version(&source).map_err(|error| output_error(&source, error))?;
    let mut source = tempfile::TempPath::from_path(source);
    let mut candidate = target.clone();
    let mut suffix = 1;
    loop {
        let name = candidate
            .file_name()
            .unwrap_or_default()
            .to_string_lossy()
            .to_lowercase();
        // In a flattened output, keep distinct entries from this package even in overwrite mode.
        if !published_names.contains(&name) {
            if publication_is_blocked(&candidate, false, &journal.blocked) {
                if options.single_dir {
                    published_names.insert(name);
                }
                journal.skipped.push(candidate);
                return Ok(());
            }
            let backup = match fs::symlink_metadata(&candidate) {
                Ok(meta) if options.overwrite && meta.is_dir() => {
                    return Err(output_error(
                        &candidate,
                        io::Error::new(io::ErrorKind::AlreadyExists, "目标路径是目录"),
                    ));
                }
                Ok(_) if options.overwrite => {
                    let id = journal.next_backup_id;
                    journal.next_backup_id += 1;
                    let version = checked_version(&candidate)?
                        .ok_or_else(|| format!("文件已移除: {}", candidate.display()))?;
                    Some(BackupRecord { id, version })
                }
                Ok(_) if !options.single_dir => return Ok(()),
                Ok(_) => {
                    candidate = suffixed_path(&target, suffix);
                    suffix += 1;
                    continue;
                }
                Err(error) if error.kind() == io::ErrorKind::NotFound => None,
                Err(error) => return Err(output_error(&candidate, error)),
            };
            let backup_id = backup.as_ref().map(|record| record.id);
            let offset = journal.record_write(&candidate, backup, &source_version)?;
            if let Some(id) = backup_id {
                restore_backup(candidate.clone(), &journal.backup_dir.join(format!("item-{id}")))
                    .map_err(|error| output_error(&candidate, error))?;
            }
            match source.persist_noclobber(&candidate) {
                Ok(()) => {
                    journal.published += 1;
                    if options.single_dir {
                        published_names.insert(name);
                    }
                    return Ok(());
                }
                Err(error) => {
                    if backup_id.is_none() {
                        journal.discard_write(offset)?;
                    }
                    if !options.overwrite && error.error.kind() == io::ErrorKind::AlreadyExists {
                        if !options.single_dir {
                            return Ok(());
                        }
                        source = error.path;
                    } else {
                        return Err(output_error(&candidate, error.error));
                    }
                }
            }
        }
        candidate = suffixed_path(&target, suffix);
        suffix += 1;
    }
}

fn suffixed_path(target: &Path, suffix: u64) -> PathBuf {
    let mut name = target.file_stem().unwrap_or_default().to_os_string();
    name.push(format!("_{suffix}"));
    if let Some(extension) = target.extension() {
        name.push(".");
        name.push(extension);
    }
    target.with_file_name(name)
}

fn output_error(path: &Path, error: io::Error) -> String {
    format!("无法写入提取路径 {}: {error}", path.display())
}

const REPKG_EXE: &str = if cfg!(windows) { "RePKG.exe" } else { "RePKG" };

fn bundled_repkg_path(directory: &Path) -> Option<PathBuf> {
    [directory.join("bin").join(REPKG_EXE), directory.join(REPKG_EXE)]
        .into_iter()
        .find(|path| path.is_file())
}

pub(crate) fn get_repkg_path() -> Result<PathBuf, String> {
    let executable = std::env::current_exe().map_err(|error| error.to_string())?;
    let directory = executable.parent().ok_or("无法获取应用程序目录")?;
    if let Some(path) = bundled_repkg_path(directory) {
        return Ok(path);
    }
    #[cfg(debug_assertions)]
    if let Some(path) = bundled_repkg_path(Path::new(env!("CARGO_MANIFEST_DIR"))) {
        return Ok(path);
    }
    Err(format!("RePKG Not Found: {}", directory.display()))
}

#[derive(Serialize, Deserialize)]
pub struct FileInfo {
    pub name: String,
    pub is_dir: bool,
    pub size: u64,
    pub modified: DateTime<Utc>,
}

#[tauri::command]
pub async fn get_file_info(path: String) -> Result<FileInfo, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let path = Path::new(&path);
        let metadata = fs::metadata(path).map_err(|error| format!("无法获取文件信息: {error}"))?;
        let modified = metadata.modified().map_err(|error| format!("无法获取修改时间: {error}"))?;
        Ok(FileInfo {
            name: path.file_name().unwrap_or_default().to_string_lossy().into_owned(),
            is_dir: metadata.is_dir(),
            size: metadata.len(),
            modified: modified.into(),
        })
    })
    .await
    .map_err(|error| error.to_string())?
}

pub(crate) fn run_repkg_command(repkg_path: &Path, args: &[&str]) -> Result<String, String> {
    if !repkg_path.is_absolute() || !repkg_path.is_file() {
        return Err(format!("RePKG Not Found: {}", repkg_path.display()));
    }

    // 执行命令
    let mut command = Command::new(repkg_path);
    command.args(args);

    // 在 Windows 上隐藏终端窗口
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        command.creation_flags(CREATE_NO_WINDOW);
    }

    let output = command
        .output()
        .map_err(|e| format!("执行 RePKG 命令失败: {}", e))?;

    // 添加调试信息
    let stdout = String::from_utf8_lossy(&output.stdout);
    let stderr = String::from_utf8_lossy(&output.stderr);

    println!("RePKG stdout: {}", stdout);
    println!("RePKG stderr: {}", stderr);
    println!("RePKG exit code: {:?}", output.status.code());

    // 检查执行结果
    if output.status.success() {
        Ok(stdout.to_string())
    } else {
        Err(format!("RePKG 命令执行失败: {}", stderr))
    }
}

#[cfg(all(test, windows))]
mod tests {
    use super::*;
    use std::io::Write;

    fn repkg_fixture() -> &'static Path {
        Path::new(concat!(env!("CARGO_MANIFEST_DIR"), "/bin/RePKG.exe"))
    }

    #[test]
    fn bundled_lookup_prefers_bin_and_accepts_a_sibling_executable() {
        let directory = tempfile::tempdir().unwrap();
        let sibling = directory.path().join(REPKG_EXE);
        let bin = directory.path().join("bin");
        let bundled = bin.join(REPKG_EXE);
        assert!(bundled_repkg_path(directory.path()).is_none());
        fs::write(&sibling, b"fixture").unwrap();
        assert_eq!(bundled_repkg_path(directory.path()), Some(sibling));
        fs::create_dir(&bin).unwrap();
        fs::write(&bundled, b"fixture").unwrap();
        assert_eq!(bundled_repkg_path(directory.path()), Some(bundled));
    }

    #[test]
    fn file_metadata_is_available_through_the_async_command() {
        let temporary = tempfile::tempdir().unwrap();
        let path = temporary.path().join("wallpaper.pkg");
        fs::write(&path, b"package").unwrap();
        let info = tauri::async_runtime::block_on(get_file_info(path.to_string_lossy().into_owned()))
            .unwrap();
        assert_eq!(info.name, "wallpaper.pkg");
        assert!(!info.is_dir);
        assert_eq!(info.size, 7);
        let missing = temporary.path().join("missing.pkg");
        assert!(tauri::async_runtime::block_on(get_file_info(missing.to_string_lossy().into_owned()))
            .is_err());
    }

    fn write_package(path: &Path) {
        let entries: &[(&str, &[u8])] = &[
            ("a/poster.png", b"first"),
            ("b/poster.png", b"second"),
            ("b/surface.tex", b"raw texture"),
            ("b/scene.json", b"package metadata"),
        ];
        let mut package = fs::File::create(path).unwrap();
        let magic = b"PKGV0001";
        package
            .write_all(&(magic.len() as i32).to_le_bytes())
            .unwrap();
        package.write_all(magic).unwrap();
        package
            .write_all(&(entries.len() as i32).to_le_bytes())
            .unwrap();
        let mut offset = 0i32;
        for (name, content) in entries {
            package
                .write_all(&(name.len() as i32).to_le_bytes())
                .unwrap();
            package.write_all(name.as_bytes()).unwrap();
            package.write_all(&offset.to_le_bytes()).unwrap();
            package
                .write_all(&(content.len() as i32).to_le_bytes())
                .unwrap();
            offset += content.len() as i32;
        }
        for (_, content) in entries {
            package.write_all(content).unwrap();
        }
    }

    fn options(output: &Path) -> ExtractOptions {
        ExtractOptions {
            output: output.to_string_lossy().into_owned(),
            folder_name: None,
            only_images: true,
            single_dir: false,
            no_tex_convert: true,
            overwrite: false,
        }
    }

    fn fixture_store(output: &Path) -> PathBuf {
        let store = output.join(".test-private-store");
        create_private_directory(&store).unwrap();
        store.canonicalize().unwrap()
    }

    fn fixture_registry(output: &Path) -> PathBuf {
        registered_logs(&fixture_store(output), &output.canonicalize().unwrap()).unwrap()
    }

    fn fixture_journal(output: &Path) -> Result<PublishJournal, String> {
        PublishJournal::new(output, &fixture_registry(output))
    }

    fn recover_fixture(output: &Path) -> Result<RecoveryReport, String> {
        recover_pending_publications(output, &fixture_store(output))
    }

    fn extract_fixture(input: &str, options: &ExtractOptions) -> Result<ExtractionResult, String> {
        extract_package(repkg_fixture(), input, options, &fixture_store(Path::new(&options.output)))
    }

    #[test]
    fn media_only_preserves_structure_and_existing_files() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        let output = root.path().join("output");
        fs::create_dir_all(output.join("a")).unwrap();
        fs::write(output.join("keep.txt"), b"root document").unwrap();
        fs::write(output.join("a/keep.pdf"), b"nested document").unwrap();
        fs::write(output.join("a/poster.png"), b"existing image").unwrap();
        let mut options = options(&output);

        extract_fixture(input.to_str().unwrap(), &options).unwrap();
        assert_eq!(
            fs::read(output.join("a/poster.png")).unwrap(),
            b"existing image"
        );
        assert_eq!(fs::read(output.join("b/poster.png")).unwrap(), b"second");
        assert_eq!(
            fs::read(output.join("b/surface.tex")).unwrap(),
            b"raw texture"
        );
        assert!(!output.join("b/scene.json").exists());

        options.overwrite = true;
        extract_fixture(input.to_str().unwrap(), &options).unwrap();
        assert_eq!(fs::read(output.join("a/poster.png")).unwrap(), b"first");
        assert_eq!(fs::read(output.join("keep.txt")).unwrap(), b"root document");
        assert_eq!(
            fs::read(output.join("a/keep.pdf")).unwrap(),
            b"nested document"
        );
    }

    #[test]
    fn flattened_extraction_handles_conflicts_without_removing_existing_content() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        let output = root.path().join("output");
        fs::create_dir_all(output.join("poster.png")).unwrap();
        fs::write(output.join("poster.png/keep.txt"), b"existing document").unwrap();
        let mut options = options(&output);
        options.single_dir = true;
        options.overwrite = true;

        assert!(extract_fixture(input.to_str().unwrap(), &options).is_err());

        options.overwrite = false;
        extract_fixture(input.to_str().unwrap(), &options).unwrap();
        assert_eq!(
            fs::read(output.join("poster.png/keep.txt")).unwrap(),
            b"existing document"
        );
        assert_eq!(fs::read(output.join("poster_1.png")).unwrap(), b"first");
        assert_eq!(fs::read(output.join("poster_2.png")).unwrap(), b"second");
        assert_eq!(
            fs::read(output.join("surface.tex")).unwrap(),
            b"raw texture"
        );
        assert!(!output.join("a").exists());

        let overwrite_output = root.path().join("overwrite");
        fs::create_dir(&overwrite_output).unwrap();
        fs::write(overwrite_output.join("poster.png"), b"old image").unwrap();
        options.output = overwrite_output.to_string_lossy().into_owned();
        options.overwrite = true;

        extract_fixture(input.to_str().unwrap(), &options).unwrap();
        assert_eq!(
            fs::read(overwrite_output.join("poster.png")).unwrap(),
            b"first"
        );
        assert_eq!(
            fs::read(overwrite_output.join("poster_1.png")).unwrap(),
            b"second"
        );
    }

    #[test]
    fn separate_folders_get_unique_paths_without_overwrite() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        let output = root.path().join("output");
        let mut options = options(&output);
        options.folder_name = Some("scene".into());
        options.only_images = false;

        let first = extract_fixture(input.to_str().unwrap(), &options).unwrap();
        let second = extract_fixture(input.to_str().unwrap(), &options).unwrap();
        assert_eq!(Path::new(&first.output), output.join("scene"));
        assert_eq!(Path::new(&second.output), output.join("scene_1"));
        assert_eq!(
            fs::read(Path::new(&second.output).join("b/scene.json")).unwrap(),
            b"package metadata"
        );

        assert!(extract_fixture("missing.pkg", &options).is_err());
        assert!(!output.join("scene_2").exists());
    }

    #[test]
    fn failed_overwrite_publish_rolls_back_previously_overwritten_files() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        let output = root.path().join("output");
        fs::create_dir_all(output.join("a")).unwrap();
        fs::create_dir_all(output.join("b/poster.png")).unwrap();
        fs::write(output.join("a/poster.png"), b"old-a").unwrap();
        fs::write(output.join("b/poster.png/keep.txt"), b"keep").unwrap();

        let mut opts = options(&output);
        opts.overwrite = true;
        assert!(extract_fixture(input.to_str().unwrap(), &opts).is_err());
        assert_eq!(fs::read(output.join("a/poster.png")).unwrap(), b"old-a");
        assert_eq!(fs::read(output.join("b/poster.png/keep.txt")).unwrap(), b"keep");

        // Also verify mid-publish rollback when a second file fails after the first was replaced.
        let staging = tempfile::tempdir_in(&output).unwrap();
        fs::write(staging.path().join("a.txt"), b"new-a").unwrap();
        fs::write(staging.path().join("b.txt"), b"new-b").unwrap();
        let rollback_out = root.path().join("rollback");
        fs::create_dir_all(rollback_out.join("b.txt")).unwrap();
        fs::write(rollback_out.join("a.txt"), b"original-a").unwrap();
        let mut journal = fixture_journal(&rollback_out).unwrap();
        let mut flat_opts = options(&rollback_out);
        flat_opts.only_images = false;
        flat_opts.overwrite = true;
        let res = publish_files(
            staging.path(),
            &rollback_out,
            &flat_opts,
            &mut HashSet::new(),
            &mut journal,
        );
        assert!(res.is_err());
        journal.rollback().unwrap();
        assert_eq!(fs::read(rollback_out.join("a.txt")).unwrap(), b"original-a");
    }

    #[test]
    fn interrupted_publication_recovers_moved_backups_and_written_files() {
        const FIXTURE: &str = "REPKG_CRASH_TEST_OUTPUT";
        if let Some(output) = std::env::var_os(FIXTURE) {
            let output = PathBuf::from(output);
            let staging = tempfile::tempdir_in(&output).unwrap();
            let mut opts = options(&output);
            opts.only_images = false;
            opts.overwrite = true;
            let mut journal = fixture_journal(&output).unwrap();
            for name in ["scene.txt", "new.txt"] {
                fs::write(staging.path().join(name), b"replacement").unwrap();
            }
            publish_files(staging.path(), &output, &opts, &mut HashSet::new(), &mut journal).unwrap();
            let second = output.join("second.txt");
            let source = staging.path().join("second.txt");
            fs::write(&source, b"second replacement").unwrap();
            let original = BackupRecord { id: 1, version: file_version(&second).unwrap() };
            journal.record_write(&second, Some(original), &file_version(&source).unwrap()).unwrap();
            fs::rename(second, journal.backup_dir.join("item-1")).unwrap();
            std::process::exit(71);
        }

        let output = tempfile::tempdir().unwrap();
        fs::write(output.path().join("scene.txt"), b"original").unwrap();
        fs::write(output.path().join("second.txt"), b"second original").unwrap();
        let child = Command::new(std::env::current_exe().unwrap())
            .args(["--exact", "repkg::tests::interrupted_publication_recovers_moved_backups_and_written_files"])
            .env(FIXTURE, output.path())
            .output()
            .unwrap();
        assert_eq!(child.status.code(), Some(71), "{}", String::from_utf8_lossy(&child.stderr));
        assert_eq!(fs::read(output.path().join("scene.txt")).unwrap(), b"replacement");
        assert!(!output.path().join("second.txt").exists());

        let input_dir = tempfile::tempdir().unwrap();
        let input = input_dir.path().join("valid.pkg");
        write_package(&input);
        extract_fixture(input.to_str().unwrap(), &options(output.path())).unwrap();
        assert_eq!(fs::read(output.path().join("scene.txt")).unwrap(), b"original");
        assert_eq!(fs::read(output.path().join("second.txt")).unwrap(), b"second original");
        assert_eq!(fs::read(output.path().join("a/poster.png")).unwrap(), b"first");
        assert!(!output.path().join("new.txt").exists());
        recover_fixture(output.path()).unwrap();
    }

    #[test]
    fn recovery_keeps_completed_output_and_cleans_only_its_backups() {
        let output = tempfile::tempdir().unwrap();
        let target = output.path().join("scene.txt");
        let staging = tempfile::tempdir_in(output.path()).unwrap();
        fs::write(&target, b"original").unwrap();
        fs::write(staging.path().join("scene.txt"), b"replacement").unwrap();
        let mut opts = options(output.path());
        opts.only_images = false;
        opts.overwrite = true;
        let mut journal = fixture_journal(output.path()).unwrap();
        publish_files(staging.path(), output.path(), &opts, &mut HashSet::new(), &mut journal).unwrap();
        let backup = journal.backup_dir.clone();
        fs::write(backup.join("other.txt"), b"unrelated").unwrap();
        let log_path = journal.log_path.clone();
        journal.append(&PublishRecord::Committed).unwrap();
        drop(journal);

        recover_fixture(output.path()).unwrap();
        assert_eq!(fs::read(&target).unwrap(), b"replacement");
        assert_eq!(fs::read(backup.join("other.txt")).unwrap(), b"unrelated");
        assert!(!backup.join("item-0").exists());
        assert!(!log_path.exists());
    }

    #[test]
    fn extraction_leaves_output_directory_journals_unread() {
        let root = tempfile::tempdir().unwrap();
        let output = root.path().join("output");
        let unregistered = output.join(".repkg-backup-unregistered");
        fs::create_dir_all(&unregistered).unwrap();
        let legacy = unregistered.join("journal.jsonl");
        fs::write(&legacy, b"unregistered journal fixture").unwrap();
        fs::write(unregistered.join("item-0"), b"unregistered backup").unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);

        let result = extract_fixture(input.to_str().unwrap(), &options(&output)).unwrap();
        assert_eq!(result.published_files, 3);
        assert!(result.recovery_conflicts.is_empty());
        assert_eq!(fs::read(legacy).unwrap(), b"unregistered journal fixture");
        assert_eq!(fs::read(unregistered.join("item-0")).unwrap(), b"unregistered backup");
    }

    #[test]
    fn committed_output_stays_successful_while_backup_cleanup_is_blocked() {
        use std::os::windows::fs::OpenOptionsExt;
        use windows_sys::Win32::Storage::FileSystem::{FILE_SHARE_READ, FILE_SHARE_WRITE};

        let output = tempfile::tempdir().unwrap();
        let target = output.path().join("scene.txt");
        let staging = tempfile::tempdir_in(output.path()).unwrap();
        fs::write(&target, b"original").unwrap();
        fs::write(staging.path().join("scene.txt"), b"replacement").unwrap();
        let mut opts = options(output.path());
        opts.only_images = false;
        opts.overwrite = true;
        let mut journal = fixture_journal(output.path()).unwrap();
        publish_files(staging.path(), output.path(), &opts, &mut HashSet::new(), &mut journal).unwrap();
        let log = journal.log_path.clone();
        let backup = journal.backup_dir.join("item-0");
        let guard = fs::OpenOptions::new().read(true)
            .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE)
            .open(&backup).unwrap();

        assert!(!journal.commit().unwrap().is_empty());
        assert_eq!(fs::read(&target).unwrap(), b"replacement");
        assert!(log.is_file());
        assert!(backup.is_file());
        let report = recover_fixture(output.path()).unwrap();
        assert!(report.conflicts.is_empty());
        assert!(!report.cleanup.is_empty());
        drop(guard);
        assert!(recover_fixture(output.path()).unwrap().cleanup.is_empty());
        assert!(!backup.exists());
        assert!(!log.exists());
    }

    #[test]
    fn scope_cleanup_can_retry_with_or_without_the_main_log() {
        use std::os::windows::fs::OpenOptionsExt;
        use windows_sys::Win32::Storage::FileSystem::{FILE_SHARE_READ, FILE_SHARE_WRITE};

        for legacy_orphan in [false, true] {
            let output = tempfile::tempdir().unwrap();
            let registry = fixture_registry(output.path());
            let journal = PublishJournal::new(output.path(), &registry).unwrap();
            let log = journal.log_path.clone();
            let scope = log.with_extension("scope");
            let guard = fs::OpenOptions::new()
                .read(true)
                .share_mode(FILE_SHARE_READ | FILE_SHARE_WRITE)
                .open(&scope)
                .unwrap();

            let warnings = journal.commit().unwrap();
            assert_eq!(warnings.len(), 1);
            assert!(log.is_file());
            assert!(scope.is_file());
            if legacy_orphan {
                fs::remove_file(&log).unwrap();
            }
            assert_eq!(recover_fixture(output.path()).unwrap().cleanup.len(), 1);
            drop(guard);

            let retry = recover_fixture(output.path()).unwrap();
            assert!(retry.cleanup.is_empty());
            assert!(retry.unreadable.is_empty());
            assert!(!registry.exists());
        }
    }

    #[test]
    fn unresolved_recovery_blocks_only_the_conflicting_file_and_keeps_resolved_writes() {
        let root = tempfile::tempdir().unwrap();
        let output = root.path().join("output");
        for dir in ["a", "b"] {
            fs::create_dir_all(output.join(dir)).unwrap();
        }
        let target = output.join("a/poster.png");
        let other = output.join("b/poster.png");
        fs::write(&target, b"original").unwrap();
        let staging = tempfile::tempdir_in(&output).unwrap();
        for dir in ["a", "b"] {
            fs::create_dir(staging.path().join(dir)).unwrap();
            fs::write(staging.path().join(dir).join("poster.png"), b"interrupted").unwrap();
        }
        let mut opts = options(&output);
        opts.overwrite = true;
        let mut journal = fixture_journal(&output).unwrap();
        publish_files(staging.path(), &output, &opts, &mut HashSet::new(), &mut journal).unwrap();
        let backup = journal.backup_dir.join("item-0");
        let pending = journal.log_path.clone();
        drop(journal);
        fs::write(&target, b"external edit").unwrap();

        let input = root.path().join("next.pkg");
        write_package(&input);
        for _ in 0..2 {
            let extraction = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
            assert_eq!(extraction.recovery_conflicts.len(), 1);
            assert_eq!(publication_path_key(&extraction.recovery_conflicts[0].target), publication_path_key(&target));
            assert_eq!(extraction.skipped_paths, [target.clone()]);
            assert!(extraction.published_files > 0);
            assert_eq!(fs::read(&target).unwrap(), b"external edit");
            assert_eq!(fs::read(&other).unwrap(), b"second");
            assert_eq!(fs::read(&backup).unwrap(), b"original");
            assert!(pending.is_file());
        }
        fs::rename(&target, output.join("a/external-edit.png")).unwrap();
        assert!(recover_fixture(&output).unwrap().conflicts.is_empty());
        assert_eq!(fs::read(target).unwrap(), b"original");
        assert_eq!(fs::read(other).unwrap(), b"second");
        assert!(!pending.exists());
    }

    #[test]
    fn overlapping_output_roots_protect_the_same_conflict_in_both_directions() {
        for registered_parent in [true, false] {
            let fixture = tempfile::tempdir().unwrap();
            let parent = fixture.path().join("output");
            let child = parent.join("a");
            let neighbor = parent.join("a-neighbor");
            fs::create_dir_all(&child).unwrap();
            fs::create_dir(&neighbor).unwrap();
            let store = fixture.path().join("private");
            create_private_directory(&store).unwrap();
            let store = store.canonicalize().unwrap();
            let (registered, selected) = if registered_parent { (&parent, &child) } else { (&child, &parent) };
            let registry = registered_logs(&store, &registered.canonicalize().unwrap()).unwrap();
            let mut journal = PublishJournal::new(registered, &registry).unwrap();
            let target = child.join("poster.png");
            fs::write(&target, b"original").unwrap();
            let staging = tempfile::tempdir_in(registered).unwrap();
            let source = staging.path().join("poster.png");
            fs::write(&source, b"interrupted").unwrap();
            let mut opts = options(registered);
            opts.overwrite = true;
            publish_file(source, target.clone(), &opts, &mut HashSet::new(), &mut journal).unwrap();
            let backup = journal.backup_dir.join("item-0");
            drop(journal);
            fs::write(&target, b"external edit").unwrap();

            let pkg = fixture.path().join("next.pkg");
            write_package(&pkg);
            let mut opts = options(selected);
            opts.overwrite = true;
            opts.single_dir = registered_parent;
            let extracted = extract_package(repkg_fixture(), pkg.to_str().unwrap(), &opts, &store).unwrap();
            assert_eq!(extracted.recovery_conflicts.len(), 1);
            assert_eq!(extracted.skipped_paths, [target.clone()]);
            assert!(extracted.published_files > 0);
            assert_eq!(fs::read(&target).unwrap(), b"external edit");
            assert_eq!(fs::read(backup).unwrap(), b"original");
            assert!(recover_pending_publications(&neighbor, &store).unwrap().conflicts.is_empty());
        }
    }

    #[test]
    fn a_locked_log_protects_known_paths_and_blocks_all_publication_if_scope_is_unknown() {
        use std::os::windows::fs::OpenOptionsExt;

        for known in [true, false] {
            let fixture = tempfile::tempdir().unwrap();
            let output = fixture.path().join("output");
            let target = output.join("a/poster.png");
            fs::create_dir_all(target.parent().unwrap()).unwrap();
            fs::write(&target, b"original").unwrap();
            let staging = tempfile::tempdir_in(&output).unwrap();
            let source = staging.path().join("poster.png");
            fs::write(&source, b"interrupted").unwrap();
            let mut opts = options(&output);
            opts.overwrite = true;
            let mut journal = fixture_journal(&output).unwrap();
            publish_file(source, target.clone(), &opts, &mut HashSet::new(), &mut journal).unwrap();
            let log = journal.log_path.clone();
            drop(journal);
            if !known {
                fs::remove_file(log.with_extension("scope")).unwrap();
                fs::remove_file(log.parent().unwrap().join(REGISTRY_OUTPUT)).unwrap();
            }
            let guard = fs::OpenOptions::new().read(true).share_mode(0).open(&log).unwrap();
            let pkg = fixture.path().join("next.pkg");
            write_package(&pkg);
            for _ in 0..2 {
                let result = extract_fixture(pkg.to_str().unwrap(), &opts).unwrap();
                assert!(result.recovery_conflicts.is_empty());
                assert_eq!(result.unreadable_logs.len(), 1);
                assert_eq!(result.unreadable_logs[0].path, log);
                assert_eq!(result.unreadable_logs[0].blocked_paths.is_some(), known);
                assert_eq!(result.published_files > 0, known);
                assert_eq!(output.join("b/poster.png").is_file(), known);
                assert_eq!(fs::read(&target).unwrap(), b"interrupted");
            }
            drop(guard);
            assert!(recover_fixture(&output).unwrap().unreadable.is_empty());
            assert_eq!(fs::read(target).unwrap(), b"original");
        }
    }

    #[test]
    fn locked_records_only_block_overlapping_roots_with_indexed_or_migrated_groups() {
        use std::os::windows::fs::OpenOptionsExt;

        for legacy in [false, true] {
            let fixture = tempfile::tempdir().unwrap();
            let parent = fixture.path().join("output");
            let output_a = parent.join("a");
            let output_b = parent.join("b");
            let child = output_a.join("child");
            fs::create_dir_all(&child).unwrap();
            fs::create_dir(&output_b).unwrap();
            let store = fixture.path().join("private");
            create_private_directory(&store).unwrap();
            let store = store.canonicalize().unwrap();
            let registry = registered_logs(&store, &output_a.canonicalize().unwrap()).unwrap();
            let mut journal = PublishJournal::new(&output_a, &registry).unwrap();
            let target = child.join("poster.png");
            fs::write(&target, b"original").unwrap();
            let staging = tempfile::tempdir_in(&output_a).unwrap();
            let source = staging.path().join("poster.png");
            fs::write(&source, b"interrupted").unwrap();
            let mut opts = options(&output_a);
            opts.overwrite = true;
            publish_file(source, target.clone(), &opts, &mut HashSet::new(), &mut journal).unwrap();
            let log = journal.log_path.clone();
            let scope = log.with_extension("scope");
            drop(journal);

            if legacy {
                fs::remove_file(registry.join(REGISTRY_OUTPUT)).unwrap();
                assert!(recover_pending_publications(&output_b, &store).unwrap().unreadable.is_empty());
                assert!(registry.join(REGISTRY_OUTPUT).is_file());
            }
            let lock = |path: &Path| fs::OpenOptions::new().read(true).share_mode(0).open(path).unwrap();
            let guards = (lock(&log), lock(&scope));
            let input = fixture.path().join("next.pkg");
            write_package(&input);
            let unrelated = extract_package(repkg_fixture(), input.to_str().unwrap(), &options(&output_b), &store).unwrap();
            assert!(unrelated.unreadable_logs.is_empty());
            assert_eq!(fs::read(output_b.join("a/poster.png")).unwrap(), b"first");

            let overlap = extract_package(repkg_fixture(), input.to_str().unwrap(), &options(&child), &store).unwrap();
            assert_eq!(overlap.published_files, 0);
            assert_eq!(overlap.unreadable_logs.len(), 1);
            assert_eq!(overlap.unreadable_logs[0].path, log);
            let blocked = [output_a.canonicalize().unwrap()];
            assert_eq!(overlap.unreadable_logs[0].blocked_paths.as_deref(), Some(blocked.as_slice()));
            assert_eq!(fs::read(&target).unwrap(), b"interrupted");

            let parent_result = extract_package(repkg_fixture(), input.to_str().unwrap(), &options(&parent), &store).unwrap();
            assert_eq!(parent_result.unreadable_logs[0].blocked_paths.as_deref(), Some(blocked.as_slice()));
            assert_eq!(parent_result.skipped_paths, [output_a]);
            assert_eq!(fs::read(&target).unwrap(), b"interrupted");
            assert_eq!(fs::read(output_b.join("poster.png")).unwrap(), b"second");

            drop(guards);
            assert!(recover_pending_publications(&child, &store).unwrap().unreadable.is_empty());
            assert_eq!(fs::read(target).unwrap(), b"original");
            assert!(!registry.exists());
        }
    }

    #[test]
    fn completed_extractions_leave_no_empty_registry_groups() {
        let fixture = tempfile::tempdir().unwrap();
        let store = fixture.path().join("private");
        create_private_directory(&store).unwrap();
        let store = store.canonicalize().unwrap();
        let legacy_empty = store.join("0".repeat(64));
        let other = store.join("f".repeat(64));
        fs::create_dir(&legacy_empty).unwrap();
        fs::create_dir(&other).unwrap();
        fs::write(other.join("keep.txt"), b"unrelated").unwrap();
        let input = fixture.path().join("scene.pkg");
        write_package(&input);
        for id in 0..4 {
            let output = fixture.path().join(format!("output-{id}"));
            extract_package(repkg_fixture(), input.to_str().unwrap(), &options(&output), &store).unwrap();
            assert!(!registry_path(&store, &output.canonicalize().unwrap()).exists());
        }
        assert!(!legacy_empty.exists());
        assert_eq!(fs::read(other.join("keep.txt")).unwrap(), b"unrelated");
    }

    #[test]
    fn recovery_preserves_the_published_file_when_its_backup_has_changed() {
        let output = tempfile::tempdir().unwrap();
        let target = output.path().join("scene.txt");
        let staged = tempfile::tempdir_in(output.path()).unwrap();
        fs::write(&target, b"original").unwrap();
        fs::write(staged.path().join("scene.txt"), b"published").unwrap();
        let mut opts = options(output.path());
        opts.only_images = false;
        opts.overwrite = true;
        let mut journal = fixture_journal(output.path()).unwrap();
        publish_files(staged.path(), output.path(), &opts, &mut HashSet::new(), &mut journal).unwrap();
        let backup = journal.backup_dir.join("item-0");
        fs::write(&backup, b"changed backup").unwrap();
        drop(journal);

        let report = recover_fixture(output.path()).unwrap();
        assert_eq!(report.conflicts.len(), 1);
        assert_eq!(fs::read(target).unwrap(), b"published");
        assert_eq!(fs::read(backup).unwrap(), b"changed backup");
    }

    #[test]
    fn failed_rollback_preserves_backup_directory_and_reports_recovery_path() {
        use std::os::windows::fs::OpenOptionsExt;

        let root = tempfile::tempdir().unwrap();
        let output = root.path().join("output");
        fs::create_dir_all(&output).unwrap();
        let target = output.join("locked.txt");
        fs::write(&target, b"original-content").unwrap();

        let staging = tempfile::tempdir_in(&output).unwrap();
        let replacement = staging.path().join("locked.txt");
        fs::write(&replacement, b"new-content").unwrap();

        let mut journal = fixture_journal(&output).unwrap();
        let mut opts = options(&output);
        opts.only_images = false;
        opts.overwrite = true;
        publish_files(
            staging.path(),
            &output,
            &opts,
            &mut HashSet::new(),
            &mut journal,
        )
        .unwrap();

        let lock = fs::OpenOptions::new()
            .read(true)
            .share_mode(0)
            .open(&target)
            .unwrap();
        let backup_dir_path = journal.backup_dir.clone();
        let rollback_err = journal.rollback().unwrap_err();
        drop(lock);

        assert!(
            rollback_err.to_lowercase().contains(&crate::workshop_preview::clean_windows_path(&backup_dir_path).to_lowercase()),
            "{rollback_err}",
        );
        assert!(backup_dir_path.is_dir());
        let retained_backup = backup_dir_path.join("item-0");
        assert_eq!(fs::read(retained_backup).unwrap(), b"original-content");
    }

    #[test]
    fn rollback_does_not_overwrite_newer_writes_from_another_task() {
        let root = tempfile::tempdir().unwrap();
        let output = root.path().join("output");
        fs::create_dir_all(&output).unwrap();
        let target = output.join("shared.txt");
        fs::write(&target, b"before-task-a").unwrap();

        let staging_a = tempfile::tempdir_in(&output).unwrap();
        fs::write(staging_a.path().join("shared.txt"), b"written-by-task-a").unwrap();

        let mut journal_a = fixture_journal(&output).unwrap();
        let mut opts = options(&output);
        opts.only_images = false;
        opts.overwrite = true;
        publish_files(
            staging_a.path(),
            &output,
            &opts,
            &mut HashSet::new(),
            &mut journal_a,
        )
        .unwrap();

        // Simulate task B overwriting the file with newer content before task A rolls back.
        fs::write(&target, b"written-by-task-b").unwrap();

        let backup_dir_path = journal_a.backup_dir.clone();
        let err = journal_a.rollback().unwrap_err();
        assert!(err.contains("已被其他任务修改"));
        assert_eq!(fs::read(&target).unwrap(), b"written-by-task-b");
        assert!(backup_dir_path.is_dir());
    }

    #[test]
    fn rollback_preserves_large_in_place_edit_with_same_size_and_timestamp() {
        let output = tempfile::tempdir().unwrap();
        let target = output.path().join("shared.bin");
        let staging = tempfile::tempdir_in(output.path()).unwrap();
        let size = 80 * 1024;
        let updated = vec![b'b'; size];
        fs::write(&target, b"original").unwrap();
        fs::write(staging.path().join("shared.bin"), vec![b'a'; size]).unwrap();

        let mut journal = fixture_journal(output.path()).unwrap();
        let mut opts = options(output.path());
        opts.only_images = false;
        opts.overwrite = true;
        publish_files(
            staging.path(),
            output.path(),
            &opts,
            &mut HashSet::new(),
            &mut journal,
        )
        .unwrap();
        let before = file_version(&target).unwrap();
        fs::write(&target, &updated).unwrap();
        fs::OpenOptions::new()
            .write(true)
            .open(&target)
            .unwrap()
            .set_times(fs::FileTimes::new().set_modified(before.modified.unwrap()))
            .unwrap();
        let after = file_version(&target).unwrap();
        assert!(before.file_id.is_some());
        assert_eq!(after.file_id, before.file_id);
        assert_eq!(after.len, before.len);
        assert_eq!(after.modified, before.modified);

        let backup = journal.backup_dir.join("item-0");
        let error = journal.rollback().unwrap_err();
        assert!(error.contains("已被其他任务修改"));
        assert_eq!(fs::read(target).unwrap(), updated);
        assert_eq!(fs::read(backup).unwrap(), b"original");
    }

    #[test]
    fn rollback_preserves_same_content_file_replaced_by_another_task() {
        let root = tempfile::tempdir().unwrap();
        let output = root.path().join("output");
        fs::create_dir_all(&output).unwrap();
        let target = output.join("shared.txt");

        let staging_a = tempfile::tempdir_in(&output).unwrap();
        fs::write(staging_a.path().join("shared.txt"), b"identical-content").unwrap();

        let mut journal_a = fixture_journal(&output).unwrap();
        let mut opts = options(&output);
        opts.only_images = false;
        opts.overwrite = false;
        publish_files(
            staging_a.path(),
            &output,
            &opts,
            &mut HashSet::new(),
            &mut journal_a,
        )
        .unwrap();

        // Simulate another task replacing the file with a new file that has identical bytes.
        fs::remove_file(&target).unwrap();
        fs::write(&target, b"identical-content").unwrap();

        let err = journal_a.rollback().unwrap_err();
        assert!(err.contains("已被其他任务修改"));
        assert_eq!(fs::read(&target).unwrap(), b"identical-content");
    }
}
