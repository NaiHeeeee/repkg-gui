use serde::{Deserialize, Serialize};
use std::{collections::BTreeMap, fs, io, path::Path, sync::Mutex};

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ExtractedWallpaper {
    name: String,
    source_path: String,
    output_path: String,
    extracted_at: chrono::DateTime<chrono::Utc>,
    pkg_size: Option<u64>,
}

type Index = BTreeMap<String, ExtractedWallpaper>;
static INDEX_LOCK: Mutex<()> = Mutex::new(());

fn save(path: &Path, index: &Index) -> Result<(), String> {
    fs::create_dir_all(path.parent().ok_or("Missing index directory")?)
        .map_err(|error| error.to_string())?;
    crate::replace_text_file(
        path,
        &serde_json::to_string_pretty(index).map_err(|error| error.to_string())?,
    )
}

fn load(path: &Path) -> Result<Index, String> {
    let bytes = match fs::read(path) {
        Ok(bytes) => bytes,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(Index::new()),
        Err(error) => return Err(error.to_string()),
    };
    let mut index: Index = match serde_json::from_slice(&bytes) {
        Ok(index) => index,
        Err(_) => {
            let empty = Index::new();
            save(path, &empty)?;
            return Ok(empty);
        }
    };
    let count = index.len();
    index.retain(|_, entry| Path::new(&entry.output_path).is_dir());
    if index.len() != count {
        save(path, &index)?;
    }
    Ok(index)
}

fn record(path: &Path, key: String, entry: ExtractedWallpaper) -> Result<Index, String> {
    let mut index = load(path)?;
    if Path::new(&entry.output_path).is_dir() {
        index.insert(key, entry);
        save(path, &index)?;
    }
    Ok(index)
}

fn with_index_lock<T>(operation: impl FnOnce(&Path) -> Result<T, String>) -> Result<T, String> {
    let _guard = INDEX_LOCK.lock().map_err(|error| error.to_string())?;
    let directory = crate::application_data_dir()?;
    fs::create_dir_all(&directory).map_err(|error| error.to_string())?;
    let path = directory.join("extracted-index.json");
    let _file_lock = crate::ExclusiveFileLock::acquire(&path.with_extension("json.lock"))?;
    operation(&path)
}

#[tauri::command]
pub(crate) async fn read_extracted_index() -> Result<Index, String> {
    tauri::async_runtime::spawn_blocking(|| with_index_lock(load))
        .await
        .map_err(|error| error.to_string())?
}

#[tauri::command]
pub(crate) async fn record_extracted_wallpaper(
    key: String,
    name: String,
    source_path: String,
    output_path: String,
    pkg_size: Option<u64>,
) -> Result<Index, String> {
    tauri::async_runtime::spawn_blocking(move || {
        with_index_lock(|path| {
            record(
                path,
                key,
                ExtractedWallpaper {
                    name,
                    source_path,
                    output_path,
                    pkg_size,
                    extracted_at: chrono::Utc::now(),
                },
            )
        })
    })
    .await
    .map_err(|error| error.to_string())?
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn index_round_trip_heals_corruption_and_prunes_missing_directories() {
        let root = tempfile::tempdir().unwrap();
        let path = root.path().join("extracted-index.json");
        let output = root.path().join("out");
        fs::create_dir(&output).unwrap();
        assert!(load(&path).unwrap().is_empty());
        fs::write(&path, b"broken").unwrap();
        assert!(load(&path).unwrap().is_empty());
        assert_eq!(fs::read_to_string(&path).unwrap(), "{}");
        let entry = ExtractedWallpaper {
            name: "Scene".into(),
            source_path: "source".into(),
            output_path: output.to_string_lossy().into_owned(),
            extracted_at: chrono::Utc::now(),
            pkg_size: Some(42),
        };
        record(&path, "wallpaper".into(), entry.clone()).unwrap();
        assert_eq!(load(&path).unwrap()["wallpaper"].pkg_size, Some(42));
        let second = root.path().join("second");
        fs::create_dir(&second).unwrap();
        let updated = ExtractedWallpaper {
            output_path: second.to_string_lossy().into_owned(),
            pkg_size: Some(100),
            ..entry
        };
        record(&path, "wallpaper".into(), updated.clone()).unwrap();
        record(&path, "another".into(), updated).unwrap();
        let index = load(&path).unwrap();
        assert_eq!(index.len(), 2);
        assert_eq!(index["wallpaper"].pkg_size, Some(100));
        assert_eq!(Path::new(&index["wallpaper"].output_path), second);
        fs::remove_dir(&second).unwrap();
        fs::remove_dir(&output).unwrap();
        assert!(load(&path).unwrap().is_empty());
        assert_eq!(fs::read_to_string(&path).unwrap(), "{}");
    }
}
