use std::time::Duration;

const MAX_RESPONSE: usize = 512 * 1024;

async fn bounded(mut response: reqwest::Response) -> Option<Vec<u8>> {
    if !response.status().is_success() {
        return None;
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if bytes.len().checked_add(chunk.len())? > MAX_RESPONSE {
            return None;
        }
        bytes.extend_from_slice(&chunk);
    }
    Some(bytes)
}

fn profile_name(xml: &str) -> Option<String> {
    let name = xml
        .split_once("<steamID>")?
        .1
        .split_once("</steamID>")?
        .0
        .trim();
    let name = if let Some(cdata) = name
        .strip_prefix("<![CDATA[")
        .and_then(|s| s.strip_suffix("]]>"))
    {
        cdata.to_owned()
    } else {
        name.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    };
    (!name.trim().is_empty()).then(|| name.trim().to_owned())
}

#[tauri::command]
pub(crate) async fn resolve_workshop_author(id: String) -> Result<Option<String>, String> {
    if id.parse::<u64>().ok().filter(|id| *id != 0).is_none()
        || !id.bytes().all(|b| b.is_ascii_digit())
    {
        return Ok(None);
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(7))
        .user_agent("RePKG-GUI")
        .build()
        .map_err(|e| e.to_string())?;
    let result = client
        .post("https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/")
        .header("Content-Type", "application/x-www-form-urlencoded")
        .body(format!("itemcount=1&publishedfileids%5B0%5D={id}"))
        .send()
        .await
        .map_err(|e| e.to_string())?;
    let Some(bytes) = bounded(result).await else {
        return Ok(None);
    };
    let value: serde_json::Value = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
    let item = &value["response"]["publishedfiledetails"][0];
    if item["result"].as_u64() != Some(1)
        || item["publishedfileid"].as_str() != Some(id.as_str())
        || item["consumer_app_id"]
            .as_u64()
            .is_some_and(|app| app != 431960)
    {
        return Ok(None);
    }
    let Some(creator) = item["creator"].as_str().filter(|value| {
        value.parse::<u64>().is_ok() && value.bytes().all(|byte| byte.is_ascii_digit())
    }) else {
        return Ok(None);
    };
    let profile = client
        .get(format!(
            "https://steamcommunity.com/profiles/{creator}/?xml=1"
        ))
        .send()
        .await;
    let name = match profile {
        Ok(response) => bounded(response).await.and_then(|bytes| {
            let xml = std::str::from_utf8(&bytes).ok()?;
            let id = xml
                .split_once("<steamID64>")?
                .1
                .split_once("</steamID64>")?
                .0;
            (id == creator).then(|| profile_name(xml)).flatten()
        }),
        Err(_) => None,
    };
    Ok(Some(name.unwrap_or_else(|| format!("SteamID {creator}"))))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses_public_profile_name() {
        assert_eq!(
            profile_name("<profile><steamID><![CDATA[夜莺 & Night]]></steamID></profile>")
                .as_deref(),
            Some("夜莺 & Night")
        );
        assert_eq!(
            profile_name("<steamID>A &amp; B</steamID>").as_deref(),
            Some("A & B")
        );
        assert_eq!(profile_name("<steamID> </steamID>"), None);
    }
}
