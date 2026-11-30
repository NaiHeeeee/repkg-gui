use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{self, ErrorKind};
use std::path::{Component, Path, PathBuf};
use std::time::UNIX_EPOCH;

#[derive(Serialize, Deserialize)]
pub struct ImportToEditorOptions {
    pub workshop_id: String,
    pub steamapps_path: String,
    pub scene_pkg_path: String,
    pub overwrite: bool,
    #[serde(default)]
    pub save_copy: bool,
    pub replace_target: Option<PathBuf>,
    #[serde(default)]
    pub replace_version: Option<String>,
}

#[tauri::command]
pub async fn import_to_wallpaper_editor(
    tasks: tauri::State<'_, crate::ActiveTasks>,
    options: ImportToEditorOptions,
) -> Result<String, String> {
    let guard = tasks.start();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = guard;
        let repkg = crate::repkg::get_repkg_path()?;
        import_wallpaper(&options, |pkg, output| {
            let result = crate::repkg::run_repkg_command(
                &repkg,
                &[
                    "extract",
                    "-o",
                    &output.to_string_lossy(),
                    "--overwrite",
                    &pkg.to_string_lossy(),
                ],
            )?;
            if result.lines().next() == Some("Input file not found") {
                return Err("无法读取待提取文件".into());
            }
            Ok(())
        })
    })
    .await
    .map_err(|error| error.to_string())?
}

fn import_wallpaper(
    options: &ImportToEditorOptions,
    extract: impl FnOnce(&Path, &Path) -> Result<(), String>,
) -> Result<String, String> {
    let source = Path::new(&options.scene_pkg_path);
    let original = source.parent().ok_or("无法获取原始文件夹路径")?;
    let mut project = match fs::read_to_string(original.join("project.json")) {
        Ok(contents) => Some(
            serde_json::from_str::<serde_json::Value>(&contents)
                .map_err(|error| format!("project.json格式错误: {error}"))?,
        ),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => None,
        Err(error) => return Err(format!("无法读取project.json: {error}")),
    };
    let title = project
        .as_ref()
        .and_then(|data| data.get("title"))
        .and_then(|title| title.as_str());
    let safe_title = title
        .map(|title| {
            title
                .replace(
                    |c: char| !c.is_alphanumeric() && c != ' ' && c != '-' && c != '_',
                    "_",
                )
                .trim()
                .to_owned()
        })
        .unwrap_or_default();
    let name = if safe_title.is_empty() {
        &options.workshop_id
    } else {
        &safe_title
    };
    let mut components = Path::new(name).components();
    if !matches!(components.next(), Some(Component::Normal(part)) if part == name.as_str())
        || components.next().is_some()
    {
        return Err(format!("无效的项目名称: {name}"));
    }

    let installation = wallpaper_engine_installation(Path::new(&options.steamapps_path))
        .ok_or("目标 Steam 库中未安装 Wallpaper Engine")?;
    let myprojects = installation.join("projects").join("myprojects");
    fs::create_dir_all(&myprojects).map_err(|error| format!("无法创建项目目录: {error}"))?;
    let target = myprojects.join(name);
    if options.overwrite && options.replace_target.as_ref().is_some_and(|confirmed| *confirmed != target) {
        return Err("目标项目路径已更改，请重新导入".into());
    }
    if options.overwrite
        && options.replace_target.is_some()
        && options.replace_version.as_deref().unwrap_or("").is_empty()
    {
        return Err("无法验证原项目版本，无法替换，请改用「另存副本」或解除文件占用后重试".into());
    }
    let (allow_overwrite, expected_version) = if options.overwrite {
        match fs::symlink_metadata(&target) {
            Ok(metadata) if metadata.is_dir() && !metadata.file_type().is_symlink() => {
                if let Some(confirmed) = options.replace_version.as_deref().filter(|v| !v.is_empty()) {
                    let current_metadata = directory_metadata_fingerprint(&target, None)?;
                    if confirmed.split_once(':').map(|(metadata, _)| metadata)
                        != Some(current_metadata.as_str())
                    {
                        return Err(project_exists_error(&target));
                    }
                    (true, Some(confirmed.to_owned()))
                } else {
                    (true, Some(directory_fingerprint(&target)?))
                }
            }
            Ok(_) => return Err("目标项目已存在或不是可替换的目录".into()),
            Err(error) if error.kind() == ErrorKind::NotFound => (false, None),
            Err(error) => return Err(format!("无法检查目标项目: {error}")),
        }
    } else {
        if !options.save_copy && fs::symlink_metadata(&target).is_ok() {
            return Err(project_exists_error(&target));
        }
        (false, None)
    };
    let transaction = tempfile::Builder::new()
        .prefix(".repkg-import-")
        .tempdir_in(&myprojects)
        .map_err(|error| format!("无法创建临时项目: {error}"))?;
    let staged = transaction.path().join("project");
    fs::create_dir(&staged).map_err(|error| format!("无法创建临时项目: {error}"))?;
    let staged_pkg = staged.join("scene.pkg");
    fs::copy(source, &staged_pkg).map_err(|error| format!("无法复制scene.pkg: {error}"))?;
    extract(&staged_pkg, &staged).map_err(|error| format!("无法解压scene.pkg: {error}"))?;

    if let Some(data) = project.as_mut() {
        if let Some(object) = data.as_object_mut() {
            for key in ["version", "workshopid", "workshopurl"] {
                object.remove(key);
            }
        }
        let contents = serde_json::to_vec_pretty(data).map_err(|error| error.to_string())?;
        fs::write(staged.join("project.json"), contents)
            .map_err(|error| format!("无法写入project.json: {error}"))?;
    }
    for name in ["preview", "Preview", "PREVIEW"] {
        for ext in ["jpg", "jpeg", "png", "gif", "webp", "mp4", "webm"] {
            let filename = format!("{name}.{ext}");
            let preview = original.join(&filename);
            if preview.is_file() {
                fs::copy(&preview, staged.join(filename))
                    .map_err(|error| format!("无法复制预览文件: {error}"))?;
                break;
            }
        }
    }

    let published = publish_project(
        transaction,
        &staged,
        &myprojects,
        name,
        allow_overwrite,
        options.save_copy,
        expected_version.as_deref(),
    )?;
    Ok(published.to_string_lossy().into_owned())
}

fn directory_metadata_fingerprint(
    root: &Path,
    contents: Option<&mut Sha256>,
) -> Result<String, String> {
    fn visit(
        dir: &Path,
        rel: &Path,
        hasher: &mut Sha256,
        mut contents: Option<&mut Sha256>,
    ) -> Result<(), String> {
        let mut entries: Vec<_> = fs::read_dir(dir)
            .map_err(|error| format!("无法读取目标项目: {error}"))?
            .collect::<Result<Vec<_>, _>>()
            .map_err(|error| format!("无法读取目标项目: {error}"))?;
        entries.sort_by_key(|entry| entry.file_name());
        for entry in entries {
            let name = entry.file_name();
            let entry_rel = rel.join(&name);
            let path = entry.path();
            let meta = fs::symlink_metadata(&path)
                .map_err(|error| format!("无法检查目标项目: {error}"))?;
            let rel_str = entry_rel.to_string_lossy();
            hasher.update(rel_str.as_bytes());
            hasher.update([0]);
            let ft = meta.file_type();
            if ft.is_symlink() {
                hasher.update(b"L");
                let target = fs::read_link(&path)
                    .map_err(|error| format!("无法读取符号链接: {error}"))?;
                hasher.update(target.to_string_lossy().as_bytes());
                hasher.update([0]);
            } else if ft.is_dir() {
                hasher.update(b"D");
                visit(&path, &entry_rel, hasher, contents.as_deref_mut())?;
            } else if ft.is_file() {
                hasher.update(b"F");
                hasher.update(meta.len().to_le_bytes());
                let modified = meta
                    .modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok());
                let (secs, nanos) = modified
                    .map(|d| (d.as_secs(), d.subsec_nanos()))
                    .unwrap_or((0, 0));
                hasher.update(secs.to_le_bytes());
                hasher.update(nanos.to_le_bytes());
                if let Some(contents) = contents.as_deref_mut() {
                    let mut file = fs::File::open(&path)
                        .map_err(|error| format!("无法读取目标文件: {error}"))?;
                    let read = io::copy(&mut file, contents)
                        .map_err(|error| format!("无法读取目标文件: {error}"))?;
                    if read != meta.len() {
                        return Err(format!("目标文件在读取期间已更改: {}", path.display()));
                    }
                }
            } else {
                hasher.update(b"O");
            }
        }
        Ok(())
    }

    let mut hasher = Sha256::new();
    visit(root, Path::new(""), &mut hasher, contents)?;
    Ok(format!("{:x}", hasher.finalize()))
}

fn directory_fingerprint(root: &Path) -> Result<String, String> {
    let mut contents = Sha256::new();
    let metadata = directory_metadata_fingerprint(root, Some(&mut contents))?;
    Ok(format!("{metadata}:{:x}", contents.finalize()))
}

fn project_exists_error(target: &Path) -> String {
    let version = match fs::symlink_metadata(target) {
        Ok(meta) if meta.is_dir() && !meta.file_type().is_symlink() => {
            directory_fingerprint(target).unwrap_or_default()
        }
        _ => String::new(),
    };
    format!("PROJECT_EXISTS:{}\n{version}", target.display())
}

fn publish_project(
    transaction: tempfile::TempDir,
    staged: &Path,
    myprojects: &Path,
    name: &str,
    overwrite: bool,
    save_copy: bool,
    expected_version: Option<&str>,
) -> Result<PathBuf, String> {
    static PUBLISH: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = PUBLISH.lock().map_err(|error| error.to_string())?;
    if !overwrite && save_copy {
        for suffix in 0u32.. {
            let candidate = if suffix == 0 {
                myprojects.join(name)
            } else {
                myprojects.join(format!("{name}_{suffix}"))
            };
            match fs::symlink_metadata(&candidate) {
                Ok(_) => continue,
                Err(error) if error.kind() == ErrorKind::NotFound => {}
                Err(error) => return Err(format!("无法检查目标项目: {error}")),
            }
            match fs::rename(staged, &candidate) {
                Ok(()) => return Ok(candidate),
                Err(error)
                    if matches!(
                        error.kind(),
                        ErrorKind::AlreadyExists | ErrorKind::PermissionDenied
                    ) && fs::symlink_metadata(&candidate).is_ok() =>
                {
                    continue;
                }
                Err(error) => return Err(format!("无法发布项目: {error}")),
            }
        }
        return Err("无法发布项目: 未找到可用的副本名称".into());
    }

    let target = myprojects.join(name);
    let backup = transaction.path().join("previous");
    let replaced = match fs::symlink_metadata(&target) {
        Ok(metadata) if overwrite && metadata.is_dir() && !metadata.file_type().is_symlink() => {
            if let Some(expected) = expected_version {
                let current = directory_fingerprint(&target)?;
                if current != expected {
                    return Err(format!("PROJECT_EXISTS:{}\n{current}", target.display()));
                }
            }
            fs::rename(&target, &backup).map_err(|error| format!("无法暂存旧项目: {error}"))?;
            true
        }
        Ok(_) if !overwrite => return Err(project_exists_error(&target)),
        Ok(_) => return Err("目标项目已存在或不是可替换的目录".into()),
        Err(error) if error.kind() == ErrorKind::NotFound => false,
        Err(error) => return Err(format!("无法检查目标项目: {error}")),
    };
    if let Err(error) = fs::rename(staged, &target) {
        if replaced {
            if let Err(rollback) = fs::rename(&backup, &target) {
                let retained = transaction.keep().join("previous");
                return Err(format!(
                    "无法发布项目: {error}。无法恢复旧项目: {rollback}。旧项目保存在 {}",
                    retained.display()
                ));
            }
        }
        return Err(format!("无法发布项目: {error}"));
    }
    Ok(target)
}

fn wallpaper_engine_installation(steamapps: &Path) -> Option<PathBuf> {
    let installation = steamapps.join("common").join("wallpaper_engine");
    ["wallpaper64.exe", "wallpaper32.exe"]
        .iter()
        .any(|name| installation.join(name).is_file())
        .then_some(installation)
}

fn find_installation(candidates: impl IntoIterator<Item = PathBuf>) -> Option<String> {
    candidates
        .into_iter()
        .find(|path| wallpaper_engine_installation(path).is_some())
        .map(|path| path.to_string_lossy().into_owned())
}

#[tauri::command]
pub async fn find_wallpaper_engine_steamapps(
    candidates: Vec<String>,
) -> Result<Option<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        if let Some(installation) = find_installation(candidates.iter().map(PathBuf::from)) {
            return Some(installation);
        }
        let discovered = crate::workshop_preview::discover_steam_libraries(&candidates);
        find_installation(discovered.into_iter().map(|root| root.join("steamapps")))
    })
    .await
    .map_err(|error| error.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn namesake_import_requires_a_choice_and_can_publish_a_separate_copy() {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let mut options = ImportToEditorOptions {
            workshop_id: "scene".into(), steamapps_path: root.path().to_string_lossy().into_owned(),
            scene_pkg_path: String::new(), overwrite: false, save_copy: false, replace_target: None,
            replace_version: None,
        };
        for library in ["a", "b"] {
            let source = root.path().join(library).join("scene");
            fs::create_dir_all(&source).unwrap();
            let pkg = source.join("scene.pkg");
            fs::write(&pkg, library.as_bytes()).unwrap();
            options.scene_pkg_path = pkg.to_string_lossy().into_owned();
            if library == "b" {
                assert!(import_wallpaper(&options, |_, _| panic!("extracted before confirmation"))
                    .unwrap_err().starts_with("PROJECT_EXISTS:"));
                options.save_copy = true;
            }
            let published = import_wallpaper(&options, |_, _| Ok(())).unwrap();
            if library == "a" {
                fs::write(Path::new(&published).join("edits.txt"), b"user edits").unwrap();
            }
        }
        let projects = installation.join("projects/myprojects");
        assert_eq!(fs::read(projects.join("scene/edits.txt")).unwrap(), b"user edits");
        assert_eq!(fs::read(projects.join("scene_1/scene.pkg")).unwrap(), b"b");
    }

    #[test]
    fn unsuccessful_import_preserves_the_previous_project() {
        let root = tempfile::tempdir().unwrap();
        let source = root.path().join("scene.pkg");
        fs::write(&source, b"package").unwrap();
        fs::write(
            root.path().join("project.json"),
            br#"{"title":"Same scene","workshopid":"123"}"#,
        )
        .unwrap();
        let target = root
            .path()
            .join("common/wallpaper_engine/projects/myprojects/Same scene");
        fs::create_dir_all(&target).unwrap();
        fs::write(
            root.path().join("common/wallpaper_engine/wallpaper64.exe"),
            b"fixture",
        )
        .unwrap();
        fs::write(target.join("old.txt"), b"old project").unwrap();
        let options = ImportToEditorOptions {
            workshop_id: "123".into(),
            steamapps_path: root.path().to_string_lossy().into_owned(),
            scene_pkg_path: source.to_string_lossy().into_owned(),
            overwrite: true,
            save_copy: false,
            replace_target: None,
            replace_version: None,
        };
        let failed = import_wallpaper(&options, |_, staged| {
            fs::write(staged.join("partial.txt"), b"partial").unwrap();
            Err("corrupt package".into())
        });
        assert!(failed.is_err());
        assert_eq!(fs::read(target.join("old.txt")).unwrap(), b"old project");
        assert!(!target.join("partial.txt").exists());

        let imported = import_wallpaper(&options, |_, staged| {
            fs::write(staged.join("scene.json"), b"{}").unwrap();
            Ok(())
        });
        assert!(imported.is_ok());
        assert!(target.join("scene.json").is_file());
        assert!(!target.join("old.txt").exists());
        let project = fs::read(target.join("project.json")).unwrap();
        let project: serde_json::Value = serde_json::from_slice(&project).unwrap();
        assert_eq!(project["title"], "Same scene");
        assert!(project.get("workshopid").is_none());
    }

    #[test]
    fn failed_publish_rolls_back_the_previous_project() {
        let root = tempfile::tempdir().unwrap();
        let target = root.path().join("existing");
        fs::create_dir(&target).unwrap();
        fs::write(target.join("project.json"), b"old project").unwrap();
        let transaction = tempfile::tempdir_in(root.path()).unwrap();
        let missing = transaction.path().join("missing");
        assert!(publish_project(transaction, &missing, root.path(), "existing", true, false, None).is_err());
        assert_eq!(
            fs::read(target.join("project.json")).unwrap(),
            b"old project"
        );
    }

    #[test]
    fn workshop_only_library_is_skipped_and_never_created_as_an_installation() {
        let root = tempfile::tempdir().unwrap();
        let workshop = root.path().join("workshop-library").join("steamapps");
        let real = root.path().join("program-library").join("steamapps");
        let install = real.join("common/wallpaper_engine");
        fs::create_dir_all(&install).unwrap();
        fs::write(install.join("wallpaper32.exe"), b"fixture").unwrap();
        fs::create_dir_all(&workshop).unwrap();
        let package = workshop.join("scene.pkg");
        fs::write(&package, b"fixture").unwrap();
        assert_eq!(
            find_installation([workshop.clone(), real.clone()]),
            Some(real.to_string_lossy().into_owned())
        );
        let options = ImportToEditorOptions {
            workshop_id: "123".into(),
            steamapps_path: workshop.to_string_lossy().into_owned(),
            scene_pkg_path: package.to_string_lossy().into_owned(),
            overwrite: true,
            save_copy: false,
            replace_target: None,
            replace_version: None,
        };
        assert!(import_wallpaper(&options, |_, _| panic!("unexpected extraction")).is_err());
        assert!(!workshop.join("common").exists());
    }

    #[test]
    fn confirmed_replace_detects_edits_during_extraction_and_preserves_target() {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let source = root.path().join("source");
        fs::create_dir_all(&source).unwrap();
        let pkg = source.join("scene.pkg");
        fs::write(&pkg, b"new-pkg").unwrap();

        let target = installation.join("projects/myprojects/scene");
        fs::create_dir_all(&target).unwrap();
        fs::write(target.join("original.txt"), b"initial").unwrap();

        let initial_err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: false,
                replace_target: None,
                replace_version: None,
            },
            |_, _| panic!("extracted before confirmation"),
        )
        .unwrap_err();
        let (conflict_path, initial_version) = initial_err
            .strip_prefix("PROJECT_EXISTS:")
            .unwrap()
            .split_once('\n')
            .unwrap();
        assert_eq!(Path::new(conflict_path), target);
        assert!(!initial_version.is_empty());

        let second_err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: true,
                save_copy: false,
                replace_target: Some(target.clone()),
                replace_version: Some(initial_version.to_owned()),
            },
            |_, staged| {
                fs::write(staged.join("extracted.txt"), b"from-pkg").unwrap();
                fs::write(target.join("concurrent.txt"), b"edited-while-extracting").unwrap();
                Ok(())
            },
        )
        .unwrap_err();
        let (_, updated_version) = second_err
            .strip_prefix("PROJECT_EXISTS:")
            .unwrap()
            .split_once('\n')
            .unwrap();
        assert_ne!(updated_version, initial_version);
        assert_eq!(
            fs::read(target.join("concurrent.txt")).unwrap(),
            b"edited-while-extracting"
        );
        assert!(!target.join("extracted.txt").exists());

        let published = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: true,
                save_copy: false,
                replace_target: Some(target.clone()),
                replace_version: Some(updated_version.to_owned()),
            },
            |_, staged| {
                fs::write(staged.join("extracted.txt"), b"from-pkg").unwrap();
                Ok(())
            },
        )
        .unwrap();
        assert_eq!(Path::new(&published), target);
        assert!(target.join("extracted.txt").is_file());
    }

    #[test]
    fn concurrent_save_copy_falls_back_to_next_available_suffix() {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let myprojects = installation.join("projects/myprojects");
        fs::create_dir_all(myprojects.join("scene")).unwrap();

        let source = root.path().join("source");
        fs::create_dir_all(&source).unwrap();
        let pkg = source.join("scene.pkg");
        fs::write(&pkg, b"copy-pkg").unwrap();

        let published = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: true,
                replace_target: None,
                replace_version: None,
            },
            |_, staged| {
                fs::create_dir_all(myprojects.join("scene_1")).unwrap();
                fs::write(myprojects.join("scene_1/winner.txt"), b"first").unwrap();
                fs::write(staged.join("reused.txt"), b"second").unwrap();
                Ok(())
            },
        )
        .unwrap();

        assert_eq!(Path::new(&published), myprojects.join("scene_2"));
        assert_eq!(fs::read(myprojects.join("scene_1/winner.txt")).unwrap(), b"first");
        assert_eq!(fs::read(myprojects.join("scene_2/reused.txt")).unwrap(), b"second");
    }

    #[test]
    fn confirmed_replace_does_not_overwrite_a_new_project_created_after_target_disappears() {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let source = root.path().join("source");
        fs::create_dir_all(&source).unwrap();
        let pkg = source.join("scene.pkg");
        fs::write(&pkg, b"new-pkg").unwrap();

        let target = installation.join("projects/myprojects/scene");
        fs::create_dir_all(&target).unwrap();
        fs::write(target.join("original.txt"), b"initial").unwrap();

        let initial_err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: false,
                replace_target: None,
                replace_version: None,
            },
            |_, _| panic!("extracted before confirmation"),
        )
        .unwrap_err();
        let (_, confirmed_version) = initial_err
            .strip_prefix("PROJECT_EXISTS:")
            .unwrap()
            .split_once('\n')
            .unwrap();

        fs::remove_dir_all(&target).unwrap();

        let err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: true,
                save_copy: false,
                replace_target: Some(target.clone()),
                replace_version: Some(confirmed_version.to_owned()),
            },
            |_, staged| {
                fs::write(staged.join("extracted.txt"), b"from-pkg").unwrap();
                fs::create_dir_all(&target).unwrap();
                fs::write(target.join("later.txt"), b"created-later").unwrap();
                Ok(())
            },
        )
        .unwrap_err();

        assert!(err.starts_with("PROJECT_EXISTS:"));
        assert_eq!(fs::read(target.join("later.txt")).unwrap(), b"created-later");
        assert!(!target.join("extracted.txt").exists());
    }

    #[test]
    fn confirmed_replace_detects_in_place_large_file_edit_with_same_size_and_mtime() {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let source = root.path().join("source");
        fs::create_dir_all(&source).unwrap();
        let pkg = source.join("scene.pkg");
        fs::write(&pkg, b"new-pkg").unwrap();

        let target = installation.join("projects/myprojects/scene");
        fs::create_dir_all(&target).unwrap();
        let large_asset = target.join("asset.bin");
        fs::write(&large_asset, vec![b'A'; 80 * 1024]).unwrap();
        let orig_mtime = fs::metadata(&large_asset).unwrap().modified().unwrap();

        let initial_err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: false,
                replace_target: None,
                replace_version: None,
            },
            |_, _| panic!("extracted before confirmation"),
        )
        .unwrap_err();
        let (_, confirmed_version) = initial_err
            .strip_prefix("PROJECT_EXISTS:")
            .unwrap()
            .split_once('\n')
            .unwrap();

        {
            let mut file = fs::OpenOptions::new().write(true).open(&large_asset).unwrap();
            std::io::Write::write_all(&mut file, &[b'B'; 64]).unwrap();
            file.set_modified(orig_mtime).unwrap();
        }
        let mut extracted = false;
        let err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: true,
                save_copy: false,
                replace_target: Some(target.clone()),
                replace_version: Some(confirmed_version.to_owned()),
            },
            |_, staged| {
                extracted = true;
                fs::write(staged.join("extracted.txt"), b"from-pkg").unwrap();
                Ok(())
            },
        )
        .unwrap_err();

        assert!(extracted, "the early check should read metadata only");
        assert!(err.starts_with("PROJECT_EXISTS:"));
        assert_eq!(&fs::read(&large_asset).unwrap()[..64], &[b'B'; 64]);
        assert!(!target.join("extracted.txt").exists());
    }

    #[cfg(windows)]
    #[test]
    fn locked_existing_project_still_allows_save_copy_and_blocks_unverified_replace() {
        use std::os::windows::fs::OpenOptionsExt;

        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("common/wallpaper_engine");
        fs::create_dir_all(&installation).unwrap();
        fs::write(installation.join("wallpaper64.exe"), b"fixture").unwrap();
        let source = root.path().join("source");
        fs::create_dir_all(&source).unwrap();
        let pkg = source.join("scene.pkg");
        fs::write(&pkg, b"new-pkg").unwrap();

        let target = installation.join("projects/myprojects/scene");
        fs::create_dir_all(&target).unwrap();
        let locked = target.join("locked.bin");
        fs::write(&locked, b"locked-content").unwrap();
        let _guard = fs::OpenOptions::new()
            .read(true)
            .share_mode(0)
            .open(&locked)
            .unwrap();

        let err = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: false,
                replace_target: None,
                replace_version: None,
            },
            |_, _| panic!("extracted before confirmation"),
        )
        .unwrap_err();
        let (path, version) = err
            .strip_prefix("PROJECT_EXISTS:")
            .unwrap()
            .split_once('\n')
            .unwrap();
        assert_eq!(Path::new(path), target);
        assert_eq!(version, "");

        let unverified = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: true,
                save_copy: false,
                replace_target: Some(target.clone()),
                replace_version: None,
            },
            |_, _| panic!("should not extract without valid version"),
        );
        assert!(unverified.is_err());

        let copied = import_wallpaper(
            &ImportToEditorOptions {
                workshop_id: "scene".into(),
                steamapps_path: root.path().to_string_lossy().into_owned(),
                scene_pkg_path: pkg.to_string_lossy().into_owned(),
                overwrite: false,
                save_copy: true,
                replace_target: None,
                replace_version: None,
            },
            |_, staged| {
                fs::write(staged.join("copied.txt"), b"ok").unwrap();
                Ok(())
            },
        )
        .unwrap();
        assert_eq!(
            Path::new(&copied),
            installation.join("projects/myprojects/scene_1")
        );
        assert_eq!(fs::read(Path::new(&copied).join("copied.txt")).unwrap(), b"ok");
    }
}
