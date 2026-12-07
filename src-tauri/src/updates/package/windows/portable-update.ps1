param(
    [string]$Archive,
    [int]$ParentPid,
    [string]$TargetExe,
    [string]$ExeSha256,
    [string]$LicenseSha256,
    [string]$NoticesSha256,
    [Parameter(Mandatory = $true)][string]$Extracted
)
$ErrorActionPreference = 'Stop'

function Get-SafeEntryPath([string]$Root, [string]$Name) {
    $relative = $Name.Replace('\', '/')
    if ($relative.EndsWith('/')) { $relative = $relative.Substring(0, $relative.Length - 1) }
    foreach ($segment in $relative.Split('/')) {
        if ($segment -eq '' -or $segment -eq '.' -or $segment -eq '..' -or
            $segment.EndsWith('.') -or $segment.EndsWith(' ') -or
            $segment.IndexOfAny([IO.Path]::GetInvalidFileNameChars()) -ge 0 -or
            $segment -match '^(CON|PRN|AUX|NUL|COM[1-9\u00B9\u00B2\u00B3]|LPT[1-9\u00B9\u00B2\u00B3])(\.|$)') {
            throw "Invalid archive entry"
        }
    }
    $prefix = [IO.Path]::GetFullPath($Root).TrimEnd('\') + '\'
    $destination = [IO.Path]::GetFullPath([IO.Path]::Combine($prefix, $relative))
    if (!$destination.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Archive entry escapes extraction directory"
    }
    return $destination
}

function Assert-SafePath([string]$Path) {
    $ancestors = [Collections.Generic.List[string]]::new()
    $current = [IO.Path]::GetFullPath($Path)
    while ($current) {
        $ancestors.Add($current)
        $parent = [IO.Directory]::GetParent($current)
        $current = if ($parent) { $parent.FullName }
    }
    for ($i = $ancestors.Count - 1; $i -ge 0; $i--) {
        try {
            $attributes = [IO.File]::GetAttributes($ancestors[$i])
        } catch {
            $cause = $_.Exception.GetBaseException()
            if ($cause -is [IO.FileNotFoundException] -or $cause -is [IO.DirectoryNotFoundException]) { continue }
            throw
        }
        if ($attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Reparse point in update path: $($ancestors[$i])"
        }
    }
}

function Copy-LimitedEntry($Entry, $Output, [long]$Remaining) {
    $inputStream = $Entry.Open()
    try {
        $buffer = [byte[]]::new(65536)
        $written = 0L
        while (($count = $inputStream.Read($buffer, 0, $buffer.Length)) -ne 0) {
            if ($count -gt ($Remaining - $written) -or $count -gt ($Entry.Length - $written)) {
                throw 'Archive exceeds extraction size limit or declared entry size'
            }
            $Output.Write($buffer, 0, $count)
            $written += $count
        }
        if ($written -ne $Entry.Length) { throw 'Archive entry size does not match' }
        return $written
    } finally {
        $inputStream.Dispose()
    }
}

function Expand-UpdateArchive {
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    Assert-SafePath $Archive
    Assert-SafePath $Extracted
    $limit = 128MB
    $total = 0L
    $zip = [IO.Compression.ZipFile]::OpenRead($Archive)
    try {
        if ($zip.Entries.Count -gt 32) { throw 'Archive contains more than 32 entries' }
        foreach ($entry in $zip.Entries) {
            $destination = Get-SafeEntryPath $Extracted $entry.FullName
            Assert-SafePath $destination
            $mode = ($entry.ExternalAttributes -shr 16) -band 0xf000
            if (($entry.ExternalAttributes -band 0x400) -ne 0) { throw 'Invalid archive entry type' }
            $remaining = $limit - $total
            if ($entry.Length -gt $remaining) { throw 'Archive exceeds extraction size limit' }
            if ($entry.FullName.EndsWith('/') -or $entry.FullName.EndsWith('\')) {
                if ($entry.Length -ne 0 -or $mode -notin 0, 0x4000) { throw 'Invalid archive directory' }
                $null = Copy-LimitedEntry $entry ([IO.Stream]::Null) 0
                $null = [IO.Directory]::CreateDirectory($destination)
            } else {
                if ($mode -notin 0, 0x8000) { throw 'Invalid archive file type' }
                $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($destination))
                Assert-SafePath $destination
                $output = [IO.File]::Open($destination, 'CreateNew', 'Write', 'None')
                try {
                    $total += Copy-LimitedEntry $entry $output $remaining
                } finally {
                    $output.Dispose()
                }
            }
        }
    } finally {
        $zip.Dispose()
    }
}

function Copy-VerifiedFile([string]$Source, [string]$Staged, [string]$Expected) {
    Assert-SafePath $Source
    Assert-SafePath $Staged
    $inputStream = [IO.File]::Open($Source, 'Open', 'Read', 'Read')
    try {
        $sha = [Security.Cryptography.SHA256]::Create()
        try {
            $actual = [BitConverter]::ToString($sha.ComputeHash($inputStream)).Replace('-', '')
            if ($Expected -notmatch '^[0-9a-f]{64}$' -or $actual -ne $Expected) {
                throw "SHA-256 mismatch: $Source"
            }
        } finally {
            $sha.Dispose()
        }
        $inputStream.Position = 0
        $output = [IO.File]::Open($Staged, 'CreateNew', 'Write', 'None')
        try { $inputStream.CopyTo($output) } finally { $output.Dispose() }
    } finally {
        $inputStream.Dispose()
    }
}

function Install-PortableUpdate {
    $directory = [IO.Path]::GetDirectoryName($TargetExe)
    $normalized = [IO.Path]::GetFullPath($directory).TrimEnd('\').ToLowerInvariant()
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $dirHash = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($normalized))).Replace('-', '')
    } finally {
        $sha.Dispose()
    }
    $mutex = [System.Threading.Mutex]::new($false, "Local\RePKG-GUI-PortableUpdate-$dirHash")
    $acquired = $false
    try {
        try {
            $acquired = $mutex.WaitOne(0)
        } catch [System.Threading.AbandonedMutexException] {
            $acquired = $true
        }
        if (!$acquired) { throw 'Another portable update is running in this directory' }
        Wait-ForPortableParent
        Replace-PortableFiles $directory
    } finally {
        try {
            if ($acquired) { $mutex.ReleaseMutex() }
        } finally {
            $mutex.Dispose()
        }
    }
}

function Wait-ForPortableParent {
    Assert-SafePath $TargetExe
    $parent = Get-Process -Id $ParentPid -ErrorAction SilentlyContinue
    if ($parent) {
        try {
            if (!$parent.HasExited) {
                $processPath = $parent.MainModule.FileName
                if (!$processPath -or ![string]::Equals([IO.Path]::GetFullPath($processPath),
                        [IO.Path]::GetFullPath($TargetExe), [StringComparison]::OrdinalIgnoreCase)) {
                    throw 'Application PID does not match the executable path'
                }
                if (!$parent.WaitForExit(30000)) { throw 'Application did not exit within 30 seconds' }
            }
        } finally {
            $parent.Dispose()
        }
    }
}

function Replace-PortableFiles([string]$directory) {
    $changes = [Collections.Generic.List[object]]::new()
    $exeReplaced = $false
    $expected = @{
        'repkg-gui.exe' = $ExeSha256
        'LICENSE' = $LicenseSha256
        'THIRD-PARTY-NOTICES.txt' = $NoticesSha256
    }
    try {
        if (!$ExeSha256) { throw 'Missing executable SHA-256' }
        foreach ($name in @('repkg-gui.exe', 'LICENSE', 'THIRD-PARTY-NOTICES.txt')) {
            $source = Join-Path $Extracted $name
            $target = if ($name -eq 'repkg-gui.exe') { $TargetExe } else { Join-Path $directory $name }
            Assert-SafePath $source
            Assert-SafePath $target
            if (!$expected[$name]) { continue }
            $nonce = [Guid]::NewGuid().ToString('N')
            $change = @{ Target = $target; Staged = "$target.$nonce.new"; Backup = "$target.$nonce.bak"; Replaced = $false }
            $changes.Add($change)
            Copy-VerifiedFile $source $change.Staged $expected[$name]
        }
        foreach ($change in $changes) {
            Assert-SafePath $change.Target
            Assert-SafePath $change.Staged
            Assert-SafePath $change.Backup
            if ([IO.File]::Exists($change.Target)) {
                [IO.File]::Replace($change.Staged, $change.Target, $change.Backup)
            } else {
                [IO.File]::Move($change.Staged, $change.Target)
            }
            $change.Replaced = $true
            if ($change.Target -eq $TargetExe) { $exeReplaced = $true }
        }
        Assert-SafePath $TargetExe
        $child = Start-Process -FilePath $TargetExe -WorkingDirectory $directory -PassThru
        try {
            if ($child.WaitForExit(2000) -and $child.ExitCode -ne 0) {
                throw "Updated application exited with code $($child.ExitCode)"
            }
        } finally {
            $child.Dispose()
        }
    } catch {
        $failure = $_
        $restored = $false
        for ($i = $changes.Count - 1; $i -ge 0; $i--) {
            $change = $changes[$i]
            try {
                Assert-SafePath $change.Backup
                Assert-SafePath $change.Target
                if ([IO.File]::Exists($change.Backup)) {
                    [IO.File]::Replace($change.Backup, $change.Target, [NullString]::Value)
                    if ($change.Target -eq $TargetExe) { $restored = $true }
                } elseif ($change.Replaced) {
                    [IO.File]::Delete($change.Target)
                }
            } catch {
                $failure = "$failure`r`nCould not restore $($change.Target). Backup: $($change.Backup). $_"
            }
        }
        if ((!$exeReplaced -or $restored) -and [IO.File]::Exists($TargetExe)) {
            try {
                Assert-SafePath $TargetExe
                Start-Process -FilePath $TargetExe -WorkingDirectory $directory
            } catch {
                $failure = "$failure`r`nCould not restart application: $_"
            }
        }
        throw $failure
    } finally {
        foreach ($change in $changes) {
            try {
                Assert-SafePath $change.Staged
                [IO.File]::Delete($change.Staged)
            } catch { Write-Warning "Could not remove $($change.Staged): $_" }
        }
    }
    foreach ($change in $changes) {
        Assert-SafePath $change.Backup
        [IO.File]::Delete($change.Backup)
    }
}

function Remove-UpdateDirectory([string]$Path) {
    Assert-SafePath $Path
    foreach ($item in Get-ChildItem -LiteralPath $Path -Force) {
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Reparse point in update directory: $($item.FullName)"
        }
        if ($item.PSIsContainer) { Remove-UpdateDirectory $item.FullName }
        else { [IO.File]::Delete($item.FullName) }
    }
    [IO.Directory]::Delete($Path)
}

# Entry point
Assert-SafePath $PSCommandPath
Assert-SafePath $Extracted
if ($Archive) {
    try {
        Expand-UpdateArchive
    } catch {
        $failure = $_
        Remove-UpdateDirectory $Extracted
        throw $failure
    }
} else {
    try {
        Install-PortableUpdate
        Remove-UpdateDirectory $PSScriptRoot
    } catch {
        $log = Join-Path $PSScriptRoot 'error.log'
        Assert-SafePath $log
        $stream = [IO.File]::Open($log, 'CreateNew', 'Write', 'Read')
        $writer = [IO.StreamWriter]::new($stream)
        try { $writer.WriteLine($_.ToString()) } finally { $writer.Dispose() }
        throw
    }
}
