use crate::core_engine::{self, path_safety, ExtractRequest, FilterMode, MAX_PACKAGE_ENTRY_PATH_BYTES};
use fs2::FileExt;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet, VecDeque};
use std::fs;
use std::io::{self, BufRead, Read, Seek, SeekFrom, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use tauri::window::{ProgressBarState, ProgressBarStatus};
use tauri::Emitter;

pub const EXTRACT_PROGRESS_EVENT: &str = "extract-progress";
pub const EXTRACT_CANCELLED_ERROR: &str = "extract_cancelled";

#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractProgressEvent {
    pub job_id: String,
    pub current: usize,
    pub total: usize,
    pub entry_path: String,
    pub stage: &'static str,
}

#[derive(Default)]
struct ExtractionCancellationState {
    active: HashMap<String, Arc<AtomicBool>>,
    early: VecDeque<String>,
}

fn cancellation_state() -> &'static Mutex<ExtractionCancellationState> {
    static STATE: OnceLock<Mutex<ExtractionCancellationState>> = OnceLock::new();
    STATE.get_or_init(|| Mutex::new(ExtractionCancellationState::default()))
}

struct ExtractionJobGuard {
    job_id: Option<String>,
    cancel: Arc<AtomicBool>,
}

impl ExtractionJobGuard {
    fn register(job_id: Option<String>) -> Self {
        let cancel = Arc::new(AtomicBool::new(false));
        let valid_id = job_id.filter(|id| !id.trim().is_empty() && id.len() <= 64);
        if let Some(ref id) = valid_id {
            if let Ok(mut state) = cancellation_state().lock() {
                if let Some(pos) = state.early.iter().position(|queued| queued == id) {
                    state.early.remove(pos);
                    cancel.store(true, Ordering::Relaxed);
                }
                state.active.insert(id.clone(), Arc::clone(&cancel));
            }
        }
        Self {
            job_id: valid_id,
            cancel,
        }
    }
}

impl Drop for ExtractionJobGuard {
    fn drop(&mut self) {
        if let Some(id) = self.job_id.take() {
            if let Ok(mut state) = cancellation_state().lock() {
                state.active.remove(&id);
            }
        }
    }
}

fn request_job_cancellation(job_id: &str) {
    if job_id.trim().is_empty() || job_id.len() > 64 {
        return;
    }
    if let Ok(mut state) = cancellation_state().lock() {
        if let Some(flag) = state.active.get(job_id) {
            flag.store(true, Ordering::Relaxed);
            return;
        }
        if !state.early.iter().any(|queued| queued == job_id) {
            if state.early.len() == 64 {
                state.early.pop_front();
            }
            state.early.push_back(job_id.to_owned());
        }
    }
}

#[tauri::command]
pub fn cancel_extraction(job_id: String) {
    request_job_cancellation(&job_id);
}

#[tauri::command]
pub fn set_extraction_taskbar_progress(
    window: tauri::WebviewWindow,
    status: String,
    progress: Option<u64>,
) -> Result<(), String> {
    let bar_status = match status.as_str() {
        "indeterminate" => ProgressBarStatus::Indeterminate,
        "normal" => ProgressBarStatus::Normal,
        "error" => ProgressBarStatus::Error,
        "paused" => ProgressBarStatus::Paused,
        _ => ProgressBarStatus::None,
    };
    let value = match bar_status {
        ProgressBarStatus::Normal | ProgressBarStatus::Error | ProgressBarStatus::Paused => {
            progress.map(|p| p.min(100))
        }
        _ => None,
    };
    let _ = window.set_progress_bar(ProgressBarState {
        status: Some(bar_status),
        progress: value,
    });
    Ok(())
}

#[derive(Deserialize)]
pub struct ExtractOptions {
    pub output: String,
    pub folder_name: Option<String>,
    #[serde(default)]
    pub only_images: bool,
    #[serde(default)]
    pub selection: Option<repkg_core::browser::Selection>,
    pub filter_mode: Option<String>,
    #[serde(default)]
    pub filter_exts: Option<String>,
    #[serde(default)]
    pub keep_raw_tex: bool,
    #[serde(default)]
    pub write_tex_json: bool,
    #[serde(default)]
    pub copy_project: bool,
    #[serde(default)]
    pub use_project_name: bool,
    pub single_dir: bool,
    pub no_tex_convert: bool,
    pub overwrite: bool,
}

#[tauri::command]
pub async fn extract_pkg(
    app: tauri::AppHandle,
    tasks: tauri::State<'_, crate::ActiveTasks>,
    input: String,
    options: ExtractOptions,
    job_id: Option<String>,
) -> Result<ExtractionResult, String> {
    let guard = tasks.start()?;
    let job_guard = ExtractionJobGuard::register(job_id);
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = guard;
        let job_id = job_guard.job_id.clone();
        let cancel = Arc::clone(&job_guard.cancel);
        let mut last_emit = Instant::now() - Duration::from_secs(1);
        let mut last_stage = "";
        let result = extract_package_with_hooks(
            &input,
            &options,
            &recovery_store()?,
            Some(&cancel),
            &mut |progress| {
                let Some(ref id) = job_id else {
                    return;
                };
                let is_boundary = progress.current <= 1
                    || (progress.total > 0 && progress.current >= progress.total)
                    || progress.stage != last_stage;
                if !is_boundary && last_emit.elapsed() < Duration::from_millis(80) {
                    return;
                }
                last_emit = Instant::now();
                last_stage = progress.stage;
                let _ = app.emit(
                    EXTRACT_PROGRESS_EVENT,
                    ExtractProgressEvent {
                        job_id: id.clone(),
                        current: progress.current,
                        total: progress.total,
                        entry_path: progress.entry_path.to_owned(),
                        stage: progress.stage,
                    },
                );
            },
        );
        drop(job_guard);
        result
    })
    .await
    .map_err(|error| error.to_string())?
}

#[tauri::command]
pub(crate) async fn retry_extract_recovery(
    tasks: tauri::State<'_, crate::ActiveTasks>,
    path: String,
) -> Result<RecoveryReport, String> {
    let guard = tasks.start()?;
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
        (ok != 0).then_some((
            info.dwVolumeSerialNumber,
            ((info.nFileIndexHigh as u64) << 32) | (info.nFileIndexLow as u64),
        ))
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
        write_publish_record(&mut log, &PublishRecord::Registered { output: canonical })
            .map_err(|error| output_error(&log_path, error))?;
        Ok(Self {
            output: output.to_path_buf(),
            backup_dir: backup_dir.keep(),
            log_path,
            log,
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
    ) -> Result<u64, String> {
        let offset = self.log.stream_position()
            .map_err(|error| output_error(&self.log_path, error))?;
        let relative = target.strip_prefix(&self.output).map_err(|error| error.to_string())?;
        self.append(&PublishRecord::Write {
            target: relative.to_path_buf(),
            backup,
            version: version.clone(),
        })?;
        Ok(offset)
    }

    fn discard_write(&mut self, offset: u64) -> Result<(), String> {
        truncate_publish_log(&mut self.log, offset)
            .map_err(|error| output_error(&self.log_path, error))
    }

    fn commit(mut self) -> Result<Vec<String>, String> {
        self.append(&PublishRecord::Committed)?;
        drop(self.log);
        let warnings = match recover_publication(&self.output, &self.log_path, None) {
            Ok(report) => report.cleanup,
            Err(error) => vec![error],
        };
        Ok(warnings)
    }

    fn rollback(self) -> Result<(), String> {
        drop(self.log);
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

    let logs = fs::read_dir(directory).and_then(|entries| {
        entries.map(|entry| entry.map(|entry| entry.path())).filter(|entry| {
            entry.as_ref().map_or(true, |path| {
                path.extension().is_some_and(|ext| ext == "jsonl")
                    && path.file_name().is_some_and(|name| name.to_string_lossy().starts_with(BACKUP_PREFIX))
            })
        }).collect::<io::Result<Vec<_>>>()
    });
    let logs = match logs {
        Ok(logs) => logs,
        Err(error) => return report.report_unreadable(directory, error, indexed.ok().flatten().map(|output| vec![output])),
    };
    if logs.is_empty() {
        if let Err(error) = remove_empty_registry(directory) {
            report.cleanup.push(error);
        }
        return;
    }

    let output = match indexed {
        Ok(Some(output)) => output,
        Ok(None) => {
            for log in logs {
                report.report_unreadable(&log, "缺少事务输出目录索引", None);
            }
            return;
        }
        Err(error) => {
            report.report_unreadable(directory, error, None);
            return;
        }
    };
    if paths_overlap(&output, selected) {
        for log in logs {
            match recover_publication(&output, &log, Some(selected)) {
                Ok(recovered) => {
                    report.conflicts.extend(recovered.conflicts);
                    report.cleanup.extend(recovered.cleanup);
                }
                Err(error) => report.report_unreadable(&log, error, Some(vec![output.clone()])),
            }
        }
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
            if let Err(error) = remove_if_present(log_path)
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

pub(crate) fn is_single_normal_component(name: &str) -> bool {
    let mut parts = Path::new(name).components();
    matches!(parts.next(), Some(Component::Normal(part)) if part == name) && parts.next().is_none()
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

fn filter_mode(options: &ExtractOptions) -> Result<FilterMode, String> {
    if let Some(s) = &options.selection {
        return Ok(FilterMode::Selected { version: s.version.clone(), indices: s.indices.clone() });
    }
    let extensions = || {
        options.filter_exts.as_deref().unwrap_or_default().split(',')
            .map(|ext| ext.trim().trim_start_matches('.').to_ascii_lowercase())
            .filter(|ext| !ext.is_empty()).collect()
    };
    match options.filter_mode.as_deref() {
        Some("all") => Ok(FilterMode::All),
        Some("media") => Ok(FilterMode::Media),
        Some("only_exts") => Ok(FilterMode::OnlyExts(extensions())),
        Some("ignore_exts") => Ok(FilterMode::IgnoreExts(extensions())),
        None if options.only_images => Ok(FilterMode::Media),
        None => Ok(FilterMode::All),
        Some(mode) => Err(format!("无效的提取过滤模式: {mode}")),
    }
}

fn project_folder_name(title: &str) -> Option<String> {
    let mut name = String::new();
    for ch in title.trim().chars() {
        let ch = if path_safety::unsafe_name_char(ch) { '_' } else { ch };
        if name.len() + ch.len_utf8() > 255 {
            break;
        }
        name.push(ch);
    }
    let name = name.trim_end_matches([' ', '.']);
    if name.is_empty() {
        None
    } else if path_safety::is_reserved_name(name) {
        let limit = (0..=name.len().min(254)).rev().find(|&i| name.is_char_boundary(i)).unwrap_or(0);
        Some(format!("_{}", name[..limit].trim_end_matches([' ', '.'])))
    } else {
        Some(name.to_owned())
    }
}

const MAX_EMBEDDED_PROJECT_BYTES: usize = 4 * 1024 * 1024;
const MAX_EMBEDDED_PREVIEW_BYTES: usize = 64 * 1024 * 1024;

fn read_le_i32(reader: &mut impl Read) -> io::Result<i32> {
    let mut bytes = [0u8; 4];
    reader.read_exact(&mut bytes)?;
    Ok(i32::from_le_bytes(bytes))
}

fn read_sized_bytes(reader: &mut impl Read, max: usize) -> io::Result<Vec<u8>> {
    let count = usize::try_from(read_le_i32(reader)?)
        .ok()
        .filter(|&count| count <= max)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "Invalid package field length"))?;
    let mut bytes = Vec::new();
    reader.take(count as u64).read_to_end(&mut bytes)?;
    if bytes.len() != count {
        return Err(io::ErrorKind::UnexpectedEof.into());
    }
    Ok(bytes)
}

fn read_embedded_package_entry(
    package_path: &Path,
    entry_name: &str,
    max_bytes: usize,
) -> io::Result<Option<Vec<u8>>> {
    let mut reader = io::BufReader::new(fs::File::open(package_path)?);
    let end = reader.seek(SeekFrom::End(0))?;
    reader.seek(SeekFrom::Start(0))?;
    let _magic = read_sized_bytes(&mut reader, 32)?;
    let remaining = end.saturating_sub(reader.stream_position()?);
    let max_entries = usize::try_from(remaining / 12).unwrap_or(usize::MAX);
    let count = usize::try_from(read_le_i32(&mut reader)?)
        .ok()
        .filter(|&count| count <= max_entries)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "Invalid package entry count"))?;
    let mut matched = None;
    for _ in 0..count {
        let path_bytes =
            read_sized_bytes(&mut reader, MAX_PACKAGE_ENTRY_PATH_BYTES)?;
        let offset = u32::try_from(read_le_i32(&mut reader)?)
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "Invalid package offset"))?;
        let length = u32::try_from(read_le_i32(&mut reader)?)
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "Invalid package length"))?;
        if matched.is_none()
            && std::str::from_utf8(&path_bytes)
                .is_ok_and(|path| path.eq_ignore_ascii_case(entry_name))
        {
            matched = Some((offset, length));
        }
    }
    let Some((offset, length)) = matched else {
        return Ok(None);
    };
    let length = length as usize;
    if length > max_bytes {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "Embedded package entry exceeds size limit"));
    }
    let data_start = reader.stream_position()?;
    let start = data_start
        .checked_add(u64::from(offset))
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "Package offset overflow"))?;
    let entry_end = start
        .checked_add(length as u64)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "Package length overflow"))?;
    if entry_end > end {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "Package entry outside input",
        ));
    }
    reader.seek(SeekFrom::Start(start))?;
    let mut bytes = Vec::new();
    reader.take(length as u64).read_to_end(&mut bytes)?;
    if bytes.len() != length {
        return Err(io::ErrorKind::UnexpectedEof.into());
    }
    Ok(Some(bytes))
}

enum ProjectSource<'a> {
    Disk(&'a Path),
    Embedded(&'a Path),
}

fn copy_project_files(
    source: ProjectSource<'_>,
    staging: &Path,
    project: &[u8],
    info: Option<&serde_json::Value>,
) -> io::Result<Vec<PathBuf>> {
    let project_path = staging.join("project.json");
    fs::write(&project_path, project)?;
    let mut files = vec![project_path];
    if let Some(preview) = info.and_then(|value| value["preview"].as_str()) {
        if path_safety::valid_file_name(preview) && !preview.eq_ignore_ascii_case("project.json") {
            let target = staging.join(preview);
            match source {
                ProjectSource::Disk(directory) => {
                    let path = directory.join(preview);
                    match fs::symlink_metadata(&path) {
                        Ok(metadata) if metadata.is_file() => {
                            fs::copy(path, &target)?;
                            files.push(target);
                        }
                        Ok(_) => {}
                        Err(error) if error.kind() == io::ErrorKind::NotFound => {}
                        Err(error) => return Err(error),
                    }
                }
                ProjectSource::Embedded(package_path) => {
                    if let Ok(Some(bytes)) = read_embedded_package_entry(
                        package_path,
                        preview,
                        MAX_EMBEDDED_PREVIEW_BYTES,
                    ) {
                        fs::write(&target, bytes)?;
                        files.push(target);
                    }
                }
            }
        }
    }
    Ok(files)
}

struct StageProgress<'a> {
    current: usize,
    total: usize,
    entry_path: &'a str,
    stage: &'static str,
}

#[cfg(test)]
fn extract_package(
    input: &str,
    options: &ExtractOptions,
    store: &Path,
) -> Result<ExtractionResult, String> {
    extract_package_with_hooks(input, options, store, None, &mut |_| {})
}

fn check_extract_cancelled(cancel: Option<&AtomicBool>) -> Result<(), String> {
    if cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
        return Err(EXTRACT_CANCELLED_ERROR.into());
    }
    Ok(())
}

fn extract_package_with_hooks(
    input: &str,
    options: &ExtractOptions,
    store: &Path,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(StageProgress<'_>),
) -> Result<ExtractionResult, String> {
    check_extract_cancelled(cancel)?;
    let input_path = Path::new(input);
    if !input_path.is_file() {
        return Err(format!("无法读取待提取文件: {input}"));
    }
    if options.output.trim().is_empty() {
        return Err("提取路径为空".into());
    }
    if let Some(name) = &options.folder_name {
        if !is_single_normal_component(name) || !path_safety::valid_file_name(name) {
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

    let mut last_total = 0usize;
    let mut last_current = 0usize;
    core_engine::extract_file_with_hooks(
        &ExtractRequest {
            input: input_path.to_owned(),
            output: staging.path().to_owned(),
            filter: filter_mode(options)?,
            no_tex_convert: options.no_tex_convert,
            keep_raw_tex: options.keep_raw_tex,
            write_tex_json: options.write_tex_json,
            overwrite: options.overwrite,
        },
        cancel,
        &mut |progress| {
            last_current = progress.current;
            last_total = progress.total;
            on_progress(StageProgress {
                current: progress.current,
                total: progress.total,
                entry_path: progress.entry_path,
                stage: "extracting",
            });
        },
    )
    .map_err(|error| {
        if error.kind() == io::ErrorKind::Interrupted {
            EXTRACT_CANCELLED_ERROR.to_owned()
        } else {
            format!("提取失败: {error}")
        }
    })?;

    check_extract_cancelled(cancel)?;
    on_progress(StageProgress {
        current: last_total.max(last_current),
        total: last_total,
        entry_path: "",
        stage: "publishing",
    });

    let source = input_path.parent().unwrap_or_else(|| Path::new("."));
    let is_mpkg = input_path.extension().is_some_and(|ext| ext.eq_ignore_ascii_case("mpkg"));
    let is_package = is_mpkg || input_path.extension().is_some_and(|ext| ext.eq_ignore_ascii_case("pkg"));
    let use_project_name = options.use_project_name && options.folder_name.is_some() && is_package;
    let project = if (options.copy_project && options.selection.is_none()) || use_project_name {
        let embedded = || {
            if !is_package {
                return Ok(None);
            }
            read_embedded_package_entry(input_path, "project.json", MAX_EMBEDDED_PROJECT_BYTES)
                .map(|project| project.map(|bytes| (ProjectSource::Embedded(input_path), bytes)))
        };
        let disk = || {
            let path = source.join("project.json");
            match fs::read(&path) {
                Ok(bytes) => Ok(Some((ProjectSource::Disk(source), bytes))),
                Err(error) if options.copy_project && options.selection.is_none() && error.kind() != io::ErrorKind::NotFound => {
                    Err(output_error(&path, error))
                }
                Err(_) => Ok(None),
            }
        };
        if is_mpkg {
            match embedded() {
                Ok(Some(project)) => Some(project),
                Ok(None) => disk()?,
                Err(_) => None,
            }
        } else {
            disk()?.or_else(|| embedded().ok().flatten())
        }
    } else {
        None
    };
    let project_info: Option<serde_json::Value> = project.as_ref()
        .and_then(|(_, bytes)| serde_json::from_slice(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(bytes)).ok());
    let folder_name = if use_project_name {
        project_info.as_ref().and_then(|value| value["title"].as_str())
            .and_then(project_folder_name).or_else(|| options.folder_name.clone())
    } else {
        options.folder_name.clone()
    };
    let project_files = if let Some((source, project)) = project.filter(|_| options.copy_project && options.selection.is_none()) {
        copy_project_files(
            source,
            staging.path(),
            &project,
            project_info.as_ref(),
        )
        .map_err(|error| output_error(staging.path(), error))?
    } else {
        Vec::new()
    };

    check_extract_cancelled(cancel)?;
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
    let destination = match &folder_name {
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
    let publish = (|| {
        let mut published_names = HashSet::new();
        for source in project_files {
            let target = destination.join(source.file_name().expect("staged project filename"));
            publish_file(source, target, options, &mut published_names, &mut journal)?;
        }
        publish_files(staging.path(), &destination, options, &mut published_names, &mut journal)
    })();
    if let Err(error) = publish {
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
        } else if kind.is_file() {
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

#[derive(Serialize)]
pub struct FileInfo {
    pub is_dir: bool,
    pub size: u64,
}

#[derive(Debug, PartialEq, Eq, Serialize)]
pub struct ExtractFileEntry {
    pub name: String,
    pub path: String,
    pub size: u64,
}

fn is_supported_extract_file(path: &Path) -> bool {
    path.extension()
        .and_then(|ext| ext.to_str())
        .is_some_and(|ext| {
            ext.eq_ignore_ascii_case("pkg")
                || ext.eq_ignore_ascii_case("mpkg")
                || ext.eq_ignore_ascii_case("tex")
        })
}

pub(crate) fn is_reparse_point(metadata: &fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        use windows_sys::Win32::Storage::FileSystem::FILE_ATTRIBUTE_REPARSE_POINT;
        metadata.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0
    }
    #[cfg(not(windows))]
    {
        let _ = metadata;
        false
    }
}

fn push_extract_file(
    path: &Path,
    size: u64,
    seen: &mut HashSet<PathBuf>,
    entries: &mut Vec<ExtractFileEntry>,
) {
    if !is_supported_extract_file(path) {
        return;
    }
    let cleaned = crate::workshop_preview::clean_windows_path(path);
    let key = publication_path_key(Path::new(&cleaned));
    if !seen.insert(key) {
        return;
    }
    let name = path
        .file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_else(|| cleaned.clone());
    entries.push(ExtractFileEntry {
        name,
        path: cleaned,
        size,
    });
}

fn scan_extract_directory(
    directory: &Path,
    seen: &mut HashSet<PathBuf>,
    entries: &mut Vec<ExtractFileEntry>,
) {
    let Ok(read_dir) = fs::read_dir(directory) else {
        return;
    };
    let mut children: Vec<_> = read_dir.flatten().collect();
    children.sort_by_key(|entry| entry.file_name());
    for child in children {
        let Ok(file_type) = child.file_type() else {
            continue;
        };
        if file_type.is_symlink() {
            continue;
        }
        let path = child.path();
        let Ok(metadata) = fs::symlink_metadata(&path) else {
            continue;
        };
        if is_reparse_point(&metadata) {
            continue;
        }
        if metadata.is_dir() {
            scan_extract_directory(&path, seen, entries);
        } else if metadata.is_file() {
            push_extract_file(&path, metadata.len(), seen, entries);
        }
    }
}

fn collect_extract_files_sync(paths: &[String]) -> Vec<ExtractFileEntry> {
    let mut seen = HashSet::new();
    let mut entries = Vec::new();
    for raw in paths {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let path = Path::new(trimmed);
        let Ok(metadata) = fs::metadata(path) else {
            continue;
        };
        if metadata.is_dir() {
            scan_extract_directory(path, &mut seen, &mut entries);
        } else if metadata.is_file() {
            push_extract_file(path, metadata.len(), &mut seen, &mut entries);
        }
    }
    entries
}

#[tauri::command]
pub async fn collect_extract_files(paths: Vec<String>) -> Result<Vec<ExtractFileEntry>, String> {
    tauri::async_runtime::spawn_blocking(move || collect_extract_files_sync(&paths))
        .await
        .map_err(|error| error.to_string())
}

#[tauri::command]
pub async fn get_file_info(path: String) -> Result<FileInfo, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let metadata = fs::metadata(&path).map_err(|error| format!("无法获取文件信息: {error}"))?;
        Ok(FileInfo {
            is_dir: metadata.is_dir(),
            size: metadata.len(),
        })
    })
    .await
    .map_err(|error| error.to_string())?
}

#[cfg(all(test, windows))]
mod tests {
    use super::*;
    use std::io::Write;
    use std::process::Command;

    #[test]
    fn file_metadata_is_available_through_the_async_command() {
        let temporary = tempfile::tempdir().unwrap();
        let path = temporary.path().join("wallpaper.pkg");
        fs::write(&path, b"package").unwrap();
        let info = tauri::async_runtime::block_on(get_file_info(path.to_string_lossy().into_owned()))
            .unwrap();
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
            selection: None,
            filter_mode: None,
            filter_exts: None,
            keep_raw_tex: false,
            write_tex_json: false,
            copy_project: false,
            use_project_name: false,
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
        extract_package(input, options, &fixture_store(Path::new(&options.output)))
    }

    #[test]
    fn project_title_is_sanitized_and_falls_back_to_the_requested_folder() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.use_project_name = true;
        opts.folder_name = Some("workshop-id".into());
        for (project, expected) in [
            (Some(r#"{"title":" Scenery:/? . "}"#), "Scenery___"),
            (Some(r#"{"title":"CON.wallpaper"}"#), "_CON.wallpaper"),
            (Some(r#"{"title":"  ..  "}"#), "workshop-id"),
            (None, "workshop-id"),
        ] {
            let project_path = root.path().join("project.json");
            if let Some(project) = project {
                fs::write(&project_path, project).unwrap();
            } else {
                fs::remove_file(project_path).unwrap();
            }
            opts.overwrite = true;
            let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
            assert_eq!(Path::new(&result.output).file_name().unwrap(), expected);
        }
    }

    #[test]
    fn project_files_bypass_filter_and_reject_a_preview_outside_the_source() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("source/scene.pkg");
        fs::create_dir(input.parent().unwrap()).unwrap();
        write_package(&input);
        fs::write(root.path().join("escape.jpg"), b"outside").unwrap();
        let preview = input.with_file_name("thumbnail.webp");
        fs::write(&preview, b"local preview").unwrap();
        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.copy_project = true;
        opts.filter_mode = Some("only_exts".into());
        opts.filter_exts = Some(" .PNG, , mp3 ".into());
        for (name, expected_files) in [("thumbnail.webp", 4), ("../escape.jpg", 3)] {
            let project = serde_json::json!({"title": "Example", "preview": name}).to_string();
            fs::write(input.with_file_name("project.json"), &project).unwrap();
            opts.folder_name = Some(format!("result-{expected_files}"));
            let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
            let destination = Path::new(&result.output);
            assert_eq!(result.published_files, expected_files);
            assert_eq!(fs::read_to_string(destination.join("project.json")).unwrap(), project);
            if name == "thumbnail.webp" {
                assert_eq!(fs::read(destination.join(name)).unwrap(), b"local preview");
            }
            assert!(!destination.join("escape.jpg").exists());
            assert!(!destination.join("b/scene.json").exists());
        }
    }

    #[test]
    fn overwrite_failure_rolls_back_project_and_preview_together() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        fs::write(input.with_file_name("project.json"), br#"{"preview":"thumbnail.webp"}"#).unwrap();
        fs::write(input.with_file_name("thumbnail.webp"), b"new preview").unwrap();
        let output = root.path().join("output");
        fs::create_dir_all(output.join("b/poster.png")).unwrap();
        fs::write(output.join("project.json"), b"old project").unwrap();
        fs::write(output.join("thumbnail.webp"), b"old preview").unwrap();
        let mut opts = options(&output);
        opts.copy_project = true;
        opts.overwrite = true;
        assert!(extract_fixture(input.to_str().unwrap(), &opts).is_err());
        assert_eq!(fs::read(output.join("project.json")).unwrap(), b"old project");
        assert_eq!(fs::read(output.join("thumbnail.webp")).unwrap(), b"old preview");
        assert!(!output.join("a/poster.png").exists());
    }

    #[test]
    fn standalone_tex_uses_the_requested_folder_and_bypasses_package_options() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("surface.tex");
        let mut bytes = b"TEXV0005\0TEXI0001\0".to_vec();
        for value in [9i32, 0, 1, 1, 1, 1, 0] {
            bytes.extend(value.to_le_bytes());
        }
        bytes.extend(b"TEXB0001\0");
        for value in [1i32, 1, 1, 1, 1] {
            bytes.extend(value.to_le_bytes());
        }
        bytes.push(150);
        fs::write(&input, bytes).unwrap();
        fs::write(input.with_file_name("project.json"), br#"{"title":"Neighbor"}"#).unwrap();
        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.folder_name = Some("surface".into());
        opts.use_project_name = true;
        opts.filter_mode = Some("only_exts".into());
        opts.filter_exts = Some("mp3".into());
        opts.write_tex_json = true;
        let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
        assert_eq!(result.published_files, 2);
        assert!(output.join("surface/surface.png").is_file());
        assert!(output.join("surface/surface.tex-json").is_file());
    }

    #[test]
    fn selected_entry_bypasses_media_filter_without_copying_siblings() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("scene.pkg");
        write_package(&input);
        fs::write(root.path().join("project.json"), b"{}").unwrap();
        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.copy_project = true;
        opts.selection = Some(repkg_core::browser::Selection {
            version: repkg_core::browser::list(&input).unwrap().version,
            indices: vec![3],
        });
        let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
        assert_eq!(result.published_files, 1);
        assert_eq!(fs::read(output.join("b/scene.json")).unwrap(), b"package metadata");
        assert!(!output.join("project.json").exists());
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
            assert_eq!(
                publication_path_key(&extraction.recovery_conflicts[0].target),
                publication_path_key(&target.canonicalize().unwrap()),
            );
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
            let extracted = extract_package(pkg.to_str().unwrap(), &opts, &store).unwrap();
            assert_eq!(extracted.recovery_conflicts.len(), 1);
            assert_eq!(extracted.skipped_paths, [target.clone()]);
            assert!(extracted.published_files > 0);
            assert_eq!(fs::read(&target).unwrap(), b"external edit");
            assert_eq!(fs::read(backup).unwrap(), b"original");
            assert!(recover_pending_publications(&neighbor, &store).unwrap().conflicts.is_empty());
        }
    }

    #[test]
    fn locked_records_only_block_overlapping_roots() {
        use std::os::windows::fs::OpenOptionsExt;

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
        drop(journal);

        let guard = fs::OpenOptions::new().read(true).share_mode(0).open(&log).unwrap();
        let input = fixture.path().join("next.pkg");
        write_package(&input);
        let unrelated = extract_package(input.to_str().unwrap(), &options(&output_b), &store).unwrap();
        assert!(unrelated.unreadable_logs.is_empty());
        assert_eq!(fs::read(output_b.join("a/poster.png")).unwrap(), b"first");

        let overlap = extract_package(input.to_str().unwrap(), &options(&child), &store).unwrap();
        assert_eq!(overlap.published_files, 0);
        assert_eq!(overlap.unreadable_logs.len(), 1);
        assert_eq!(overlap.unreadable_logs[0].path, log);
        let blocked = [output_a.canonicalize().unwrap()];
        assert_eq!(overlap.unreadable_logs[0].blocked_paths.as_deref(), Some(blocked.as_slice()));
        assert_eq!(fs::read(&target).unwrap(), b"interrupted");

        let parent_result = extract_package(input.to_str().unwrap(), &options(&parent), &store).unwrap();
        assert_eq!(parent_result.unreadable_logs[0].blocked_paths.as_deref(), Some(blocked.as_slice()));
        assert_eq!(parent_result.skipped_paths, [output_a]);
        assert_eq!(fs::read(&target).unwrap(), b"interrupted");
        assert_eq!(fs::read(output_b.join("poster.png")).unwrap(), b"second");

        drop(guard);
        assert!(recover_pending_publications(&child, &store).unwrap().unreadable.is_empty());
        assert_eq!(fs::read(target).unwrap(), b"original");
        assert!(!registry.exists());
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
            extract_package(input.to_str().unwrap(), &options(&output), &store).unwrap();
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

        let expected_backup = backup_dir_path.canonicalize().unwrap();
        assert!(
            rollback_err.to_lowercase().contains(&crate::workshop_preview::clean_windows_path(&expected_backup).to_lowercase()),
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

    #[test]
    fn mpkg_extracts_and_uses_project_title_folder_name() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("mobile.mpkg");
        write_package(&input);
        fs::write(
            root.path().join("project.json"),
            br#"{"title":"Mobile Scene"}"#,
        )
        .unwrap();
        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.folder_name = Some("mobile".into());
        opts.use_project_name = true;
        opts.only_images = false;

        let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
        let destination = Path::new(&result.output);
        assert_eq!(destination.file_name().unwrap(), "Mobile Scene");
        assert_eq!(
            fs::read(destination.join("b/scene.json")).unwrap(),
            b"package metadata"
        );
    }

    #[test]
    fn standalone_mpkg_prefers_embedded_project_and_preview_over_disk() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("3470764447.mpkg");
        fs::write(root.path().join("project.json"), br#"{"title":"Disk Title","preview":"preview.gif"}"#).unwrap();
        fs::write(root.path().join("preview.gif"), b"unrelated disk preview").unwrap();
        let poster_path = format!("{}poster.png", format!("{}/", "界".repeat(20)).repeat(5));
        assert!((256..=4096).contains(&poster_path.len()));
        let entries: &[(&str, &[u8])] = &[
            (&poster_path, b"poster"),
            (
                "project.json",
                br#"{"title":"Embedded Mobile Title","preview":"preview.gif"}"#,
            ),
            ("preview.gif", b"GIF89a"),
        ];
        let mut package = fs::File::create(&input).unwrap();
        let magic = b"PKGM0020";
        package.write_all(&(magic.len() as i32).to_le_bytes()).unwrap();
        package.write_all(magic).unwrap();
        package.write_all(&(entries.len() as i32).to_le_bytes()).unwrap();
        let mut offset = 0i32;
        for (name, content) in entries {
            package.write_all(&(name.len() as i32).to_le_bytes()).unwrap();
            package.write_all(name.as_bytes()).unwrap();
            package.write_all(&offset.to_le_bytes()).unwrap();
            package.write_all(&(content.len() as i32).to_le_bytes()).unwrap();
            offset += content.len() as i32;
        }
        for (_, content) in entries {
            package.write_all(content).unwrap();
        }
        drop(package);

        let output = root.path().join("output");
        fs::create_dir(&output).unwrap();
        let mut opts = options(&output);
        opts.folder_name = Some("3470764447".into());
        opts.use_project_name = true;
        opts.copy_project = true;
        opts.filter_mode = Some("only_exts".into());
        opts.filter_exts = Some("png".into());

        let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
        let destination = Path::new(&result.output);
        assert_eq!(destination.file_name().unwrap(), "Embedded Mobile Title");
        assert_eq!(fs::read(destination.join(&poster_path)).unwrap(), b"poster");
        assert_eq!(
            fs::read(destination.join("project.json")).unwrap(),
            br#"{"title":"Embedded Mobile Title","preview":"preview.gif"}"#
        );
        assert_eq!(fs::read(destination.join("preview.gif")).unwrap(), b"GIF89a");
    }

    #[test]
    fn project_preview_is_only_copied_from_the_selected_metadata_source() {
        use repkg_core::package::{write_package, Package, PackageEntry};

        let root = tempfile::tempdir().unwrap();
        let disk_project = br#"{"title":"Disk Title","preview":"disk.gif"}"#;
        let embedded_project = br#"{"title":"Embedded Title","preview":"embedded.gif"}"#;
        fs::write(root.path().join("project.json"), disk_project).unwrap();
        fs::write(root.path().join("embedded.gif"), b"unrelated disk preview").unwrap();

        for (name, include_project, title, project_bytes, excluded_preview) in [
            ("embedded.mpkg", true, "Embedded Title", embedded_project.as_slice(), "embedded.gif"),
            ("disk.pkg", true, "Disk Title", disk_project.as_slice(), "disk.gif"),
            ("fallback.mpkg", false, "Disk Title", disk_project.as_slice(), "disk.gif"),
        ] {
            let input = root.path().join(name);
            let mut entries = vec![PackageEntry::new("disk.gif".into(), b"unrelated package preview".to_vec())];
            if include_project {
                entries.push(PackageEntry::new("project.json".into(), embedded_project.to_vec()));
            }
            write_package(
                &mut fs::File::create(&input).unwrap(),
                &mut Package { magic: "PKGV0005".into(), entries, data_start: 0 },
            ).unwrap();

            let mut opts = options(&root.path().join(format!("{name}-output")));
            opts.folder_name = Some("fallback title".into());
            opts.use_project_name = true;
            opts.copy_project = true;
            opts.filter_mode = Some("only_exts".into());
            opts.filter_exts = Some("png".into());

            let result = extract_fixture(input.to_str().unwrap(), &opts).unwrap();
            let destination = Path::new(&result.output);
            assert_eq!(destination.file_name().unwrap(), title);
            assert_eq!(fs::read(destination.join("project.json")).unwrap(), project_bytes);
            assert!(!destination.join(excluded_preview).exists());
        }
    }

    #[test]
    fn embedded_package_reader_rejects_paths_over_4096_utf8_bytes() {
        let root = tempfile::tempdir().unwrap();
        let input = root.path().join("oversized.mpkg");
        let mut package = fs::File::create(&input).unwrap();
        let magic = b"PKGM0020";
        package.write_all(&(magic.len() as i32).to_le_bytes()).unwrap();
        package.write_all(magic).unwrap();
        package.write_all(&1i32.to_le_bytes()).unwrap();
        let path = format!("{}/x", "界".repeat(1365));
        assert_eq!(path.len(), 4097);
        package.write_all(&4097i32.to_le_bytes()).unwrap();
        package.write_all(path.as_bytes()).unwrap();
        package.write_all(&[0; 8]).unwrap();
        drop(package);

        let error = read_embedded_package_entry(&input, "project.json", MAX_EMBEDDED_PROJECT_BYTES)
            .unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert_eq!(error.to_string(), "Invalid package field length");
    }

    #[test]
    fn collect_extract_files_scans_folders_recursively_and_dedupes() {
        let root = tempfile::tempdir().unwrap();
        let nested = root.path().join("batch/sub");
        fs::create_dir_all(&nested).unwrap();
        let direct_pkg = root.path().join("direct.pkg");
        let nested_mpkg = nested.join("scene.MPKG");
        let nested_tex = root.path().join("batch/icon.tex");
        let ignored = nested.join("readme.txt");
        fs::write(&direct_pkg, b"pkg").unwrap();
        fs::write(&nested_mpkg, b"mpkg-data").unwrap();
        fs::write(&nested_tex, b"tex!").unwrap();
        fs::write(&ignored, b"ignore").unwrap();

        let entries = tauri::async_runtime::block_on(collect_extract_files(vec![
            direct_pkg.to_string_lossy().into_owned(),
            root.path().join("batch").to_string_lossy().into_owned(),
            nested_mpkg.to_string_lossy().to_uppercase(),
            ignored.to_string_lossy().into_owned(),
        ]))
        .unwrap();
        let names: Vec<_> = entries.iter().map(|entry| entry.name.as_str()).collect();
        assert_eq!(names, vec!["direct.pkg", "icon.tex", "scene.MPKG"]);
        assert_eq!(entries[0].size, 3);
        assert_eq!(entries[1].size, 4);
        assert_eq!(entries[2].size, 9);
    }

    #[test]
    fn early_cancellation_sets_job_flag_and_leaves_output_clean() {
        let id = "job-early-cancel-test-001";
        request_job_cancellation(id);
        let guard = ExtractionJobGuard::register(Some(id.to_owned()));
        assert!(guard.cancel.load(Ordering::Relaxed));

        let temp = tempfile::tempdir().unwrap();
        let tex = temp.path().join("scene.tex");
        fs::write(&tex, b"dummy").unwrap();
        let output = temp.path().join("out");
        let store = temp.path().join("store");
        fs::create_dir_all(&store).unwrap();
        let opts = ExtractOptions {
            output: output.to_string_lossy().into_owned(),
            folder_name: None,
            only_images: false,
            selection: None,
            filter_mode: None,
            filter_exts: None,
            keep_raw_tex: true,
            write_tex_json: false,
            copy_project: false,
            use_project_name: false,
            single_dir: false,
            no_tex_convert: true,
            overwrite: true,
        };
        let err = match extract_package_with_hooks(
            tex.to_str().unwrap(),
            &opts,
            &store,
            Some(&guard.cancel),
            &mut |_| {},
        ) {
            Err(error) => error,
            Ok(_) => panic!("expected cancelled error"),
        };
        assert_eq!(err, EXTRACT_CANCELLED_ERROR);
        assert!(!output.exists());
    }

    #[test]
    fn extract_package_emits_extracting_and_publishing_stages() {
        use repkg_core::package::{write_package, Package, PackageEntry};

        let temp = tempfile::tempdir().unwrap();
        let pkg = temp.path().join("scene.pkg");
        let mut package = Package {
            magic: "PKGV0001".to_owned(),
            data_start: 0,
            entries: vec![PackageEntry::new("notes/hero.txt".into(), b"hello".to_vec())],
        };
        write_package(&mut fs::File::create(&pkg).unwrap(), &mut package).unwrap();
        let output = temp.path().join("out");
        let store = temp.path().join("store");
        fs::create_dir_all(&store).unwrap();
        let opts = ExtractOptions {
            output: output.to_string_lossy().into_owned(),
            folder_name: None,
            only_images: false,
            selection: None,
            filter_mode: None,
            filter_exts: None,
            keep_raw_tex: true,
            write_tex_json: false,
            copy_project: false,
            use_project_name: false,
            single_dir: false,
            no_tex_convert: true,
            overwrite: true,
        };
        let mut stages: Vec<(usize, usize, String, &'static str)> = Vec::new();
        let res = extract_package_with_hooks(
            pkg.to_str().unwrap(),
            &opts,
            &store,
            None,
            &mut |p| stages.push((p.current, p.total, p.entry_path.to_owned(), p.stage)),
        )
        .unwrap();
        assert_eq!(res.published_files, 1);
        assert_eq!(stages.len(), 2);
        assert_eq!(stages[0], (1, 1, "notes/hero.txt".to_owned(), "extracting"));
        assert_eq!(stages[1], (1, 1, String::new(), "publishing"));
    }
}
