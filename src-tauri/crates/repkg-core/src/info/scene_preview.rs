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
pub(crate) enum TextureUsage {
    Auxiliary,
    LayerInput,
    Primary,
}

#[derive(Default)]
pub(crate) struct SceneTextureUsage(HashMap<String, TextureUsage>, HashSet<String>);

pub(crate) struct BackgroundLayer {
    pub order: usize,
    pub viewport: Option<(f64, f64)>,
    pub center: (f64, f64),
    pub size: (f64, f64),
}

impl SceneTextureUsage {
    pub(super) fn read_with_composite<R: Read + Seek>(
        reader: &mut R,
        package: &Package,
    ) -> (Self, bool) {
        if !package.entries.iter().any(|entry| {
            entry.path.eq_ignore_ascii_case("scene.json")
                && (entry.length as usize) <= MAX_DOCUMENT_BYTES
        }) {
            return (Self::default(), false);
        }

        let mut documents = SceneDocuments::new(reader, package);
        let Some(scene) = documents.json("scene.json", "") else {
            return (Self::default(), false);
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
        let canvas = &scene["general"]["orthogonalprojection"];
        let objects = array(&scene["objects"]);
        let parents: HashMap<_, _> = objects
            .iter()
            .filter_map(|o| Some((o["id"].as_u64()?, o)))
            .collect();
        let mut composite_paths = HashSet::new();
        for (order, layer) in objects.iter().enumerate() {
            if !visible(layer)
                || property(&layer["alpha"]).as_f64().is_some_and(|a| a <= 0.)
                || !layer["particle"].is_null()
                || !layer["sound"].is_null()
                || !layer["effect"].is_null()
            {
                continue;
            }
            let name = layer["image"]
                .as_str()
                .or_else(|| layer["model"].as_str())
                .unwrap_or_default();
            if ["models/util/", "effects/", "particles/"]
                .iter()
                .any(|prefix| normalize_asset_path(name).starts_with(prefix))
                || overlay(layer)
            {
                continue;
            }
            let model = documents.json(name, "models/").unwrap_or_default();
            if !visible(&model) || overlay(&model) || !covers(layer, &model, canvas) {
                continue;
            }
            let Some(material) = layer["material"]
                .as_str()
                .or_else(|| model["material"].as_str())
                .and_then(|name| documents.json(name, "materials/"))
            else {
                continue;
            };
            let passes = array(&material["passes"]);
            if overlay(&material)
                || passes.iter().any(overlay)
                || [layer, &model, &material]
                    .into_iter()
                    .chain(passes)
                    .any(spritesheet)
            {
                continue;
            }
            if background_layer(order, layer, &parents, canvas).is_none() {
                continue;
            }
            if let Some(tex_name) = passes
                .first()
                .and_then(|pass| array(&pass["textures"]).first())
                .and_then(Value::as_str)
            {
                let path = documents
                    .texture(tex_name)
                    .map(str::to_owned)
                    .unwrap_or_else(|| normalize_asset_path(tex_name));
                composite_paths.insert(path);
            }
        }
        (usage, composite_paths.len() >= 3)
    }

    pub(crate) fn get(&self, path: &str) -> Option<TextureUsage> {
        self.0.get(path).copied()
    }

    pub(crate) fn sheet(&self, path: &str) -> bool {
        self.1.contains(path)
    }

    pub(crate) fn backgrounds<R: Read + Seek>(
        reader: &mut R,
        package: &Package,
    ) -> (Self, Option<String>, HashMap<String, BackgroundLayer>) {
        let mut layers = HashMap::new();
        let mut docs = SceneDocuments::new(reader, package);
        let preview = docs
            .json("project.json", "")
            .and_then(|p| p["preview"].as_str().map(normalize_asset_path));
        let mut usage = Self::default();
        let Some(scene) = docs.json("scene.json", "") else {
            return (usage, preview, layers);
        };
        let canvas = &scene["general"]["orthogonalprojection"];
        let objects = array(&scene["objects"]);
        let parents: HashMap<_, _> = objects
            .iter()
            .filter_map(|o| Some((o["id"].as_u64()?, o)))
            .collect();
        for (order, layer) in objects.iter().enumerate() {
            let name = layer["image"]
                .as_str()
                .or_else(|| layer["model"].as_str())
                .unwrap_or_default();
            let model = docs.json(name, "models/").unwrap_or_default();
            if let Some(particle) = layer["particle"]
                .as_str()
                .and_then(|name| docs.json(name, "particles/"))
            {
                if let Some(material) = particle["material"]
                    .as_str()
                    .and_then(|name| docs.json(name, "materials/"))
                {
                    usage.record_passes(&docs, &material, true);
                }
            }
            // A selector can hide all but one of several complete wallpapers.
            let selectable = layer["visible"]["user"]["condition"].is_string()
                && layer["visible"]["user"]["name"].is_string();
            let excluded = (!visible(layer) && !selectable)
                || property(&layer["alpha"]).as_f64().is_some_and(|a| a <= 0.)
                || !visible(&model)
                || !layer["particle"].is_null()
                || !layer["sound"].is_null()
                || !layer["effect"].is_null()
                || ["models/util/", "effects/", "particles/"]
                    .iter()
                    .any(|prefix| normalize_asset_path(name).starts_with(prefix))
                || overlay(layer)
                || overlay(&model)
                || !covers(layer, &model, canvas);
            if let Some(material) = layer["material"]
                .as_str()
                .or_else(|| model["material"].as_str())
                .and_then(|name| docs.json(name, "materials/"))
            {
                let passes = array(&material["passes"]);
                let sheet = [layer, &model, &material]
                    .into_iter()
                    .chain(passes)
                    .any(spritesheet);
                let blocked = excluded || overlay(&material) || passes.iter().any(overlay);
                for (i, pass) in passes.iter().enumerate() {
                    for (slot, texture) in array(&pass["textures"]).iter().enumerate() {
                        let Some(name) = texture.as_str() else {
                            continue;
                        };
                        let path = docs
                            .texture(name)
                            .map(str::to_owned)
                            .unwrap_or_else(|| normalize_asset_path(name));
                        if sheet {
                            usage.1.insert(path.clone());
                        }
                        let role = if blocked || slot > 0 || i > 0 {
                            TextureUsage::Auxiliary
                        } else {
                            TextureUsage::Primary
                        };
                        if role == TextureUsage::Primary && !sheet && visible(layer) {
                            if let Some(layout) = background_layer(order, layer, &parents, canvas) {
                                layers.insert(path.clone(), layout);
                            }
                        }
                        usage
                            .0
                            .entry(path)
                            .and_modify(|old| *old = (*old).max(role))
                            .or_insert(role);
                    }
                }
            }
            for effect in array(&layer["effects"]) {
                usage.background_effect(&mut docs, effect);
            }
        }
        for effect in array(&scene["effects"]) {
            usage.background_effect(&mut docs, effect);
        }
        (usage, preview, layers)
    }

    fn background_effect<R: Read + Seek>(
        &mut self,
        docs: &mut SceneDocuments<'_, R>,
        effect: &Value,
    ) {
        self.record_effect(docs, effect);
        if let Some(file) = effect["file"]
            .as_str()
            .and_then(|name| docs.json_once(name, "effects/", DocumentUsage::Effect))
        {
            self.record_effect(docs, &file);
        }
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

pub(crate) fn normalize_asset_path(path: &str) -> String {
    path.replace('\\', "/")
        .trim_start_matches("./")
        .to_ascii_lowercase()
}

fn array(value: &Value) -> &[Value] {
    value.as_array().map_or(&[], Vec::as_slice)
}

fn property(value: &Value) -> &Value {
    value.get("value").unwrap_or(value)
}

fn visible(object: &Value) -> bool {
    property(&object["visible"]).as_bool() != Some(false)
        && property(&object["alpha"])
            .as_f64()
            .is_none_or(|alpha| alpha > 0.0)
}

fn overlay(value: &Value) -> bool {
    ["blending", "blendmode", "blend"].iter().any(|key| {
        property(&value[*key]).as_str().is_some_and(|mode| {
            !matches!(
                mode.to_ascii_lowercase().as_str(),
                "normal" | "translucent" | "opaque" | "alpha" | "disabled"
            )
        })
    }) || property(&value["shader"]).as_str().is_some_and(|name| {
        ["particle", "effects/", "additive"]
            .iter()
            .any(|s| name.to_lowercase().contains(s))
    })
}

fn spritesheet(value: &Value) -> bool {
    value.as_object().is_some_and(|object| {
        object.iter().any(|(key, setting)| {
            let key = key.to_ascii_lowercase();
            (key.contains("spritesheet") || key == "framesheet")
                && !matches!(setting, Value::Null | Value::Bool(false))
        })
    })
}

fn pair(value: &Value) -> Option<(f64, f64)> {
    let value = property(value);
    if let Some(text) = value.as_str() {
        let mut parts = text.split_whitespace();
        return Some((parts.next()?.parse().ok()?, parts.next()?.parse().ok()?));
    }
    if let Some(n) = value.as_f64() {
        return Some((n, n));
    }
    Some((value[0].as_f64()?, value[1].as_f64()?))
}

// Scene coordinates are centered on each parent, with Y pointing up.
fn background_layer<'a>(
    order: usize,
    mut layer: &'a Value,
    parents: &HashMap<u64, &'a Value>,
    canvas: &Value,
) -> Option<BackgroundLayer> {
    let mut size = pair(&layer["size"])?;
    let mut center = (0., 0.);
    for _ in 0..16 {
        if !visible(layer) || property(&layer["alpha"]).as_f64().unwrap_or(1.) != 1. {
            return None;
        }
        if !layer["angles"].is_null()
            && !property(&layer["angles"])
                .as_str()?
                .split_whitespace()
                .all(|v| v.parse::<f64>() == Ok(0.))
        {
            return None;
        }
        let scale = pair(&layer["scale"]).unwrap_or((1., 1.));
        let origin = pair(&layer["origin"]).unwrap_or((0., 0.));
        center = (origin.0 + center.0 * scale.0, origin.1 + center.1 * scale.1);
        size = (size.0 * scale.0, size.1 * scale.1);
        if layer["parent"].is_null() {
            return (size.0 > 0. && size.1 > 0. && center.0.is_finite() && center.1.is_finite())
                .then_some(BackgroundLayer {
                    order,
                    viewport: canvas["width"].as_f64().zip(canvas["height"].as_f64()),
                    center,
                    size,
                });
        }
        layer = parents.get(&layer["parent"].as_u64()?)?;
    }
    None
}

fn covers(layer: &Value, model: &Value, canvas: &Value) -> bool {
    let (Some(w), Some(h)) = (canvas["width"].as_f64(), canvas["height"].as_f64()) else {
        return true;
    };
    let size = if model["fullscreen"] == true || layer["fullscreen"] == true {
        (w, h)
    } else if let Some(size) = pair(&layer["size"]) {
        size
    } else if model["autosize"] == true {
        (w, h)
    } else {
        (
            model["width"].as_f64().unwrap_or(w),
            model["height"].as_f64().unwrap_or(h),
        )
    };
    let scale = pair(&layer["scale"]).unwrap_or((1., 1.));
    size.0 * scale.0.abs() >= w * 0.7 && size.1 * scale.1.abs() >= h * 0.7
}
