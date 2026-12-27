param(
    [Parameter(Mandatory = $true)]
    [string]$Token,
    [switch]$OpenPairing,
    [switch]$ForcePairing,
    [string]$DeviceSerial = ""
)

$ErrorActionPreference = "Stop"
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
    throw "adb.exe not found."
}

function Quote-ShArg([string]$Value) {
    return "'" + ($Value -replace "'", "'\\''") + "'"
}

$adb = Resolve-Adb
$adbArgs = @()
if ($DeviceSerial) { $adbArgs += @("-s", $DeviceSerial) }

Write-Host "==> Registering SDK token on $appId..."
& $adb @adbArgs shell am broadcast -n "$appId/io.echomuse.app.service.AdminCommandReceiver" -a "$appId.ACTION_SET_TOKEN" --es token (Quote-ShArg $Token)
if ($LASTEXITCODE -ne 0) { throw "ADB broadcast failed (ACTION_SET_TOKEN)" }

if ($OpenPairing -or $ForcePairing) {
    Write-Host "==> Opening BLE pairing window (10 min)..."
    $forceFlag = if ($ForcePairing) { "true" } else { "false" }
    & $adb @adbArgs shell am broadcast -n "$appId/io.echomuse.app.service.AdminCommandReceiver" -a "$appId.ACTION_START_PAIRING" --ez force $forceFlag
    if ($LASTEXITCODE -ne 0) { throw "ADB broadcast failed (ACTION_START_PAIRING)" }
}
