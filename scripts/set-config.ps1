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
            return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = ($out -join "`n").Trim() }
        } else {
            & $adb @adbArgs @Arguments
            return $LASTEXITCODE
        }
    } finally {
        $ErrorActionPreference = $prev
    }
}

function Quote-ShArg([string]$Value) {
    return "'" + ($Value -replace "'", "'\\''") + "'"
}

function Read-SecretPrompt([string]$Prompt) {
    $sec = Read-Host $Prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr).Trim()
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

$adb = Resolve-Adb
$adbArgs = @()
if ($DeviceSerial) { $adbArgs += @("-s", $DeviceSerial) }

if ($Interactive) {
    Write-Host "Deja en blanco cualquier campo que no quieras cambiar."
    if (-not $MuseToken) { $MuseToken = Read-SecretPrompt "Muse SDK Token (mgst_...)" }
    if (-not $HaUrl) { $HaUrl = (Read-Host "Home Assistant URL (ej. http://192.168.1.50:8123)").Trim() }
    if (-not $HaToken) { $HaToken = Read-SecretPrompt "Home Assistant Long-Lived Token" }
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
    if (-not $MetersKey) { $MetersKey = Read-SecretPrompt "Clave Bearer para :8181/meters (opcional)" }
}

if ($MuseToken) {
    Write-Host "==> Registrando Muse SDK Token..."
    $rc = Invoke-Adb @("shell", "am", "broadcast", "-n", "$appId/io.echomuse.app.service.AdminCommandReceiver", "-a", "$appId.ACTION_SET_TOKEN", "--es", "token", (Quote-ShArg $MuseToken))
    if ($rc -ne 0) { throw "ADB broadcast failed (ACTION_SET_TOKEN)" }
}

$cfgArgs = @("shell", "am", "broadcast", "-n", "$appId/io.echomuse.app.service.AdminCommandReceiver", "-a", "$appId.ACTION_CONFIG_INTEGRATIONS")
$hasAnyCfg = $false
if ($HaUrl) { $cfgArgs += @("--es", "ha_url", (Quote-ShArg $HaUrl)); $hasAnyCfg = $true }
if ($HaToken) { $cfgArgs += @("--es", "ha_token", (Quote-ShArg $HaToken)); $hasAnyCfg = $true }
if ($HaWeather) { $cfgArgs += @("--es", "ha_weather", (Quote-ShArg $HaWeather)); $hasAnyCfg = $true }
if ($HaMedia) { $cfgArgs += @("--es", "ha_media", (Quote-ShArg $HaMedia)); $hasAnyCfg = $true }
if ($HaQuick) { $cfgArgs += @("--es", "ha_quick", (Quote-ShArg $HaQuick)); $hasAnyCfg = $true }
if ($null -ne $HaActions) { $cfgArgs += @("--ez", "ha_actions", ($HaActions.ToString().ToLower())); $hasAnyCfg = $true }
if ($null -ne $HaEvents) { $cfgArgs += @("--ez", "ha_events", ($HaEvents.ToString().ToLower())); $hasAnyCfg = $true }
if ($MetersKey) { $cfgArgs += @("--es", "meters_key", (Quote-ShArg $MetersKey)); $hasAnyCfg = $true }
if ($null -ne $MicGainDb) { $cfgArgs += @("--ei", "mic_gain_db", $MicGainDb.ToString()); $hasAnyCfg = $true }

if ($hasAnyCfg) {
    Write-Host "==> Aplicando configuración de Home Assistant / Meters / Audio..."
    if ((Invoke-Adb $cfgArgs) -ne 0) { throw "ADB broadcast failed (ACTION_CONFIG_INTEGRATIONS)" }
}

if ($OpenPairing) {
    $loc = Invoke-Adb @("shell", "settings", "get", "secure", "location_mode") -Capture
    if ($loc.ExitCode -eq 0 -and $loc.Output -eq "0") {
        Write-Warning "Location está desactivado (location_mode=0). En Android 11 esto puede hacer que el pairing BLE solo muestre 'Otro' en la lista Wi-Fi."
        $enableLoc = (Read-Host "¿Activar Location (location_mode=3) automáticamente antes de emparejar? (S/n)").Trim().ToLower()
        if ($enableLoc -ne "n") {
            [void](Invoke-Adb @("shell", "settings", "put", "secure", "location_mode", "3"))
            Write-Host "==> Location activado (location_mode=3)."
        }
    }
    Write-Host "==> Abriendo ventana BLE Pairing (10 min)..."
    $rc = Invoke-Adb @("shell", "am", "broadcast", "-n", "$appId/io.echomuse.app.service.AdminCommandReceiver", "-a", "$appId.ACTION_START_PAIRING")
    if ($rc -ne 0) { throw "ADB broadcast failed (ACTION_START_PAIRING)" }
}

Write-Host "==> Listo."
