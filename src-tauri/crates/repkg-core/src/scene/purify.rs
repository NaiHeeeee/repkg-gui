use serde_json::Value;

// The player never changes project properties during a session. Only prune
// selectors when both the saved visibility and the project binding agree.
fn inactive(visible: &Value, properties: &Value) -> bool {
    if visible == false {
        return true;
    }
    if visible["value"] != false || visible.get("animation").is_some() {
        return false;
    }
    let user = &visible["user"];
    if let Some(key) = user.as_str() {
        return properties[key]["type"] == "bool" && properties[key]["value"] == false;
    }
    let Some(key) = user["name"].as_str() else {
        return false;
    };
    let property = &properties[key];
    let integer = |v: &Value| {
        v.as_i64()
            .and_then(|n| i32::try_from(n).ok())
            .or_else(|| v.as_str()?.parse::<i32>().ok())
    };
    property["type"] == "combo"
        && matches!(
            (integer(&property["value"]), integer(&user["condition"])),
            (Some(selected), Some(option)) if selected != option
        )
}

pub(super) fn prepare(layers: &mut [Value], properties: &Value) {
    let mut parents = std::collections::HashMap::new();
    for (index, layer) in layers.iter_mut().enumerate() {
        if reason(layer).is_some() || inactive(&layer["visible"], properties) {
            layer["visible"] = Value::Bool(false);
        }
        if let Some(id) = layer["id"].as_u64() {
            parents.insert(id, index);
        }
    }
    for index in 0..layers.len() {
        let mut node = &layers[index];
        // Match WebWallGL's bounded ancestor traversal even for malformed cycles.
        for _ in 0..=64 {
            if node["visible"] == false {
                // Keep IDs, transforms and array order. WebWallGL otherwise loads
                // textures and compiles effects even for invisible nodes.
                let object = layers[index].as_object_mut().unwrap();
                for key in ["image", "particle", "sound", "text", "effects", "font", "model"] {
                    object.remove(key);
                }
                break;
            }
            let Some(parent) = node["parent"].as_u64().and_then(|id| parents.get(&id)) else {
                break;
            };
            node = &layers[*parent];
        }
    }
}

fn reason(o: &Value) -> Option<&'static str> {
    if o.get("text").is_some() {
        return Some("text");
    }
    if o.get("sound").is_some() {
        return Some("sound");
    }
    // Generic solid layers can host a spectrum even with an opaque effect name.
    if o["visible"]["user"] == "music"
        && o["image"]
            .as_str()
            .is_some_and(|s| s.contains("solidlayer"))
    {
        return Some("audio");
    }
    let label = ["name", "particle", "image", "file"]
        .iter()
        .filter_map(|k| o[*k].as_str())
        // Cursor event handlers are common on ordinary backdrop layers.
        .chain(["visible", "origin"].into_iter().filter_map(|key| {
            let user = &o[key]["user"];
            user.as_str().or_else(|| user["name"].as_str())
        }))
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase();
    let effects = o["effects"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|e| e["file"].as_str())
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase();
    if ["audio_bars", "spectrum", "visualizer", "audio_ring"]
        .iter()
        .any(|k| effects.contains(k))
    {
        return Some("audio");
    }
    for (reason, words) in [
        (
            "clock",
            &[
                "clock",
                "calendar",
                "datetime",
                "时钟",
                "日期",
                "時間",
                "时间",
                "時計",
                "time of day",
            ][..],
        ),
        (
            "cursor",
            &[
                "mouse",
                "cursor",
                "trail",
                "click ripple",
                "click_effect",
                "光标",
                "光標",
                "鼠标",
                "尾迹",
                "尾跡",
                "涟漪",
                "漣漪",
                "滑鼠",
                "点击特效",
                "點擊特效",
            ],
        ),
        (
            "audio",
            &[
                "spectrum",
                "frequency",
                "visualizer",
                "audio_bars",
                "mediaintegration",
                "media info",
                "album art",
                "albuim art",
                "album cover",
                "audio ring",
                "vinyl",
                "music title",
                "音频",
                "频谱",
                "音乐播放器",
            ],
        ),
        (
            "widget",
            &[
                "watermark overlay",
                "logo",
                "提示框",
                "网盘",
                "赞助",
                "版权",
                "字幕",
                "歌词",
                "歌詞",
                "subtitle",
                "lyrics",
                "credits",
                "提示窗",
                "art by",
                "©",
            ],
        ),
    ] {
        if words.iter().any(|w| label.contains(w)) {
            return Some(reason);
        }
    }
    // A main video may itself be named "有水印横屏" (watermarked landscape).
    if matches!(
        o["name"].as_str(),
        Some("水印" | "文字" | "文本" | "Watermark" | "watermark")
    ) {
        return Some("widget");
    }
    if o["name"]
        .as_str()
        .unwrap_or("")
        .to_lowercase()
        .split_whitespace()
        .any(|s| matches!(s, "time" | "date" | "audio"))
    {
        return Some("widget");
    }
    None
}

#[test]
fn hidden_resources_are_skipped_without_changing_scene_order() {
    use serde_json::json;
    let mut layers = vec![
        json!({"id":1,"parent":2,"image":"movie","origin":"1 2 3","effects":[{}]}),
        json!({"id":2,"visible":{"user":{"name":"time","condition":"4"},"value":false}}),
        json!({"id":3,"image":"day","visible":{"user":{"name":"time","condition":"1"},"value":false}}),
        json!({"id":4,"particle":"snow","visible":{"animation":{},"user":"enabled","value":false}}),
        json!({"id":5,"image":"unresolved","visible":{"user":"missing","value":false}}),
        json!({"id":6,"text":"clock","font":"clock.ttf"}),
        json!({"id":7,"image":"hidden","visible":{"user":"enabled","value":false}}),
        json!({"id":8,"model":"models/prop.mdl","visible":false}),
    ];
    prepare(
        &mut layers,
        &json!({"time":{"type":"combo","value":1},"enabled":{"type":"bool","value":false}}),
    );
    assert_eq!(layers[0], json!({"id":1,"parent":2,"origin":"1 2 3"}));
    assert_eq!(layers[1]["visible"], false);
    assert_eq!(layers[2]["image"], "day");
    assert_eq!(layers[3]["particle"], "snow");
    assert_eq!(layers[4]["image"], "unresolved");
    assert_eq!(layers[5], json!({"id":6,"visible":false}));
    assert!(layers[6].get("image").is_none());
    assert_eq!(layers[7], json!({"id":8,"visible":false}));
}

#[test]
fn cursor_handlers_do_not_make_the_backdrop_a_widget() {
    use serde_json::json;
    assert_eq!(
        reason(&json!({"visible":{"script":"function cursorClick(){play('LogoShake')}"}})),
        None
    );
    assert_eq!(
        reason(&json!({"visible":{"user":{"name":"mouseTrail"}}})),
        Some("cursor")
    );
}
