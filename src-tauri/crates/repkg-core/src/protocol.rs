use serde::{Deserialize, Serialize};
use std::path::PathBuf;

#[derive(Debug, Deserialize, Serialize)]
pub enum FilterMode {
    All,
    Selected { version: String, indices: Vec<usize> },
    Media,
    OnlyExts(Vec<String>),
    IgnoreExts(Vec<String>),
}

#[derive(Debug, Deserialize, Serialize)]
pub struct ExtractRequest {
    pub input: PathBuf,
    pub output: PathBuf,
    pub filter: FilterMode,
    pub no_tex_convert: bool,
    pub keep_raw_tex: bool,
    pub write_tex_json: bool,
    pub overwrite: bool,
}
