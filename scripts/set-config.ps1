param(
    [string]$DeviceSerial = "",
    [string]$MuseToken = "",
    [switch]$OpenPairing,
    [string]$HaUrl = "",
    [string]$HaToken = "",
    [string]$HaWeather = "",
    [string]$HaMedia = "",
    [string]$HaQuick = "",
    [Nullable[bool]]$HaActions = $null,
    [Nullable[bool]]$HaEvents = $null,
    [string]$MetersKey = "",
    [Nullable[int]]$MicGainDb = $null,
    [switch]$Interactive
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

$adb = Resolve-Adb
$adbArgs = @()
if ($DeviceSerial) { $adbArgs += @("-s", $DeviceSerial) }

if ($Interactive) {
    Write-Host "Deja en blanco cualquier campo que no quieras cambiar."
    if (-not $MuseToken) { $MuseToken = (Read-Host "Muse SDK Token (mgst_...)").Trim() }
    if (-not $HaUrl) { $HaUrl = (Read-Host "Home Assistant URL (ej. http://192.168.1.50:8123)").Trim() }
    if (-not $HaToken) { $HaToken = (Read-Host "Home Assistant Long-Lived Token").Trim() }
    if (-not $HaWeather) { $HaWeather = (Read-Host "Entidad Clima (opcional, Enter = autodetectar)").Trim() }
    if (-not $HaMedia) { $HaMedia = (Read-Host "Entidad Media/Spotify (opcional, ej. media_player.spotify)").Trim() }
    if (-not $HaQuick) { $HaQuick = (Read-Host "Entidades rápidas coma (opcional, Enter = autodetectar luces/switches)").Trim() }
    if ($null -eq $HaActions -and $HaUrl) {
        $ans = (Read-Host "¿Permitir que Muse controle Home Assistant? (s/N)").Trim().ToLower()
        $HaActions = ($ans -eq "s" -or $ans -eq "y")
    }
    if ($null -eq $HaEvents -and $HaUrl) {
        $ans = (Read-Host "¿Activar WebSocket en tiempo real de HA? (S/n)").Trim().ToLower()
        $HaEvents = ($ans -ne "n")
    }
    if (-not $MetersKey) { $MetersKey = (Read-Host "Clave Bearer para :8181/meters (opcional)").Trim() }
}

if ($MuseToken) {
    Write-Host "==> Registrando Muse SDK Token..."
    & $adb @adbArgs shell am broadcast -n "$appId/io.echomuse.app.service.AdminCommandReceiver" `
        -a "$appId.ACTION_SET_TOKEN" --es token $MuseToken
}

$cfgArgs = @("shell", "am", "broadcast", "-n", "$appId/io.echomuse.app.service.AdminCommandReceiver", "-a", "$appId.ACTION_CONFIG_INTEGRATIONS")
$hasAnyCfg = $false
if ($HaUrl) { $cfgArgs += @("--es", "ha_url", $HaUrl); $hasAnyCfg = $true }
if ($HaToken) { $cfgArgs += @("--es", "ha_token", $HaToken); $hasAnyCfg = $true }
if ($HaWeather) { $cfgArgs += @("--es", "ha_weather", $HaWeather); $hasAnyCfg = $true }
if ($HaMedia) { $cfgArgs += @("--es", "ha_media", $HaMedia); $hasAnyCfg = $true }
if ($HaQuick) { $cfgArgs += @("--es", "ha_quick", $HaQuick); $hasAnyCfg = $true }
if ($null -ne $HaActions) { $cfgArgs += @("--ez", "ha_actions", ($HaActions.ToString().ToLower())); $hasAnyCfg = $true }
if ($null -ne $HaEvents) { $cfgArgs += @("--ez", "ha_events", ($HaEvents.ToString().ToLower())); $hasAnyCfg = $true }
if ($MetersKey) { $cfgArgs += @("--es", "meters_key", $MetersKey); $hasAnyCfg = $true }
if ($null -ne $MicGainDb) { $cfgArgs += @("--ei", "mic_gain_db", $MicGainDb.ToString()); $hasAnyCfg = $true }

if ($hasAnyCfg) {
    Write-Host "==> Aplicando configuración de Home Assistant / Meters / Audio..."
    & $adb @adbArgs @cfgArgs
}

if ($OpenPairing) {
    Write-Host "==> Abriendo ventana BLE Pairing (10 min)..."
    & $adb @adbArgs shell am broadcast -n "$appId/io.echomuse.app.service.AdminCommandReceiver" `
        -a "$appId.ACTION_START_PAIRING"
}

Write-Host "==> Listo."
