param(
    [string]$BundleKeyFile = $env:BUNDLE_KEY_FILE,
    [string]$OutputApk = $env:OUTPUT_APK
)

$ErrorActionPreference = "Stop"

$Root = $PSScriptRoot
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$BuildTools = Join-Path $Sdk "build-tools\36.1.0"
$AndroidJar = Join-Path $Sdk "platforms\android-34\android.jar"

$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$ZipAlign = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"

$BuildDir = Join-Path $Root "build"
$GenDir = Join-Path $BuildDir "gen"
$ClassesDir = Join-Path $BuildDir "classes"
$ResZip = Join-Path $BuildDir "res.zip"
$UnalignedApk = Join-Path $BuildDir "unaligned.apk"
$AlignedApk = Join-Path $BuildDir "aligned.apk"
$FinalApk = if ($OutputApk) { $OutputApk } else { Join-Path $BuildDir "EtherReceiver.apk" }

if (Test-Path $BuildDir) {
    Remove-Item -Recurse -Force $BuildDir
}
New-Item -ItemType Directory -Force -Path $GenDir, $ClassesDir | Out-Null

$LinkArgs = @(
    "link", "-o", $UnalignedApk,
    "-I", $AndroidJar,
    "--manifest", (Join-Path $Root "AndroidManifest.xml"),
    "--java", $GenDir,
    "--min-sdk-version", "14",
    "--target-sdk-version", "34",
    "--auto-add-overlay"
)

if ($BundleKeyFile) {
    if (-not (Test-Path $BundleKeyFile)) {
        throw "BundleKeyFile not found: $BundleKeyFile"
    }
    $AssetsDir = Join-Path $BuildDir "assets"
    New-Item -ItemType Directory -Force -Path $AssetsDir | Out-Null
    Copy-Item -Path $BundleKeyFile -Destination (Join-Path $AssetsDir "default_rsa.pem") -Force
    $LinkArgs += @("-A", $AssetsDir)
    Write-Host "Variant: BUNDLED (embedding assets/default_rsa.pem)"
} else {
    Write-Host "Variant: FOSS (no embedded key, BYOK mode)"
}

$LinkArgs += $ResZip

Write-Host "[1/6] Compiling resources with aapt2..."
& $Aapt2 compile --dir (Join-Path $Root "res") -o $ResZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] Linking resources and manifest with aapt2..."
& $Aapt2 @LinkArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] Compiling Java sources (release 8)..."
$JavaFiles = Get-ChildItem -Recurse -Path (Join-Path $Root "src"), $GenDir -Filter "*.java" | ForEach-Object { $_.FullName }
& javac --release 8 -encoding UTF-8 -cp $AndroidJar -d $ClassesDir $JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] Dexing with d8 (min-api 14)..."
$ClassFiles = Get-ChildItem -Recurse -Path $ClassesDir -Filter "*.class" | ForEach-Object { $_.FullName }
& $D8 --min-api 14 --lib $AndroidJar --output $BuildDir $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] Adding classes.dex and aligning APK..."
Push-Location $BuildDir
& jar uf $UnalignedApk "classes.dex"
if ($LASTEXITCODE -ne 0) { Pop-Location; throw "jar uf failed" }
Pop-Location

& $ZipAlign -f -p 4 $UnalignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if ($env:KEYSTORE_PATH) {
    $Keystore = $env:KEYSTORE_PATH
    $KeyAlias = if ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { throw "KEY_ALIAS is required with KEYSTORE_PATH" }
    $StorePass = if ($env:KEYSTORE_PASS) { $env:KEYSTORE_PASS } else { throw "KEYSTORE_PASS is required with KEYSTORE_PATH" }
    $KeyPass = if ($env:KEY_PASS) { $env:KEY_PASS } else { $StorePass }
    Write-Host "[6/6] Signing APK with release keystore..."
} else {
    $Keystore = Join-Path $Root "debug.keystore"
    $KeyAlias = "androiddebugkey"
    $StorePass = "android"
    $KeyPass = "android"
    if (-not (Test-Path $Keystore)) {
        Write-Host "Generating debug.keystore..."
        & keytool -genkeypair -v `
            -keystore $Keystore `
            -alias $KeyAlias `
            -keyalg RSA -keysize 2048 -validity 10000 `
            -storepass $StorePass -keypass $KeyPass `
            -dname "CN=Android Debug,O=Android,C=US"
        if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
    }
    Write-Host "[6/6] Signing APK with debug.keystore (v1+v2 for API 14+)..."
}

$OutParent = Split-Path -Parent $FinalApk
if ($OutParent -and -not (Test-Path $OutParent)) {
    New-Item -ItemType Directory -Force -Path $OutParent | Out-Null
}

& $ApkSigner sign `
    --ks $Keystore `
    --ks-key-alias $KeyAlias `
    --ks-pass "pass:$StorePass" `
    --key-pass "pass:$KeyPass" `
    --v1-signing-enabled true `
    --v2-signing-enabled true `
    --out $FinalApk `
    $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& $ApkSigner verify --print-certs $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$Info = Get-Item $FinalApk
Write-Host ("SUCCESS: " + $FinalApk + " (" + $Info.Length + " bytes)")
