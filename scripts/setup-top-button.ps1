<#
.SYNOPSIS
    Installs (or reverts) the Echo Show 5 top privacy button keylayout (KEY_POWER -> F12)
    so short press puts EchoMuse to sleep while long press keeps native hardware mic mute.
.EXAMPLE
    .\scripts\setup-top-button.ps1
    .\scripts\setup-top-button.ps1 -Revert
#>
param(
    [string]$Serial = "",
    [switch]$Revert
)

$ErrorActionPreference = "Stop"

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

$adb = Resolve-Adb
$adbArgs = if ($Serial) { @("-s", $Serial) } else { @() }

function Invoke-Adb {
    param([string[]]$Arguments, [switch]$Capture)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        if ($Capture) {
            $out = & $adb @adbArgs @Arguments 2>&1
            return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = ($out -join "`n").Trim() }
        } else {
            & $adb @adbArgs @Arguments
            return $LASTEXITCODE
        }
    } finally {
        $ErrorActionPreference = $prev
    }
}

Write-Host "Checking ADB device..."
$state = Invoke-Adb @("get-state") -Capture
if ($state.ExitCode -ne 0) { throw "ADB device not ready: $($state.Output)" }

$device = (Invoke-Adb @("shell", "getprop", "ro.product.device") -Capture).Output
Write-Host "Detected device: $device"
if ($device -eq "checkers") {
    $klSrc = Join-Path $PSScriptRoot "gpio-privacy-button.kl"
    $targetPath = "/system/usr/keylayout/gating.kl"
} elseif ($device -eq "cronos") {
    $klSrc = Join-Path $PSScriptRoot "keylayout\gpio-privacy-button.kl"
    $targetPath = "/system/usr/keylayout/gpio-privacy-button.kl"
} else {
    throw "Unsupported Echo Show device '$device' (expected 'checkers' Gen 1 or 'cronos' Gen 2)."
}

Write-Host "Restarting adbd as root and remounting /system..."
[void](Invoke-Adb @("root"))
Start-Sleep -Seconds 2
[void](Invoke-Adb @("wait-for-device"))
if ((Invoke-Adb @("remount")) -ne 0) { throw "adb remount failed." }

if ($Revert) {
    Write-Host "Removing $targetPath..."
    [void](Invoke-Adb @("shell", "rm", "-f", $targetPath))
    Write-Host "Reverted. Reboot the Echo Show 5 for the default KEY_POWER mapping to take effect:"
    Write-Host "  adb reboot"
} else {
    Write-Host "Pushing $klSrc -> $targetPath..."
    if ((Invoke-Adb @("push", $klSrc, $targetPath)) -ne 0) { throw "adb push failed." }
    [void](Invoke-Adb @("shell", "chmod", "644", $targetPath))
    Write-Host "Installed for $device ($targetPath)! Reboot the Echo Show 5 to activate:"
    Write-Host "  adb reboot"
}
