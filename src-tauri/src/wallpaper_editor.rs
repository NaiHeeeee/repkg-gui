use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Component, Path, PathBuf};

#[derive(Serialize, Deserialize)]
pub struct ImportToEditorOptions {
    pub workshop_id: String,
    pub steamapps_path: String,
    pub scene_pkg_path: String,
    pub overwrite: bool,
}

#[tauri::command]
pub async fn import_to_wallpaper_editor(options: ImportToEditorOptions) -> Result<String, String> {
    let repkg = crate::repkg::get_repkg_path();
    tauri::async_runtime::spawn_blocking(move || {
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

    publish_project(transaction, &staged, &target, options.overwrite)?;
    Ok(target.to_string_lossy().into_owned())
}

fn publish_project(
    transaction: tempfile::TempDir,
    staged: &Path,
    target: &Path,
    overwrite: bool,
) -> Result<(), String> {
    static PUBLISH: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _guard = PUBLISH.lock().map_err(|error| error.to_string())?;
    let backup = transaction.path().join("previous");
    let replaced = match fs::symlink_metadata(target) {
        Ok(metadata) if overwrite && metadata.is_dir() && !metadata.file_type().is_symlink() => {
            fs::rename(target, &backup).map_err(|error| format!("无法暂存旧项目: {error}"))?;
            true
        }
        Ok(_) => return Err("目标项目已存在或不是可替换的目录".into()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => false,
        Err(error) => return Err(format!("无法检查目标项目: {error}")),
    };
    if let Err(error) = fs::rename(staged, target) {
        if replaced {
            if let Err(rollback) = fs::rename(&backup, target) {
                let retained = transaction.keep().join("previous");
                return Err(format!(
                    "无法发布项目: {error}。无法恢复旧项目: {rollback}。旧项目保存在 {}",
                    retained.display()
                ));
            }
        }
        return Err(format!("无法发布项目: {error}"));
    }
    Ok(())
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
        let discovered = crate::workshop_preview::discover_steam_libraries(&candidates);
        let defaults = [
            r"C:\Program Files (x86)\Steam",
            r"C:\Program Files\Steam",
            r"D:\Steam",
            r"D:\SteamLibrary",
            r"E:\Steam",
            r"E:\SteamLibrary",
            r"F:\Steam",
            r"F:\SteamLibrary",
        ];
        find_installation(
            candidates
                .into_iter()
                .map(PathBuf::from)
                .chain(discovered.into_iter().map(|root| root.join("steamapps")))
                .chain(
                    defaults
                        .into_iter()
                        .map(|root| Path::new(root).join("steamapps")),
                ),
        )
    })
    .await
    .map_err(|error| error.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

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
        assert!(publish_project(transaction, &missing, &target, true).is_err());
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
        };
        assert!(import_wallpaper(&options, |_, _| panic!("unexpected extraction")).is_err());
        assert!(!workshop.join("common").exists());
    }
}
