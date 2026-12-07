use reqwest::{redirect::Policy, Url};

#[cfg(windows)]
mod system_proxy;

const HOSTS: &[&str] = &[
    "github.com",
    "api.github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "github-releases.githubusercontent.com",
];

fn allowed_url(url: &Url) -> bool {
    url.scheme() == "https"
        && url.host_str().is_some_and(|host| HOSTS.contains(&host))
        && url.username().is_empty()
        && url.password().is_none()
        && url.port().is_none()
}

pub(super) async fn client_builder() -> Result<reqwest::ClientBuilder, String> {
    let builder = reqwest::Client::builder().redirect(Policy::custom(|attempt| {
        if attempt.previous().len() > 5 || !allowed_url(attempt.url()) {
            attempt.error("GitHub redirect rejected")
        } else {
            attempt.follow()
        }
    }));
    #[cfg(windows)]
    if ["HTTPS_PROXY", "ALL_PROXY"]
        .iter()
        .all(|name| std::env::var_os(name).is_none())
    {
        let proxies = tauri::async_runtime::spawn_blocking(system_proxy::github_proxies)
            .await
            .map_err(|error| error.to_string())?;
        if !proxies.is_empty() {
            let proxy = reqwest::Proxy::custom(move |url| proxies.get(url.host_str()?).cloned())
                .no_proxy(reqwest::NoProxy::from_env());
            return Ok(builder.proxy(proxy));
        }
    }
    Ok(builder)
}

pub(super) fn is_release_asset_url(raw: &str, tag: &str, name: &str) -> bool {
    if !super::is_safe_release_tag(tag)
        || name.is_empty()
        || !name
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || b"._-".contains(&byte))
        || name == "."
        || name == ".."
    {
        return false;
    }
    Url::parse(raw).is_ok_and(|url| {
        allowed_url(&url)
            && url.host_str() == Some("github.com")
            && url.query().is_none()
            && url.fragment().is_none()
            && url.path() == format!("/naiheeeee/repkg-gui/releases/download/{tag}/{name}")
    })
}

pub(super) fn normalized_sha256(value: &str) -> Option<String> {
    (value.len() == 64 && value.bytes().all(|byte| byte.is_ascii_hexdigit()))
        .then(|| value.to_ascii_lowercase())
}

pub(super) fn manifest_sha256(manifest: &str, filename: &str) -> Option<String> {
    let mut found = None;
    for line in manifest.lines() {
        let Some((_, name)) = line.split_at_checked(64) else {
            continue;
        };
        if name.strip_prefix("  ").or_else(|| name.strip_prefix(" *")) != Some(filename) {
            continue;
        }
        let digest = normalized_sha256(&line[..64])?;
        if found.as_ref().is_some_and(|previous| previous != &digest) {
            return None;
        }
        found = Some(digest);
    }
    found
}

pub(super) async fn fetch_checksum_manifest(
    client: &reqwest::Client,
    url: &str,
) -> Result<String, String> {
    let mut response = client.get(url).send().await.map_err(|error| error.to_string())?;
    let status = response.status();
    if status == reqwest::StatusCode::NOT_FOUND {
        return Ok(String::new());
    }
    if !status.is_success() {
        return Err(format!("Checksum manifest returned HTTP {}", status.as_u16()));
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|error| error.to_string())? {
        if bytes.len() + chunk.len() > 128 * 1024 {
            return Ok(String::new());
        }
        bytes.extend_from_slice(&chunk);
    }
    Ok(String::from_utf8(bytes).unwrap_or_default())
}

fn strip_blocks(mut source: String, opening: &str, closing: &str) -> String {
    loop {
        let lower = source.to_ascii_lowercase();
        let Some(start) = lower.find(opening) else {
            break;
        };
        let end = lower[start..]
            .find(closing)
            .map_or(source.len(), |index| start + index + closing.len());
        source.replace_range(start..end, "");
    }
    source
}

pub(super) fn clean_release_notes(body: &str) -> String {
    let body = strip_blocks(body.to_owned(), "<div align=\"center\"", "</div>");
    let body = strip_blocks(body, "<table", "</table>");
    let body = strip_blocks(body, "<details", ">");
    let body = strip_blocks(body, "<summary", ">");
    let body = strip_blocks(body, "</details", ">");
    let body = strip_blocks(body, "</summary", ">");
    let mut lines = body
        .lines()
        .filter(|line| {
            let lower = line.to_ascii_lowercase();
            !lower.contains("full changelog")
                && !(lower.contains("shields.io") && lower.contains("download"))
        })
        .map(str::trim_end)
        .collect::<Vec<_>>();
    while lines
        .last()
        .is_some_and(|line| line.trim().is_empty() || line.trim() == "---")
    {
        lines.pop();
    }
    let cleaned = lines.join("\n");
    cleaned.trim().chars().take(8_000).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn restricts_github_hosts_and_repository_asset_path() {
        for host in HOSTS {
            assert!(allowed_url(
                &Url::parse(&format!("https://{host}/asset")).unwrap()
            ));
        }
        for url in [
            "http://github.com/asset",
            "https://github.com.evil.test/asset",
            "https://github.com@evil.test/asset",
            "https://user@github.com/asset",
            "https://github.com:8443/asset",
        ] {
            assert!(!allowed_url(&Url::parse(url).unwrap()), "{url}");
        }
        assert!(is_release_asset_url(
            "https://github.com/naiheeeee/repkg-gui/releases/download/v1.3.0/test.zip",
            "v1.3.0",
            "test.zip"
        ));
        assert!(!is_release_asset_url(
            "https://github.com/other/repkg-gui/releases/download/v1.3.0/test.zip",
            "v1.3.0",
            "test.zip"
        ));
    }

    #[test]
    fn checksum_manifest_matches_exact_filename_and_rejects_conflicts() {
        let hash = "AB".repeat(32);
        let other = "cd".repeat(32);
        let manifest = format!("{other}  app.zip.old\r\n{hash} *app.zip\r\n");
        assert_eq!(
            manifest_sha256(&manifest, "app.zip"),
            Some(hash.to_ascii_lowercase())
        );
        assert_eq!(manifest_sha256(&manifest, "App.zip"), None);
        assert_eq!(
            manifest_sha256(&format!("{manifest}{other}  app.zip"), "app.zip"),
            None
        );
        assert_eq!(normalized_sha256(&"z".repeat(64)), None);
    }

    #[test]
    fn removes_release_boilerplate_and_keeps_change_summary() {
        let body = "<div align=\"center\">banner</div>\n## What's new\n- Fix extraction\n<table><tr>downloads</tr></table>\n<details open><summary>More</summary>\n- New setting\n</details>\n[![Downloads](https://img.shields.io/github/downloads/repo/total)](link)\n---\n**Full Changelog**: link";
        assert_eq!(
            clean_release_notes(body),
            "## What's new\n- Fix extraction\n\nMore\n- New setting"
        );
        assert_eq!(
            clean_release_notes(&"界".repeat(8_001)).chars().count(),
            8_000
        );
    }
}
