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
    $wingetPkg = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages\Google.PlatformTools*" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($wingetPkg) {
        $fallback += (Join-Path $wingetPkg.FullName "platform-tools\adb.exe")
    }
    foreach ($f in $fallback) {
        if (Test-Path $f) { return $f }
    }
    throw "adb.exe not found in PATH, WinGet, or Android SDK."
}

function Invoke-Adb {
    param([string[]]$Arguments, [switch]$Capture)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        if ($Capture) {
            $out = & $adb @adbArgs @Arguments 2>&1
            $code = $LASTEXITCODE
            return [pscustomobject]@{ ExitCode = $code; Output = ($out -join "`n").Trim() }
        } else {
            & $adb @adbArgs @Arguments
            return $LASTEXITCODE
        }
    } finally {
        $ErrorActionPreference = $prev
    }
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
if ((Invoke-Adb @("install", "-r", "-g", $apk)) -ne 0) { throw "adb install failed." }

Write-Host "==> Granting overlay, system settings, and media notification listener permissions..."
[void](Invoke-Adb @("shell", "appops", "set", $appId, "SYSTEM_ALERT_WINDOW", "allow"))
[void](Invoke-Adb @("shell", "appops", "set", $appId, "WRITE_SETTINGS", "allow"))
[void](Invoke-Adb @("shell", "cmd", "notification", "allow_listener", "$appId/io.echomuse.app.service.MediaAccessService"))

if ($PushKeylayout) {
    $devRes = Invoke-Adb @("shell", "getprop", "ro.product.device") -Capture
    $device = $devRes.Output
    Write-Host "==> Detected device: $device"
    if ($device -eq "checkers" -or $device -eq "cronos") {
        $klSrc = if ($device -eq "checkers") {
            Join-Path $PSScriptRoot "gpio-privacy-button.kl"
        } else {
            Join-Path $PSScriptRoot "keylayout\gpio-privacy-button.kl"
        }
        $klDst = if ($device -eq "checkers") {
            "/system/usr/keylayout/gating.kl"
        } else {
            "/system/usr/keylayout/gpio-privacy-button.kl"
        }
        [void](Invoke-Adb @("root"))
        Start-Sleep -Seconds 2
        [void](Invoke-Adb @("wait-for-device"))
        [void](Invoke-Adb @("remount"))
        if ((Invoke-Adb @("push", $klSrc, $klDst)) -ne 0) { throw "Failed to push keylayout to $klDst" }
        [void](Invoke-Adb @("shell", "chmod", "644", $klDst))
        Write-Host "==> Keylayout pushed ($klDst). Reboot device to apply."
    } else {
        Write-Host "==> Skipping Echo Show keylayout on device '$device'."
    }
}

Write-Host "==> Launching EchoMuse..."
[void](Invoke-Adb @("shell", "am", "start", "-n", "$appId/io.echomuse.app.ui.MainActivity"))
Write-Host "==> Done! Check RAM with: adb shell dumpsys meminfo $appId"
