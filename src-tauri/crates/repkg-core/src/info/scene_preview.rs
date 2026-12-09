use crate::binary::{read_bytes, SectionReader};
use crate::package::{EntryType, Package, PackageEntry};
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::io::{Read, Seek};
use std::rc::Rc;

const MAX_DOCUMENT_BYTES: usize = 1024 * 1024;
const MAX_TOTAL_BYTES: usize = 4 * 1024 * 1024;
const MAX_DOCUMENTS: usize = 128;

#[derive(Clone, Copy, Eq, Ord, PartialEq, PartialOrd)]
pub(super) enum TextureUsage {
    Auxiliary,
    LayerInput,
    Primary,
}

#[derive(Default)]
pub(super) struct SceneTextureUsage(HashMap<String, TextureUsage>);

impl SceneTextureUsage {
    pub(super) fn read<R: Read + Seek>(reader: &mut R, package: &Package) -> Self {
        if !package.entries.iter().any(|entry| {
            entry.path.eq_ignore_ascii_case("scene.json")
                && (entry.length as usize) <= MAX_DOCUMENT_BYTES
        }) {
            return Self::default();
        }

        let mut documents = SceneDocuments::new(reader, package);
        let Some(scene) = documents.json("scene.json", "") else {
            return Self::default();
        };
        let layers = array(&scene["objects"])
            .iter()
            .filter(|layer| visible(layer));
        let mut usage = Self::default();
        for layer in layers.clone() {
            let model = layer["image"]
                .as_str()
                .or_else(|| layer["model"].as_str())
                .and_then(|name| documents.json(name, "models/"));
            let material = layer["material"]
                .as_str()
                .or_else(|| model.as_ref()?.get("material")?.as_str())
                .and_then(|name| {
                    documents.json_once(name, "materials/", DocumentUsage::BaseMaterial)
                });
            if let Some(material) = material {
                usage.record_passes(&documents, &material, false);
            }
        }
        for effect in layers
            .flat_map(|layer| array(&layer["effects"]))
            .chain(array(&scene["effects"]))
            .filter(|effect| visible(effect))
        {
            usage.record_effect(&mut documents, effect);
            if let Some(effect_file) = effect["file"]
                .as_str()
                .and_then(|name| documents.json_once(name, "effects/", DocumentUsage::Effect))
            {
                usage.record_effect(&mut documents, &effect_file);
            }
        }
        usage
    }

    pub(super) fn get(&self, path: &str) -> Option<TextureUsage> {
        self.0.get(path).copied()
    }

    fn record_passes<R: Read + Seek>(
        &mut self,
        documents: &SceneDocuments<'_, R>,
        material: &Value,
        effect: bool,
    ) {
        for (pass_index, pass) in array(&material["passes"]).iter().enumerate() {
            for (slot, texture) in array(&pass["textures"]).iter().enumerate() {
                let usage = if effect || slot > 0 {
                    TextureUsage::Auxiliary
                } else if pass_index == 0 {
                    TextureUsage::Primary
                } else {
                    TextureUsage::LayerInput
                };
                if let Some(path) = texture.as_str().and_then(|name| documents.texture(name)) {
                    self.0
                        .entry(path.to_owned())
                        .and_modify(|old| *old = (*old).max(usage))
                        .or_insert(usage);
                }
            }
        }
    }

    fn record_effect<R: Read + Seek>(
        &mut self,
        documents: &mut SceneDocuments<'_, R>,
        effect: &Value,
    ) {
        self.record_passes(documents, effect, true);
        for pass in array(&effect["passes"]) {
            if let Some(material) = pass["material"].as_str().and_then(|name| {
                documents.json_once(name, "materials/", DocumentUsage::EffectMaterial)
            }) {
                self.record_passes(documents, &material, true);
            }
        }
    }
}

#[derive(Eq, Hash, PartialEq)]
enum DocumentUsage {
    BaseMaterial,
    Effect,
    EffectMaterial,
}

struct SceneDocuments<'a, R> {
    reader: &'a mut R,
    package_start: u64,
    entries: HashMap<String, &'a PackageEntry>,
    parsed: HashMap<String, Option<Rc<Value>>>,
    bytes_left: usize,
    processed: HashSet<(DocumentUsage, String)>,
}

impl<'a, R: Read + Seek> SceneDocuments<'a, R> {
    fn new(reader: &'a mut R, package: &'a Package) -> Self {
        let mut entries = HashMap::new();
        for entry in &package.entries {
            entries
                .entry(normalize_asset_path(&entry.path))
                .or_insert(entry);
        }
        Self {
            reader,
            package_start: package.data_start,
            entries,
            parsed: HashMap::new(),
            bytes_left: MAX_TOTAL_BYTES,
            processed: HashSet::new(),
        }
    }

    fn resolve(
        &self,
        name: &str,
        prefix: &str,
        extension: &str,
    ) -> Option<(&str, &'a PackageEntry)> {
        let mut name = normalize_asset_path(name);
        if name.is_empty() {
            return None;
        }
        if !name.ends_with(extension) {
            name.push_str(extension);
        }
        let entry = if !prefix.is_empty() && !name.starts_with(prefix) {
            self.entries.get_key_value(&format!("{prefix}{name}"))
        } else {
            None
        }
        .or_else(|| self.entries.get_key_value(&name))?;
        Some((entry.0, *entry.1))
    }

    fn texture(&self, name: &str) -> Option<&str> {
        let (path, entry) = self.resolve(name, "materials/", ".tex")?;
        (entry.kind == EntryType::Tex).then_some(path)
    }

    fn json_once(&mut self, name: &str, prefix: &str, usage: DocumentUsage) -> Option<Rc<Value>> {
        let (path, _) = self.resolve(name, prefix, ".json")?;
        if self.processed.insert((usage, path.to_owned())) {
            self.json(name, prefix)
        } else {
            None
        }
    }

    fn json(&mut self, name: &str, prefix: &str) -> Option<Rc<Value>> {
        let (path, entry) = self.resolve(name, prefix, ".json")?;
        if let Some(value) = self.parsed.get(path) {
            return value.clone();
        }
        let length = entry.length as usize;
        if length == 0
            || length > MAX_DOCUMENT_BYTES
            || length > self.bytes_left
            || self.parsed.len() == MAX_DOCUMENTS
        {
            return None;
        }
        let path = path.to_owned();
        self.bytes_left -= length;
        let parsed = SectionReader::new(
            self.reader,
            self.package_start + u64::from(entry.offset),
            u64::from(entry.length),
        )
        .and_then(|mut section| read_bytes(&mut section, length))
        .ok()
        .and_then(|bytes| {
            let bytes = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes);
            serde_json::from_slice(bytes).ok().map(Rc::new)
        });
        self.parsed.insert(path, parsed.clone());
        parsed
    }
}

pub(super) fn normalize_asset_path(path: &str) -> String {
    path.replace('\\', "/")
        .trim_start_matches("./")
        .to_ascii_lowercase()
}

fn array(value: &Value) -> &[Value] {
    value.as_array().map_or(&[], Vec::as_slice)
}

fn visible(object: &Value) -> bool {
    let visibility = &object["visible"];
    visibility
        .as_bool()
        .or_else(|| visibility["value"].as_bool())
        != Some(false)
}
