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
$adbArgs = if ($Serial) { @("-s", $Serial) } else { @() }
$klSrc = Join-Path $PSScriptRoot "gpio-privacy-button.kl"
$targetPath = "/system/usr/keylayout/gating.kl"

Write-Host "Checking ADB device..."
& adb @adbArgs get-state | Out-Null

Write-Host "Restarting adbd as root and remounting /system..."
& adb @adbArgs root | Out-Null
Start-Sleep -Seconds 2
& adb @adbArgs wait-for-device
& adb @adbArgs remount | Out-Null

if ($Revert) {
    Write-Host "Removing $targetPath..."
    & adb @adbArgs shell "rm -f $targetPath"
    Write-Host "Reverted. Reboot the Echo Show 5 for the default KEY_POWER mapping to take effect:"
    Write-Host "  adb reboot"
} else {
    Write-Host "Pushing $klSrc -> $targetPath..."
    & adb @adbArgs push $klSrc $targetPath
    & adb @adbArgs shell "chmod 644 $targetPath"
    Write-Host "Installed! Reboot the Echo Show 5 to activate F12 Sleep/Mute:"
    Write-Host "  adb reboot"
}
