param(
    [string]$SdkRoot = 'E:\dev\Android\Sdk',
    [string]$NdkVersion = '27.2.12479018',
    [string]$Jdk21Home = 'E:\dev\Android\jdk-21',
    [ValidateSet('debug', 'release')]
    [string]$Variant = 'debug'
)

$ErrorActionPreference = 'Stop'

$androidRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$rustJniDir = Join-Path $androidRoot 'rust-jni'
$jniLibsDir = Join-Path $androidRoot 'app\src\main\jniLibs'

$ndkPath = Join-Path $SdkRoot "ndk\$NdkVersion"
if (-not (Test-Path -LiteralPath $ndkPath -PathType Container)) {
    throw "Android NDK $NdkVersion not found under $SdkRoot\ndk"
}
if (-not (Test-Path (Join-Path $Jdk21Home 'bin\java.exe'))) {
    throw "JDK 21 not found at $Jdk21Home"
}

$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_NDK_HOME = $ndkPath
$env:JAVA_HOME = $Jdk21Home
$env:PATH = "$Jdk21Home\bin;$env:PATH"
Remove-Item Env:C_INCLUDE_PATH -ErrorAction SilentlyContinue
Remove-Item Env:CPLUS_INCLUDE_PATH -ErrorAction SilentlyContinue

Write-Host "Building arm64-v8a librepkg_android.so..." -ForegroundColor Cyan
Push-Location $rustJniDir
try {
    cargo ndk -t arm64-v8a -P 31 -o $jniLibsDir build --release --locked
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}

# repkg-core is statically linked via rlib into librepkg_android.so; drop unused cdylib artifact
Remove-Item (Join-Path $jniLibsDir 'arm64-v8a\librepkg_core.so') -Force -ErrorAction SilentlyContinue

$gradleTasks = if ($Variant -eq 'release') {
    @('testReleaseUnitTest', 'assembleRelease')
} else {
    @('testDebugUnitTest', 'assembleDebug')
}

Write-Host "Running Gradle tasks: $($gradleTasks -join ' ')..." -ForegroundColor Cyan
Push-Location $androidRoot
try {
    & .\gradlew.bat "-PrepkgNdkVersion=$NdkVersion" @gradleTasks
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}
