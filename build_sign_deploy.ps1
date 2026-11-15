$ErrorActionPreference = "Stop"

$KeystorePropsPath = "keystore.properties"
$props = @{}

if (Test-Path $KeystorePropsPath) {
    Get-Content $KeystorePropsPath | ForEach-Object {
        if ($_ -match '^\s*([^#][^=]*?)\s*=\s*(.*)\s*$') {
            $props[$Matches[1].Trim()] = $Matches[2].Trim()
        }
    }
}

$KeystoreFile = if ($props["storeFile"]) { $props["storeFile"] } elseif ($env:KEYSTORE_FILE) { $env:KEYSTORE_FILE } else { "mojecesta-release.jks" }
$Alias = if ($props["keyAlias"]) { $props["keyAlias"] } elseif ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { "mojecesta_key" }
$StorePass = if ($props["storePassword"]) { $props["storePassword"] } else { $env:KEYSTORE_PASSWORD }
$KeyPass = if ($props["keyPassword"]) { $props["keyPassword"] } else { $env:KEY_PASSWORD }

if (-not $StorePass) {
    $secStore = Read-Host "Zadej heslo pro keystore (storePassword)" -AsSecureString
    $StorePass = [System.Net.NetworkCredential]::new("", $secStore).Password
}
if (-not $KeyPass) {
    $secKey = Read-Host "Zadej heslo pro podpisový klíč (keyPassword, prázdné = stejné jako storePassword)" -AsSecureString
    $KeyPass = [System.Net.NetworkCredential]::new("", $secKey).Password
    if (-not $KeyPass) { $KeyPass = $StorePass }
}

if (-not $StorePass -or -not $KeyPass) {
    throw "Chybí storePassword nebo keyPassword. Nastav keystore.properties (gitignored) nebo proměnné prostředí KEYSTORE_PASSWORD a KEY_PASSWORD."
}

Write-Host "1. Kontrola a generování digitálního podpisového klíče (keytool)..." -ForegroundColor Cyan
if (-not (Test-Path $KeystoreFile)) {
    keytool -genkeypair -v `
        -keystore $KeystoreFile `
        -alias $Alias `
        -keyalg RSA `
        -keysize 2048 `
        -validity 10000 `
        -storepass $StorePass `
        -keypass $KeyPass `
        -dname "CN=Moje Cesta, OU=Mobile, O=FunFactor, L=Kromeriz, C=CZ"
}

if (-not (Test-Path $KeystorePropsPath)) {
    @"
storeFile=$KeystoreFile
storePassword=$StorePass
keyAlias=$Alias
keyPassword=$KeyPass
"@ | Set-Content -Path $KeystorePropsPath -Encoding UTF8
}

Write-Host "2. Kompilace podepsaného Release APK přes Gradle..." -ForegroundColor Cyan
if (Test-Path ".\gradlew.bat") {
    .\gradlew.bat assembleRelease
} else {
    gradle assembleRelease
}

$ApkPath = "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $ApkPath)) {
    throw "Release APK nebylo nalezeno v $ApkPath"
}

Write-Host "3. Inicializace Git repozitáře a nahrání na GitHub (Moje-cesta)..." -ForegroundColor Cyan
if (-not (Test-Path ".git")) {
    git init
    git branch -M main
}
git add .
git commit -m "Release v1.0.0 - Moje cesta"

gh repo create Moje-cesta --public --source=. --remote=origin --push
gh release create v1.0.0 $ApkPath --title "Moje cesta v1.0.0" --notes "Podepsaný release balíček aplikace Moje cesta."

Write-Host "4. Instalace a spuštění na připojeném Android zařízení přes ADB..." -ForegroundColor Cyan
adb devices
adb install -r $ApkPath
adb shell monkey -p com.mojecesta.app -c android.intent.category.LAUNCHER 1

Write-Host "Hotovo! Aplikace Moje cesta je podepsaná, na GitHubu a spuštěná v telefonu." -ForegroundColor Green
