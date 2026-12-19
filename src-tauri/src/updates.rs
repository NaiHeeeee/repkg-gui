use serde::{Deserialize, Serialize};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

mod protocol;
pub(crate) mod package;

pub const REPO_RELEASES_URL: &str = "https://github.com/naiheeeee/repkg-gui/releases";
const RELEASES_API_URL: &str =
    "https://api.github.com/repos/naiheeeee/repkg-gui/releases?per_page=20";
const RELEASES_LATEST_URL: &str = "https://github.com/naiheeeee/repkg-gui/releases/latest";

const KNOWN_PLATFORMS: &[&str] = &[
    "windows",
    "android",
    "macos",
    "linux",
    "ios",
    "harmonyos",
];

const IGNORED_ASSET_SUFFIXES: &[&str] = &[
    ".sha256",
    ".sha512",
    ".md5",
    ".sig",
    ".asc",
    ".txt",
    ".json",
    ".yml",
    ".yaml",
    ".blockmap",
    ".pdb",
    ".symbols",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UpdateTarget {
    pub platform: String,
    pub arches: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub struct SemVer {
    pub major: u64,
    pub minor: u64,
    pub patch: u64,
}

impl SemVer {
    pub fn display(&self) -> String {
        format!("v{}.{}.{}", self.major, self.minor, self.patch)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedReleaseTag {
    pub raw_tag: String,
    pub platform: Option<String>,
    pub version: SemVer,
    pub prerelease: bool,
}

#[derive(Debug, Clone, Default, Deserialize)]
pub struct GithubAsset {
    pub name: String,
    pub browser_download_url: Option<String>,
    pub size: Option<u64>,
    pub digest: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct GithubRelease {
    pub tag_name: String,
    #[serde(default)]
    pub draft: bool,
    #[serde(default)]
    pub prerelease: bool,
    #[serde(default)]
    pub assets: Vec<GithubAsset>,
    pub body: Option<String>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum DistributionKind {
    Installer,
    Portable,
    #[default]
    Other,
}

fn distribution_kind(platform: &str, dynamic_core: bool) -> DistributionKind {
    match (platform, dynamic_core) {
        ("windows", true) => DistributionKind::Installer,
        ("windows", false) => DistributionKind::Portable,
        _ => DistributionKind::Other,
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LatestReleaseInfo {
    pub tag: String,
    pub version: String,
    pub release_url: String,
    pub platform: String,
    pub asset_name: Option<String>,
    pub asset_size: Option<u64>,
    pub download_url: Option<String>,
    pub sha256: Option<String>,
    pub checksum_fetch_failed: bool,
    pub release_notes: String,
    pub distribution_kind: DistributionKind,
    pub in_app_supported: bool,
}

#[derive(Default)]
struct ReleaseCache {
    etag: Option<String>,
    releases: Vec<GithubRelease>,
}

fn release_cache() -> &'static Mutex<ReleaseCache> {
    static CACHE: OnceLock<Mutex<ReleaseCache>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(ReleaseCache::default()))
}

pub fn current_target() -> UpdateTarget {
    let platform = canonical_platform(std::env::consts::OS)
        .unwrap_or_else(|| std::env::consts::OS.to_ascii_lowercase());
    let arch = canonical_arch(&platform, std::env::consts::ARCH)
        .unwrap_or_else(|| std::env::consts::ARCH.to_ascii_lowercase());
    UpdateTarget {
        platform,
        arches: vec![arch],
    }
}

pub fn canonical_platform(raw: &str) -> Option<String> {
    let lower = raw.trim().to_ascii_lowercase();
    if lower.is_empty() {
        return None;
    }
    let normalized = match lower.as_str() {
        "windows" | "win" | "win32" | "win64" => "windows",
        "android" => "android",
        "macos" | "darwin" | "osx" | "mac" => "macos",
        "linux" => "linux",
        "ios" => "ios",
        "harmonyos" | "ohos" => "harmonyos",
        other
            if other
                .bytes()
                .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit())
                && other.as_bytes()[0].is_ascii_lowercase() =>
        {
            other
        }
        _ => return None,
    };
    Some(normalized.to_owned())
}

pub fn canonical_arch(platform: &str, raw: &str) -> Option<String> {
    let lower = raw.trim().to_ascii_lowercase();
    if platform == "android" {
        return match lower.as_str() {
            "arm64-v8a" | "arm64" | "aarch64" => Some("arm64-v8a".to_owned()),
            "armeabi-v7a" | "armv7" | "armeabi" | "arm32" => Some("armeabi-v7a".to_owned()),
            "x86_64" | "x64" | "amd64" => Some("x86_64".to_owned()),
            "x86" | "i386" | "i686" => Some("x86".to_owned()),
            "universal" | "all" => Some("universal".to_owned()),
            _ => None,
        };
    }
    match lower.as_str() {
        "x86_64" | "x64" | "amd64" | "win64" => Some("x64".to_owned()),
        "aarch64" | "arm64" => Some("arm64".to_owned()),
        "x86" | "i386" | "i686" | "win32" => Some("x86".to_owned()),
        "universal" | "fat" => Some("universal".to_owned()),
        _ => None,
    }
}

pub fn parse_semver(raw: &str) -> Option<(SemVer, bool)> {
    let trimmed = raw.trim();
    let stripped = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    let without_build = stripped.split('+').next().unwrap_or(stripped);
    let (core, prerelease) = match without_build.split_once('-') {
        Some((core, pre)) if !pre.is_empty() => (core, true),
        Some(_) => return None,
        None => (without_build, false),
    };
    let mut parts = core.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next()?.parse::<u64>().ok()?;
    let patch = parts.next()?.parse::<u64>().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some((SemVer { major, minor, patch }, prerelease))
}

pub fn parse_release_tag(raw_tag: &str) -> Option<ParsedReleaseTag> {
    let tag = raw_tag.trim();
    if tag.is_empty() {
        return None;
    }
    if let Some((version, prerelease)) = parse_semver(tag) {
        return Some(ParsedReleaseTag {
            raw_tag: tag.to_owned(),
            platform: None,
            version,
            prerelease,
        });
    }
    let (prefix, rest) = tag.split_once('-')?;
    let platform = canonical_platform(prefix)?;
    if !(rest.starts_with('v') || rest.starts_with('V')) {
        return None;
    }
    let (version, prerelease) = parse_semver(rest)?;
    Some(ParsedReleaseTag {
        raw_tag: tag.to_owned(),
        platform: Some(platform),
        version,
        prerelease,
    })
}

pub fn is_safe_release_tag(tag: &str) -> bool {
    !tag.is_empty()
        && tag != "."
        && tag != ".."
        && tag
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte))
}

pub fn build_release_tag_url(tag: &str) -> Option<String> {
    if !is_safe_release_tag(tag) {
        return None;
    }
    Some(format!("{REPO_RELEASES_URL}/tag/{tag}"))
}

fn contains_token(haystack: &str, needle: &str) -> bool {
    haystack
        .split(|c: char| !c.is_ascii_alphanumeric())
        .any(|part| part == needle)
}

fn detect_explicit_platforms(lower_name: &str) -> Vec<&'static str> {
    let mut found = Vec::new();
    let checks: &[(&str, &[&str])] = &[
        ("windows", &["windows", "win", "win32", "win64"]),
        ("android", &["android"]),
        ("macos", &["macos", "darwin", "osx", "mac"]),
        ("linux", &["linux"]),
        ("ios", &["ios"]),
        ("harmonyos", &["harmonyos", "ohos"]),
    ];
    for &(platform, aliases) in checks {
        if aliases.iter().any(|alias| contains_token(lower_name, alias)) {
            found.push(platform);
        }
    }
    found
}

fn detect_explicit_arches(platform: &str, lower_name: &str) -> Vec<String> {
    let mut arches = Vec::new();
    let mut push_unique = |arch: String| {
        if !arches.contains(&arch) {
            arches.push(arch);
        }
    };
    if platform == "android" {
        if lower_name.contains("arm64-v8a") || lower_name.contains("arm64_v8a") {
            push_unique("arm64-v8a".to_owned());
        }
        if lower_name.contains("armeabi-v7a") || lower_name.contains("armeabi_v7a") {
            push_unique("armeabi-v7a".to_owned());
        }
        if lower_name.contains("x86_64") || lower_name.contains("x86-64") {
            push_unique("x86_64".to_owned());
        }
    } else if lower_name.contains("x86_64") || lower_name.contains("x86-64") {
        push_unique("x64".to_owned());
    }

    for token in lower_name.split(|c: char| !c.is_ascii_alphanumeric()) {
        if token.is_empty() {
            continue;
        }
        if let Some(arch) = canonical_arch(platform, token) {
            push_unique(arch);
        }
    }
    arches
}

fn asset_matches_platform(lower_name: &str, platform: &str) -> bool {
    if IGNORED_ASSET_SUFFIXES
        .iter()
        .any(|suffix| lower_name.ends_with(suffix))
    {
        return false;
    }

    let explicit = detect_explicit_platforms(lower_name);
    if !explicit.is_empty() && !explicit.iter().any(|p| *p == platform) {
        return false;
    }

    match platform {
        "windows" => {
            lower_name.ends_with(".exe")
                || lower_name.ends_with(".msi")
                || lower_name.ends_with(".zip")
        }
        "android" => lower_name.ends_with(".apk"),
        "macos" => {
            lower_name.ends_with(".dmg")
                || lower_name.ends_with(".pkg")
                || lower_name.ends_with(".app.tar.gz")
                || (lower_name.ends_with(".zip") && explicit.contains(&"macos"))
        }
        "linux" => {
            lower_name.ends_with(".appimage")
                || lower_name.ends_with(".deb")
                || lower_name.ends_with(".rpm")
                || ((lower_name.ends_with(".tar.gz") || lower_name.ends_with(".tar.xz"))
                    && !lower_name.ends_with(".app.tar.gz")
                    && explicit.contains(&"linux"))
        }
        "ios" => lower_name.ends_with(".ipa"),
        "harmonyos" => lower_name.ends_with(".hap"),
        other => {
            // Forward-compatible matching for future platform slugs declared in asset filenames.
            !KNOWN_PLATFORMS.contains(&other) && contains_token(lower_name, other)
        }
    }
}

fn asset_kind_rank(lower_name: &str, platform: &str) -> u32 {
    match platform {
        "windows" => {
            if lower_name.ends_with(".exe") || lower_name.ends_with(".msi") {
                2
            } else {
                1
            }
        }
        "macos" => {
            if lower_name.ends_with(".dmg") || lower_name.ends_with(".pkg") {
                2
            } else {
                1
            }
        }
        "linux" => {
            if lower_name.ends_with(".appimage") {
                2
            } else {
                1
            }
        }
        _ => 1,
    }
}

pub fn match_best_asset<'a>(
    assets: &'a [GithubAsset],
    target: &UpdateTarget,
    kind: DistributionKind,
) -> Option<&'a GithubAsset> {
    let mut best: Option<((u32, u32), &'a GithubAsset)> = None;
    for asset in assets {
        let lower = asset.name.trim().to_ascii_lowercase();
        if lower.is_empty() || !asset_matches_platform(&lower, &target.platform) {
            continue;
        }
        let detected = detect_explicit_arches(&target.platform, &lower);
        match kind {
            DistributionKind::Portable if !lower.ends_with(".zip")
                || !target.arches.iter().any(|arch| detected.contains(arch)) => continue,
            DistributionKind::Installer if !lower.ends_with(".exe") && !lower.ends_with(".msi") => continue,
            _ => {}
        }
        let arch_rank = if detected.is_empty() {
            10
        } else if let Some(index) = target
            .arches
            .iter()
            .position(|want| detected.iter().any(|found| found == want))
        {
            100u32.saturating_sub(index as u32)
        } else if detected.iter().any(|found| found == "universal") {
            20
        } else {
            continue;
        };
        let score = (arch_rank, asset_kind_rank(&lower, &target.platform)
            + u32::from(kind == DistributionKind::Installer && lower.ends_with("-installer.exe")));
        if best.as_ref().is_none_or(|(best_score, _)| score > *best_score) {
            best = Some((score, asset));
        }
    }
    best.map(|(_, asset)| asset)
}

pub fn select_latest_release(
    releases: &[GithubRelease],
    current_version: &str,
    target: &UpdateTarget,
    kind: DistributionKind,
) -> Result<Option<LatestReleaseInfo>, String> {
    let (current, _) =
        parse_semver(current_version).ok_or_else(|| format!("Invalid installed version: {current_version}"))?;

    let mut best: Option<(SemVer, bool, LatestReleaseInfo)> = None;
    for release in releases {
        if release.draft || release.prerelease {
            continue;
        }
        let Some(parsed) = parse_release_tag(&release.tag_name) else {
            continue;
        };
        if parsed.prerelease {
            continue;
        }
        if let Some(tag_platform) = &parsed.platform {
            if tag_platform != &target.platform {
                continue;
            }
        }
        let Some(asset) = match_best_asset(&release.assets, target, kind) else {
            continue;
        };
        let Some(release_url) = build_release_tag_url(&parsed.raw_tag) else {
            continue;
        };
        if parsed.version <= current {
            continue;
        }
        let is_platform_scoped = parsed.platform.is_some();
        let download_url = asset.browser_download_url.as_deref()
            .filter(|url| protocol::is_release_asset_url(url, &parsed.raw_tag, &asset.name))
            .map(str::to_owned);
        let candidate = LatestReleaseInfo {
            tag: parsed.raw_tag,
            version: parsed.version.display(),
            release_url,
            platform: target.platform.clone(),
            asset_name: Some(asset.name.clone()),
            asset_size: asset.size,
            download_url,
            sha256: asset.digest.as_deref().and_then(|digest| digest.strip_prefix("sha256:"))
                .and_then(protocol::normalized_sha256),
            release_notes: protocol::clean_release_notes(release.body.as_deref().unwrap_or_default()),
            distribution_kind: kind,
            ..Default::default()
        };
        let replaces = match &best {
            None => true,
            Some((best_ver, best_scoped, _)) => {
                (parsed.version, is_platform_scoped) > (*best_ver, *best_scoped)
            }
        };
        if replaces {
            best = Some((parsed.version, is_platform_scoped, candidate));
        }
    }

    Ok(best.map(|(_, _, info)| info))
}

pub fn evaluate_head_fallback_tag(
    redirected_tag: &str,
    current_version: &str,
    target: &UpdateTarget,
) -> Result<Option<LatestReleaseInfo>, String> {
    let (current, _) =
        parse_semver(current_version).ok_or_else(|| format!("Invalid installed version: {current_version}"))?;
    let parsed = parse_release_tag(redirected_tag)
        .ok_or_else(|| format!("Unrecognized latest release tag: {redirected_tag}"))?;
    if parsed.prerelease {
        return Err("Latest release redirect points to a prerelease".into());
    }
    match parsed.platform.as_deref() {
        Some(p) if p == target.platform => {
            if parsed.version <= current {
                return Ok(None);
            }
            let release_url = build_release_tag_url(&parsed.raw_tag)
                .ok_or_else(|| format!("Unsafe release tag: {}", parsed.raw_tag))?;
            Ok(Some(LatestReleaseInfo {
                tag: parsed.raw_tag,
                version: parsed.version.display(),
                release_url,
                platform: target.platform.clone(),
                asset_name: None,
                distribution_kind: distribution_kind(&target.platform, cfg!(feature = "dynamic-core")),
                ..Default::default()
            }))
        }
        None if parsed.version <= current => Ok(None),
        _ => Err("GitHub API rate limit exceeded; cannot verify platform assets".into()),
    }
}

async fn fetch_head_latest_tag(client: &reqwest::Client) -> Result<String, String> {
    let response = client
        .head(RELEASES_LATEST_URL)
        .send()
        .await
        .and_then(reqwest::Response::error_for_status)
        .map_err(|error| error.to_string())?;

    let url = response.url();
    if let Some((path, tag)) = url.path().rsplit_once('/') {
        if url.scheme() == "https"
            && url.host_str() == Some("github.com")
            && path.eq_ignore_ascii_case("/naiheeeee/repkg-gui/releases/tag")
            && is_safe_release_tag(tag)
        {
            return Ok(tag.to_owned());
        }
    }
    Err("GitHub did not redirect to a RePKG-GUI release tag".into())
}

#[tauri::command]
pub async fn check_latest_release(
    current_version: String,
) -> Result<Option<LatestReleaseInfo>, String> {
    #[cfg(windows)]
    let _check = package::begin_check()?;
    let result = fetch_latest_release(&current_version).await?;
    package::remember_release(result.as_ref().filter(|release| release.in_app_supported))?;
    Ok(result)
}

async fn fetch_latest_release(current_version: &str) -> Result<Option<LatestReleaseInfo>, String> {
    let target = current_target();
    let kind = distribution_kind(&target.platform, cfg!(feature = "dynamic-core"));
    let client = protocol::client_builder().await?
        .timeout(Duration::from_secs(10))
        .user_agent(format!("RePKG-GUI/{current_version}"))
        .build()
        .map_err(|error| error.to_string())?;

    let cached_etag = release_cache()
        .lock()
        .ok()
        .and_then(|guard| guard.etag.clone());

    let mut request = client
        .get(RELEASES_API_URL)
        .header(reqwest::header::ACCEPT, "application/vnd.github+json");
    if let Some(etag) = cached_etag {
        request = request.header(reqwest::header::IF_NONE_MATCH, etag);
    }

    let response = request.send().await.map_err(|error| error.to_string())?;
    let status = response.status();

    if status == reqwest::StatusCode::NOT_MODIFIED {
        let cached = release_cache()
            .lock()
            .map_err(|_| "Release cache lock poisoned".to_owned())?
            .releases
            .clone();
        return enrich_release(&client, &cached, current_version, &target, kind).await;
    }

    if status.is_success() {
        let new_etag = response
            .headers()
            .get(reqwest::header::ETAG)
            .and_then(|value| value.to_str().ok())
            .map(str::to_owned);
        let body = response.text().await.map_err(|error| error.to_string())?;
        let releases: Vec<GithubRelease> =
            serde_json::from_str(&body).map_err(|error| format!("Invalid releases payload: {error}"))?;
        if let Ok(mut guard) = release_cache().lock() {
            guard.etag = new_etag;
            guard.releases = releases.clone();
        }
        return enrich_release(&client, &releases, current_version, &target, kind).await;
    }

    if status == reqwest::StatusCode::FORBIDDEN || status == reqwest::StatusCode::TOO_MANY_REQUESTS {
        let cached = release_cache()
            .lock()
            .ok()
            .map(|guard| guard.releases.clone())
            .unwrap_or_default();
        if !cached.is_empty() {
            return enrich_release(&client, &cached, current_version, &target, kind).await;
        }
        let head_tag = fetch_head_latest_tag(&client).await?;
        if kind == DistributionKind::Installer {
            if let Some(parsed) = parse_release_tag(&head_tag).filter(|tag| {
                !tag.prerelease && tag.platform.as_deref().is_none_or(|p| p == "windows")
                    && parse_semver(current_version).is_some_and(|(v, _)| tag.version > v)
            }) {
                let url = format!("{REPO_RELEASES_URL}/download/{head_tag}/SHA256SUMS.txt");
                if let Ok(manifest) = protocol::fetch_checksum_manifest(&client, &url).await {
                    if let Some(release) = installer_from_manifest(&parsed, &manifest, current_version, &target)? {
                        return Ok(Some(release));
                    }
                }
            }
        }
        return evaluate_head_fallback_tag(&head_tag, current_version, &target);
    }

    Err(format!("GitHub Releases returned {}", status.as_u16()))
}

// A tag alone cannot establish that a unified release includes the Windows installer.
fn installer_from_manifest(
    tag: &ParsedReleaseTag,
    manifest: &str,
    current_version: &str,
    target: &UpdateTarget,
) -> Result<Option<LatestReleaseInfo>, String> {
    let version = tag.version.display();
    let name = format!("repkg-gui_{}_x64-installer.exe", version.trim_start_matches('v'));
    let Some(hash) = protocol::manifest_sha256(manifest, &name) else {
        return Ok(None);
    };
    let url = format!("{REPO_RELEASES_URL}/download/{}/{name}", tag.raw_tag);
    if !protocol::is_release_asset_url(&url, &tag.raw_tag, &name) {
        return Ok(None);
    }
    let release = GithubRelease {
        tag_name: tag.raw_tag.clone(),
        draft: false,
        prerelease: tag.prerelease,
        assets: vec![GithubAsset {
            name,
            browser_download_url: Some(url),
            digest: Some(format!("sha256:{hash}")),
            size: None,
        }],
        body: None,
    };
    let mut result = select_latest_release(&[release], current_version, target, DistributionKind::Installer)?;
    if let Some(info) = &mut result {
        info.in_app_supported = info.download_url.is_some() && info.sha256.is_some();
    }
    Ok(result)
}

async fn enrich_release(
    client: &reqwest::Client,
    releases: &[GithubRelease],
    current_version: &str,
    target: &UpdateTarget,
    kind: DistributionKind,
) -> Result<Option<LatestReleaseInfo>, String> {
    let Some(mut release) = select_latest_release(releases, current_version, target, kind)? else {
        return Ok(None);
    };
    if release.sha256.is_none() && release.download_url.is_some() {
        if let Some(url) = releases.iter().filter(|item| item.tag_name == release.tag)
            .flat_map(|item| &item.assets)
            .find(|asset| asset.name == "SHA256SUMS.txt")
            .and_then(|asset| asset.browser_download_url.as_deref())
            .filter(|url| protocol::is_release_asset_url(url, &release.tag, "SHA256SUMS.txt"))
        {
            match protocol::fetch_checksum_manifest(client, url).await {
                Ok(manifest) => {
                    release.sha256 = protocol::manifest_sha256(
                        &manifest,
                        release.asset_name.as_deref().unwrap_or_default(),
                    );
                }
                Err(_) => release.checksum_fetch_failed = true,
            }
        }
    }
    release.in_app_supported = kind != DistributionKind::Other
        && release.download_url.is_some() && release.sha256.is_some();
    Ok(Some(release))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn asset(name: &str) -> GithubAsset {
        GithubAsset {
            name: name.to_owned(),
            ..Default::default()
        }
    }

    fn release(tag: &str, assets: &[&str]) -> GithubRelease {
        GithubRelease {
            tag_name: tag.to_owned(),
            draft: false,
            prerelease: false,
            assets: assets.iter().map(|n| asset(n)).collect(),
            body: None,
        }
    }

    fn target(platform: &str, arches: &[&str]) -> UpdateTarget {
        UpdateTarget {
            platform: platform.to_owned(),
            arches: arches.iter().map(|a| (*a).to_owned()).collect(),
        }
    }

    #[test]
    fn rate_limited_installer_requires_matching_manifest_and_target() {
        let hash = "ab".repeat(32);
        let manifest = format!("{hash}  repkg-gui_1.5.0_x64-installer.exe");
        let resolve = |tag: &str, arch: &str, text: &str| {
            installer_from_manifest(&parse_release_tag(tag).unwrap(), text, "1.4.1",
                &target("windows", &[arch])).unwrap()
        };
        for tag in ["v1.5.0", "windows-v1.5.0"] {
            let info = resolve(tag, "x64", &manifest).unwrap();
            assert!(info.in_app_supported);
            assert_eq!(info.sha256.as_deref(), Some(hash.as_str()));
            assert_eq!(info.distribution_kind, DistributionKind::Installer);
        }
        assert!(resolve("v1.5.0", "arm64", &manifest).is_none());
        assert!(resolve("android-v1.5.0", "x64", &manifest).is_none());
        assert!(resolve("v1.5.1", "x64", &manifest).is_none());
        assert!(resolve("v1.5.0", "x64", &manifest.replace("-installer.exe", ".zip")).is_none());
    }

    #[test]
    fn parses_unified_and_platform_scoped_tags() {
        let unified = parse_release_tag("v1.2.3").unwrap();
        assert_eq!(unified.platform, None);
        assert_eq!(unified.version, SemVer { major: 1, minor: 2, patch: 3 });
        assert!(!unified.prerelease);

        let android = parse_release_tag("android-v1.3.0").unwrap();
        assert_eq!(android.platform.as_deref(), Some("android"));
        assert_eq!(android.version, SemVer { major: 1, minor: 3, patch: 0 });
        assert!(!android.prerelease);

        let macos = parse_release_tag("darwin-v2.0.1").unwrap();
        assert_eq!(macos.platform.as_deref(), Some("macos"));

        let future = parse_release_tag("harmonyos-v1.0.0").unwrap();
        assert_eq!(future.platform.as_deref(), Some("harmonyos"));

        let pre = parse_release_tag("android-v1.4.0-beta.1").unwrap();
        assert!(pre.prerelease);

        assert!(parse_release_tag("nightly").is_none());
        assert!(parse_release_tag("android-1.3.0").is_none());
        assert!(parse_release_tag("v1.2").is_none());
    }

    #[test]
    fn windows_ignores_android_only_and_wrong_arch_releases() {
        let releases = vec![
            release("android-v1.5.0", &["repkg-gui_1.5.0_android-arm64-v8a.apk"]),
            release("v1.4.0", &["repkg-gui_1.4.0_android-arm64-v8a.apk"]),
            release("v1.3.5", &["repkg-gui_1.3.5_arm64-installer.exe"]),
            GithubRelease {
                prerelease: true,
                ..release("v1.3.4", &["repkg-gui_1.3.4_x64-installer.exe"])
            },
            GithubRelease {
                draft: true,
                ..release("v1.3.3", &["repkg-gui_1.3.3_x64-installer.exe"])
            },
            release(
                "v1.3.0",
                &[
                    "repkg-gui_1.3.0_x64.zip",
                    "repkg-gui_1.3.0_x64-installer.exe",
                    "repkg-gui_1.3.0_x64.zip.sha256",
                ],
            ),
            release("windows-v1.2.5", &["repkg-gui_1.2.5_x64.zip"]),
        ];

        let win = target("windows", &["x64"]);
        let info = select_latest_release(&releases, "v1.2.0", &win, distribution_kind("windows", true))
            .unwrap()
            .unwrap();
        assert_eq!(info.tag, "v1.3.0");
        assert_eq!(info.version, "v1.3.0");
        assert_eq!(info.asset_name.as_deref(), Some("repkg-gui_1.3.0_x64-installer.exe"));
        assert_eq!(
            info.release_url,
            "https://github.com/naiheeeee/repkg-gui/releases/tag/v1.3.0"
        );
        let portable = select_latest_release(&releases, "v1.2.0", &win, distribution_kind("windows", false))
            .unwrap().unwrap();
        assert_eq!(portable.tag, "v1.3.0");
        assert_eq!(portable.asset_name.as_deref(), Some("repkg-gui_1.3.0_x64.zip"));
        assert!(match_best_asset(&[asset("repkg-gui.zip"), asset("repkg-gui_arm64.zip")], &win, DistributionKind::Portable).is_none());
        assert!(match_best_asset(&[asset("repkg-gui_x64.zip")], &win, DistributionKind::Installer).is_none());
    }

    #[test]
    fn mixed_case_github_asset_enables_verified_in_app_update() {
        let name = "repkg-gui_1.4.0_x64-installer.exe";
        let url = format!("https://github.com/NaiHeeeee/repkg-gui/releases/download/v1.4.0/{name}");
        let digest = "ab".repeat(32);
        let releases = [GithubRelease {
            assets: vec![GithubAsset {
                name: name.into(),
                browser_download_url: Some(url.clone()),
                digest: Some(format!("sha256:{digest}")),
                ..Default::default()
            }],
            ..release("v1.4.0", &[])
        }];
        let client = reqwest::Client::new();
        let target = target("windows", &["x64"]);
        let release = tauri::async_runtime::block_on(enrich_release(
            &client, &releases, "1.3.0", &target, DistributionKind::Installer,
        ))
        .unwrap()
        .unwrap();
        assert_eq!(release.download_url.as_deref(), Some(url.as_str()));
        assert_eq!(release.sha256.as_deref(), Some(digest.as_str()));
        assert!(release.in_app_supported);
    }

    #[test]
    fn supports_future_macos_linux_and_android_targets() {
        let releases = vec![
            release(
                "v1.4.0",
                &[
                    "repkg-gui_1.4.0_x64-installer.exe",
                    "repkg-gui_1.4.0_macos-arm64.dmg",
                    "repkg-gui_1.4.0_linux-x64.AppImage",
                ],
            ),
            release(
                "android-v1.4.2",
                &[
                    "repkg-gui_1.4.2_android-universal.apk",
                    "repkg-gui_1.4.2_android-arm64-v8a.apk",
                ],
            ),
        ];

        let mac = select_latest_release(&releases, "1.2.0", &target("macos", &["arm64"]), DistributionKind::Other)
            .unwrap()
            .unwrap();
        assert_eq!(mac.tag, "v1.4.0");
        assert_eq!(mac.asset_name.as_deref(), Some("repkg-gui_1.4.0_macos-arm64.dmg"));

        assert!(select_latest_release(&releases, "1.2.0", &target("macos", &["x64"]), DistributionKind::Other)
            .unwrap()
            .is_none());

        let linux = select_latest_release(&releases, "1.2.0", &target("linux", &["x64"]), DistributionKind::Other)
            .unwrap()
            .unwrap();
        assert_eq!(linux.asset_name.as_deref(), Some("repkg-gui_1.4.0_linux-x64.AppImage"));

        let android = select_latest_release(
            &releases,
            "1.2.0",
            &target("android", &["arm64-v8a", "armeabi-v7a"]),
            DistributionKind::Other,
        )
        .unwrap()
        .unwrap();
        assert_eq!(android.tag, "android-v1.4.2");
        assert_eq!(android.version, "v1.4.2");
        assert_eq!(android.asset_name.as_deref(), Some("repkg-gui_1.4.2_android-arm64-v8a.apk"));
    }

    #[test]
    fn head_fallback_only_accepts_same_platform_or_confirmed_up_to_date() {
        let win = target("windows", &["x64"]);
        assert!(evaluate_head_fallback_tag("android-v1.5.0", "1.2.0", &win).is_err());
        assert!(evaluate_head_fallback_tag("v1.5.0", "1.2.0", &win).is_err());
        assert_eq!(
            evaluate_head_fallback_tag("v1.2.0", "1.2.0", &win).unwrap(),
            None
        );

        let win_scoped = evaluate_head_fallback_tag("windows-v1.3.0", "1.2.0", &win)
            .unwrap()
            .unwrap();
        assert_eq!(win_scoped.tag, "windows-v1.3.0");
        assert_eq!(win_scoped.version, "v1.3.0");
    }
}
