param(
    [ValidateSet("debug", "release")]
    [string]$Variant = "debug",
    [string]$DeviceSerial = "",
    [switch]$PushKeylayout
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$appId = "io.echomuse.app"

function Resolve-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $fallback = @(
        "C:\echo-unlock\platform-tools\adb.exe",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    )
    foreach ($f in $fallback) {
        if (Test-Path $f) { return $f }
    }
    throw "adb.exe not found in PATH or Android SDK."
}

$adb = Resolve-Adb
$adbArgs = @()
if ($DeviceSerial) { $adbArgs += @("-s", $DeviceSerial) }

Write-Host "==> Building EchoMuse ($Variant)..."
Push-Location $repoRoot
try {
    $task = if ($Variant -eq "release") { ":app:assembleRelease" } else { ":app:assembleDebug" }
    & .\gradlew.bat :app:testDebugUnitTest $task
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed." }
} finally {
    Pop-Location
}

$apk = if ($Variant -eq "release") {
    Join-Path $repoRoot "app\build\outputs\apk\release\app-release.apk"
} else {
    Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
}
if (-not (Test-Path $apk)) { throw "APK not found at $apk" }

Write-Host "==> Installing $apk on device..."
& $adb @adbArgs install -r -g $apk
if ($LASTEXITCODE -ne 0) { throw "adb install failed." }

Write-Host "==> Granting overlay, system settings, and media notification listener permissions..."
& $adb @adbArgs shell appops set $appId SYSTEM_ALERT_WINDOW allow
& $adb @adbArgs shell appops set $appId WRITE_SETTINGS allow
& $adb @adbArgs shell cmd notification allow_listener "$appId/io.echomuse.app.service.MediaAccessService"

if ($PushKeylayout) {
    $device = (& $adb @adbArgs shell getprop ro.product.device).Trim()
    Write-Host "==> Detected device: $device"
    if ($device -eq "cronos" -or $device -eq "checkers") {
        & $adb @adbArgs root
        Start-Sleep -Seconds 2
        & $adb @adbArgs remount
        $kl = Join-Path $PSScriptRoot "keylayout\gpio-privacy-button.kl"
        & $adb @adbArgs push $kl /system/usr/keylayout/gpio-privacy-button.kl
        & $adb @adbArgs shell chmod 644 /system/usr/keylayout/gpio-privacy-button.kl
        Write-Host "==> Keylayout pushed. Reboot device to apply."
    } else {
        Write-Host "==> Skipping Echo Show keylayout on device '$device'."
    }
}

Write-Host "==> Launching EchoMuse..."
& $adb @adbArgs shell am start -n "$appId/io.echomuse.app.ui.MainActivity"
Write-Host "==> Done! Check RAM with: adb shell dumpsys meminfo $appId"
