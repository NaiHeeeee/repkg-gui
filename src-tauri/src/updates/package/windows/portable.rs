use super::{
    cache::{file_digest, reject_reparse},
    message, system_program, INVALID,
};
use sha2::Digest;
use std::{fs, os::windows::process::CommandExt, path::Path, process::Command};

const SCRIPT: &str = include_str!("portable-update.ps1");
const CREATE_NO_WINDOW: u32 = 0x08000000;
const PORTABLE_FILES: [(&str, &str); 3] = [
    ("repkg-gui.exe", "-ExeSha256"),
    ("LICENSE", "-LicenseSha256"),
    ("THIRD-PARTY-NOTICES.txt", "-NoticesSha256"),
];

fn powershell(script: &Path) -> Result<Command, String> {
    let mut command = Command::new(system_program(r"WindowsPowerShell\v1.0\powershell.exe")?);
    command
        .creation_flags(CREATE_NO_WINDOW)
        .args([
            "-NoLogo",
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "RemoteSigned",
            "-File",
        ])
        .arg(script);
    Ok(command)
}

pub(super) fn launch(zip: &Path) -> Result<(), String> {
    let exe = std::env::current_exe().map_err(message)?;
    if !exe
        .file_name()
        .and_then(|name| name.to_str())
        .is_some_and(|name| name.eq_ignore_ascii_case("repkg-gui.exe"))
    {
        return Err(INVALID.into());
    }
    let directory = exe.parent().ok_or(INVALID)?;
    reject_reparse(zip)?;
    for (name, _) in PORTABLE_FILES {
        reject_reparse(&directory.join(name))?;
    }
    tempfile::NamedTempFile::new_in(directory)
        .map_err(|_| "update_directory_read_only".to_owned())?;
    let data_dir = crate::application_data_dir()?;
    reject_reparse(&data_dir)?;
    let work = tempfile::Builder::new()
        .prefix("portable-")
        .tempdir_in(data_dir)
        .map_err(message)?;
    let script = work.path().join("portable-update.ps1");
    reject_reparse(&script)?;
    fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&script)
        .and_then(|mut file| std::io::Write::write_all(&mut file, SCRIPT.as_bytes()))
        .map_err(message)?;
    let extracted = work.path().join("extracted");
    reject_reparse(&extracted)?;
    fs::create_dir(&extracted).map_err(message)?;

    let output = powershell(&script)?
        .arg("-Archive")
        .arg(zip)
        .arg("-Extracted")
        .arg(&extracted)
        .output()
        .map_err(message)?;
    if !output.status.success() {
        return Err("update_invalid_archive".into());
    }
    reject_reparse(&script)?;
    reject_reparse(&extracted)?;
    let mut install = powershell(&script)?;
    install
        .arg("-ParentPid")
        .arg(std::process::id().to_string())
        .arg("-TargetExe")
        .arg(exe)
        .arg("-Extracted")
        .arg(&extracted);
    for (name, argument) in PORTABLE_FILES {
        let source = extracted.join(name);
        reject_reparse(&source)?;
        let required = name == "repkg-gui.exe";
        if !required && !source.try_exists().map_err(message)? {
            continue;
        }
        let (file, digest) = file_digest(&source, None, || Ok(()))?;
        if required && file.metadata().map_err(message)?.len() == 0 {
            return Err("update_invalid_archive".into());
        }
        install
            .arg(argument)
            .arg(format!("{:x}", digest.finalize()));
    }
    install.spawn().map_err(message)?;
    let _ = work.keep();
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn portable_extractor_rejects_unsafe_entry_paths() {
        let work = tempfile::tempdir().unwrap();
        let script = work.path().join("test.ps1");
        let functions = SCRIPT.split("# Entry point").next().unwrap();
        fs::write(&script, format!(r#"{functions}
$root = Join-Path $PSScriptRoot 'extracted'
foreach ($name in @('../outside.exe', '/root.exe', 'C:\root.exe', 'nested/../outside', 'nested//file', 'app.exe:stream', 'CON.txt', 'nested/file.')) {{
    $rejected = $false
    try {{ $null = Get-SafeEntryPath $root $name }} catch {{ $rejected = $true }}
    if (!$rejected) {{ throw "Accepted an unsafe entry: $name" }}
}}
if ((Get-SafeEntryPath $root 'nested/file.txt') -ne (Join-Path $root 'nested\file.txt')) {{ throw 'Rejected valid nested path' }}
"#)).unwrap();
        let result = powershell(&script)
            .unwrap()
            .arg("-Extracted")
            .arg(work.path())
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
    }

    #[test]
    fn portable_copy_rejects_stream_overrun_and_modified_files() {
        let work = tempfile::tempdir().unwrap();
        let script = work.path().join("test.ps1");
        let functions = SCRIPT.split("# Entry point").next().unwrap();
        let digest = format!("{:x}", sha2::Sha256::digest([42]));
        fs::write(&script, format!(r#"{functions}
$output = [IO.MemoryStream]::new()
$entry = [PSCustomObject]@{{ Length = 4 }}
$entry | Add-Member -MemberType ScriptMethod -Name Open -Value {{ [IO.MemoryStream]::new([byte[]]@(1,2,3,4)) }}
$limited = $false
try {{ $null = Copy-LimitedEntry $entry $output 3 }} catch {{ $limited = $_.ToString() -match 'size limit' }}
if (!$limited -or $output.Length -ne 0) {{ throw 'Oversized chunk was written' }}

$source = Join-Path $Extracted 'source.exe'
$staged = Join-Path $Extracted 'staged.exe'
[IO.File]::WriteAllBytes($source, [byte[]]@(42))
$digest = '{digest}'
Copy-VerifiedFile $source $staged $digest
if ([IO.File]::ReadAllBytes($staged)[0] -ne 42) {{ throw 'Verified byte was not copied' }}
[IO.File]::Delete($staged)
[IO.File]::WriteAllBytes($source, [byte[]]@(43))
$rejected = $false
try {{ Copy-VerifiedFile $source $staged $digest }} catch {{ $rejected = $_.ToString() -match 'SHA-256 mismatch' }}
if (!$rejected -or [IO.File]::Exists($staged)) {{ throw 'Modified source was staged' }}
"#)).unwrap();
        let result = powershell(&script)
            .unwrap()
            .arg("-Extracted")
            .arg(work.path())
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
    }

    #[test]
    fn portable_install_rolls_back_nonzero_short_exit_and_logs_failure() {
        let work = tempfile::tempdir().unwrap();
        let script_dir = work.path().join("script");
        let extracted = script_dir.join("extracted");
        let target = work.path().join("repkg-gui.exe");
        let license = work.path().join("LICENSE");
        fs::create_dir_all(&extracted).unwrap();
        fs::write(&target, b"old app").unwrap();
        fs::write(&license, b"old license").unwrap();
        fs::write(extracted.join("repkg-gui.exe"), b"new app").unwrap();
        fs::write(extracted.join("LICENSE"), b"new license").unwrap();
        let script = script_dir.join("portable-update.ps1");
        let mocked = r#"
function Start-Process([string]$FilePath, [string]$WorkingDirectory, [switch]$PassThru) {
    if (!$PassThru) { return }
    if ([IO.File]::ReadAllText($FilePath) -ne 'new app') { throw 'New executable was not installed' }
    $child = [PSCustomObject]@{ ExitCode = 23 }
    $child | Add-Member ScriptMethod WaitForExit {
        if ($args[0] -ne 2000) { throw 'Unexpected observation window' }
        return $true
    }
    $child | Add-Member ScriptMethod Dispose {}
    return $child
}
# Entry point"#;
        fs::write(&script, SCRIPT.replace("# Entry point", mocked)).unwrap();
        let output = powershell(&script)
            .unwrap()
            .arg("-ParentPid")
            .arg("2147483647")
            .arg("-Extracted")
            .arg(extracted)
            .arg("-TargetExe")
            .arg(&target)
            .arg("-ExeSha256")
            .arg(format!("{:x}", sha2::Sha256::digest(b"new app")))
            .arg("-LicenseSha256")
            .arg(format!("{:x}", sha2::Sha256::digest(b"new license")))
            .output()
            .unwrap();
        assert!(!output.status.success());
        assert_eq!(fs::read(target).unwrap(), b"old app");
        assert_eq!(fs::read(license).unwrap(), b"old license");
        let log = fs::read_to_string(script_dir.join("error.log")).unwrap();
        assert!(
            log.contains("Updated application exited with code 23"),
            "{log}"
        );
    }

    #[test]
    fn portable_paths_reject_junctions_and_their_children() {
        let work = tempfile::tempdir().unwrap();
        let script = work.path().join("test.ps1");
        let functions = SCRIPT.split("# Entry point").next().unwrap();
        fs::write(
            &script,
            format!(
                r#"{functions}
$real = Join-Path $Extracted 'real'
$link = Join-Path $Extracted 'link'
$null = [IO.Directory]::CreateDirectory($real)
$null = New-Item -ItemType Junction -Path $link -Target $real
foreach ($path in @($link, (Join-Path $link 'missing.exe'))) {{
    $rejected = $false
    try {{ Assert-SafePath $path }} catch {{ $rejected = $_.ToString() -match 'Reparse point' }}
    if (!$rejected) {{ throw "Accepted unsafe path: $path" }}
}}
"#
            ),
        )
        .unwrap();
        let result = powershell(&script)
            .unwrap()
            .arg("-Extracted")
            .arg(work.path())
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
        let link = work.path().join("link");
        assert_eq!(reject_reparse(&link).unwrap_err(), INVALID);
        assert_eq!(
            reject_reparse(&link.join("missing.exe")).unwrap_err(),
            INVALID
        );
        fs::remove_dir(link).unwrap();
    }

    #[test]
    fn portable_extractor_writes_valid_release_entries_and_rejects_unsafe_archives() {
        let work = tempfile::tempdir().unwrap();
        let script = work.path().join("portable-update.ps1");
        fs::write(&script, SCRIPT).unwrap();
        let fixture = work.path().join("create-fixtures.ps1");
        fs::write(
            &fixture,
            r#"
param([string]$Extracted)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($name in @('valid', 'invalid', 'entry-limit')) {
    $zip = [IO.Compression.ZipFile]::Open((Join-Path $Extracted "$name.zip"), 'Create')
    try {
        if ($name -eq 'entry-limit') {
            for ($i = 0; $i -lt 33; $i++) { $null = $zip.CreateEntry("file-$i") }
        } else {
            $entry = if ($name -eq 'valid') { 'repkg-gui.exe' } else { '../outside.txt' }
            $stream = $zip.CreateEntry($entry).Open()
            try { $stream.WriteByte(42) } finally { $stream.Dispose() }
        }
    } finally { $zip.Dispose() }
}
"#,
        )
        .unwrap();
        let result = powershell(&fixture)
            .unwrap()
            .arg("-Extracted")
            .arg(work.path())
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
        for (archive, success) in [
            ("valid.zip", true),
            ("invalid.zip", false),
            ("entry-limit.zip", false),
        ] {
            let extracted = work.path().join(format!("extracted-{archive}"));
            fs::create_dir(&extracted).unwrap();
            let result = powershell(&script)
                .unwrap()
                .arg("-Archive")
                .arg(work.path().join(archive))
                .arg("-Extracted")
                .arg(&extracted)
                .output()
                .unwrap();
            assert_eq!(
                result.status.success(),
                success,
                "{}",
                String::from_utf8_lossy(&result.stderr)
            );
            if success {
                assert_eq!(fs::read(extracted.join("repkg-gui.exe")).unwrap(), [42]);
            } else {
                assert!(
                    !extracted.exists(),
                    "failed extraction left temporary files"
                );
            }
        }
        assert!(!work.path().join("outside.txt").exists());
    }
}
