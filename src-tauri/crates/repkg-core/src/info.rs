use super::package::{read_package, Package};
use super::tex_reader::{read_tex, DecompressMode};
use super::tex_types::Tex;
use std::fs::File;
use std::io::{self, BufReader};
use std::path::Path;

pub fn inspect_package(path: &Path) -> io::Result<Package> {
    read_package(&mut BufReader::new(File::open(path)?), false)
}

pub fn inspect_tex(path: &Path) -> io::Result<Tex> {
    read_tex(
        &mut BufReader::new(File::open(path)?),
        false,
        DecompressMode::None,
    )
}
