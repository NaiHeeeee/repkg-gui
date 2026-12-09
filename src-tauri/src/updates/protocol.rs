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
    let suffix = format!("/releases/download/{tag}/{name}");
    // URL parsing normalizes dot segments, so validate the original path too.
    let raw_path = raw.split_once("://")
        .and_then(|(_, rest)| rest.split_once('/'))
        .map(|(_, path)| path);
    Url::parse(raw).is_ok_and(|url| {
        allowed_url(&url)
            && url.host_str() == Some("github.com")
            && url.query().is_none()
            && url.fragment().is_none()
            && url.path().strip_prefix('/') == raw_path
            && url.path().strip_suffix(&suffix)
                .is_some_and(|repo| repo.eq_ignore_ascii_case("/naiheeeee/repkg-gui"))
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

fn strip_blocks(source: &str, opening: &str, closing: &str) -> String {
    let lower = source.to_ascii_lowercase();
    let mut output = String::with_capacity(source.len());
    let mut rest = 0;
    for (start, _) in lower.match_indices(opening) {
        if start < rest {
            continue;
        }
        let after_opening = start + opening.len();
        if !lower.as_bytes().get(after_opening)
            .is_some_and(|byte| byte.is_ascii_whitespace() || *byte == b'>')
        {
            continue;
        }
        output.push_str(&source[rest..start]);
        rest = lower[after_opening..].find(closing)
            .map_or(source.len(), |end| after_opening + end + closing.len());
    }
    output.push_str(&source[rest..]);
    output
}

fn strip_presentation_tags(source: &str) -> String {
    let mut result = String::with_capacity(source.len());
    for segment in source.split_inclusive('>') {
        let Some((text, raw_tag)) = segment.strip_suffix('>').and_then(|part| part.rsplit_once('<')) else {
            result.push_str(segment);
            continue;
        };
        let tag = raw_tag.strip_prefix('/').unwrap_or(raw_tag);
        let name = tag.split(|c: char| !(c.is_ascii_alphanumeric() || c == '_'))
            .next().unwrap_or_default();
        match name.to_ascii_lowercase().as_str() {
            "br" if !raw_tag.starts_with('/') && matches!(tag[name.len()..].trim(), "" | "/") => {
                result.push_str(text);
                result.push('\n');
            }
            "div" | "details" | "summary" | "p" | "span" | "a" | "img" | "hr" | "picture" | "source" => {
                result.push_str(text);
            }
            _ => result.push_str(segment),
        }
    }
    result
}

pub(super) fn clean_release_notes(body: &str) -> String {
    let body = strip_blocks(body, "<div align=\"center\"", "</div>");
    let body = strip_blocks(&body, "<table", "</table>");
    let content = body.replace("\r\n", "\n").replace('\r', "\n");
    let content = content.lines().filter(|line| {
        let lower = line.to_ascii_lowercase();
        !(lower.contains("full changelog")
            || (lower.contains("shields.io") && lower.contains("download"))
            || lower.contains("按系统选择下载")
            || lower.contains("download based on your os"))
    }).collect::<Vec<_>>().join("\n");
    let content = strip_presentation_tags(&content)
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&");
    let mut lines = Vec::new();
    for line in content.lines().map(str::trim_end) {
        if !line.is_empty() || lines.last() != Some(&"") {
            lines.push(line);
        }
    }
    while lines.last().is_some_and(|line| line.is_empty() || line.trim() == "---") {
        lines.pop();
    }
    lines.join("\n").trim().chars().take(8_000).collect()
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
        let prefix = "https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0";
        for name in ["repkg-gui_1.4.0_x64-installer.exe", "SHA256SUMS.txt"] {
            assert!(is_release_asset_url(&format!("{prefix}/{name}"), "v1.4.0", name));
        }
        for invalid in [
            "https://github.com/other/repkg-gui/releases/download/v1.4.0/test.zip",
            "https://github.com/other/../NaiHeeeee/repkg-gui/releases/download/v1.4.0/test.zip",
            "https://github.com/other/%2e%2e/NaiHeeeee/repkg-gui/releases/download/v1.4.0/test.zip",
            "https://github.com/NaiHeeeee/repkg-gui/releases/download/V1.4.0/test.zip",
            "https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0/Test.zip",
            "https://github.com/NaiHeeeee/repkg-gui/Releases/download/v1.4.0/test.zip",
            "https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0/test.zip?foo=bar",
            "https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0/test.zip#foo",
        ] {
            assert!(!is_release_asset_url(invalid, "v1.4.0", "test.zip"), "{invalid}");
        }
        assert!(!is_release_asset_url(&format!("{prefix}/test.zip"), "v1.4.0", "../test.zip"));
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

    #[test]
    fn generated_bilingual_release_notes_preserve_markdown_and_decode_entities() {
        let body = include_str!("../../../tests/fixtures/release-notes.generated.md");
        assert_eq!(
            clean_release_notes(body),
            "### 修复\n- **下载** & 校验\n  - `SHA256SUMS.txt`\n\nEnglish Changelog\n\n### Fixes\n- [Guide](https://example.org/guide)\n\nUse <pkg> \"now\" 'and' later\nNext line"
        );
    }
}
