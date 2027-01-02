<p align="center">
  <img src="docs/images/echomuse-hero-v4.webp" alt="EchoMuse v4 — Compañero de voz Muse AI para Amazon Echo Show 5" width="100%">
</p>

<p align="center">
  <b>Dale una segunda vida a tu Amazon Echo Show 5 convirtiéndolo en tu pantalla inteligente con Muse AI.</b><br>
  Nueva interfaz <b>Obsidian Mint</b>, <b>Muse Dock</b> con fondo dinámico y mini-reproductor Spotify/Radio, voz y vídeo en tiempo real con "Hey Muse", 18 esferas con VU Meter real, Home Assistant, OTA automática y despertador Sunrise offline en <b>2,30 MB</b>.
</p>

<p align="center">
  <img alt="Echo Show 5 · 960x480" src="docs/images/badges/echo-show-5.svg">
  <img alt="Android 11+" src="docs/images/badges/android.svg">
  <img alt="Idiomas ES | EN" src="docs/images/badges/languages.svg">
  <img alt="Licencia MIT" src="docs/images/badges/license.svg">
  <img alt="Versión 4.0.0" src="docs/images/badges/version.svg">
</p>

<p align="center">
  <a href="https://echomuse.hugoperezvigo.es/"><b>Web oficial y galería interactiva</b></a> ·
  <a href="https://echomuse.hugoperezvigo.es/guia-instalacion.html"><b>Guía paso a paso Echo Show 5</b></a> ·
  <a href="https://github.com/Hugopvigo/EchoMuse/releases/latest"><b>Descargar APK v4.0.0</b></a>
</p>

---

## Qué es EchoMuse

**EchoMuse** es una app Android pensada específicamente para aprovechar un **Amazon Echo Show 5** (con LineageOS / Android 11+) como pantalla de escritorio, mesilla de noche o cocina sin depender de los servicios de Amazon.

Está diseñada desde cero en Kotlin puro sobre Canvas para hardware modesto (**1 GB de RAM** y pantalla panorámica de **960×480**), así que arranca rápido, apenas consume memoria (~4 MB de heap JVM) y funciona fluida las 24 horas del día.

| | |
|---|---|
| ![Muse Dock con fondo dinámico](docs/images/screenshots/muse-dock-sunset.webp) | ![Muse Dock con Spotify inline](docs/images/screenshots/muse-dock-spotify.webp) |
| **Muse Dock v4:** fondo dinámico según hora y clima, dock circular de 5 accesos, `MUTE` cristal y tu avatar de Muse. | **Mini-reproductor inline:** controla Spotify o Radio directamente sobre el reloj sin cambiar de pantalla. |

| | |
|---|---|
| ![Llamada en modo Avatar Grande](docs/images/screenshots/call-full-avatar.webp) | ![Llamada en modo Clásico con subtítulos](docs/images/screenshots/call-classic-captions.webp) |
| **Modo Avatar Grande:** llamada inmersiva centrada sin texto con conmutador `CC` en 1 toque. | **Voz y Vídeo en tiempo real:** di *"Hey Muse"* o toca la pantalla para hablar con subtítulos en directo. |

| | |
|---|---|
| ![Now Playing 2.0 Spotify](docs/images/screenshots/now-playing-spotify.webp) | ![Now Playing 2.0 Radio](docs/images/screenshots/now-playing-radio.webp) |
| **Now Playing 2.0 (Obsidian Mint):** carátula, barra de progreso interpolada y controles píldora. | **Radio en directo:** emisoras integradas con carátula generada y cambio rápido. |

| | |
|---|---|
| ![Panel Rápido Casa HA](docs/images/screenshots/drawer-home-assistant.webp) | ![Panel Rápido Radio](docs/images/screenshots/drawer-radio.webp) |
| **Panel Rápido · Casa (HA):** tarjetas Obsidian Mint con `PillSwitchView`, sliders de brillo/Kelvin y termostatos. | **Panel Rápido · Radio:** píldoras táctiles con estado activo `■ Parar` y buscador Radio Browser. |

| | |
|---|---|
| ![Ajustes Muse y Voz v4](docs/images/screenshots/settings-muse-voice.webp) | ![Ajustes Relojes v4](docs/images/screenshots/settings-clocks.webp) |
| **Ajustes Obsidian Mint v4:** tarjetas agrupadas, tiles grandes Voz/Vídeo y steppers circulares `−/+`. | **Vista previa en vivo 2:1:** prueba las 18 esferas y 15 paletas al instante sin salir de Ajustes. |

| | |
|---|---|
| ![Face Studio](docs/images/screenshots/face-studio.webp) | ![Tiempo detallado 12h/7d](docs/images/screenshots/weather-detail.webp) |
| **Face Studio:** desliza hacia arriba para elegir esferas activas en rotación y skin. | **Tiempo detallado:** curva horaria de 12 h (temperatura y lluvia) + previsión de 7 días. |

---

## Catálogo de 18 esferas

<table>
  <tr>
    <td width="25%" align="center"><img src="docs/images/clocks/muse-dock.webp" width="100%" alt="Muse Dock"><br><b>Muse Dock</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/vu-meter.webp" width="100%" alt="VU Meter Hi-Fi"><br><b>VU Meter Hi-Fi</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/nixie.webp" width="100%" alt="Nixie"><br><b>Nixie</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/split-flap.webp" width="100%" alt="Split-Flap"><br><b>Split-Flap</b></td>
  </tr>
  <tr>
    <td width="25%" align="center"><img src="docs/images/clocks/solar-horizon.webp" width="100%" alt="Solar Horizon"><br><b>Solar Horizon</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/word-clock.webp" width="100%" alt="Word Clock"><br><b>Word Clock (ES/EN)</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/pixel-matrix.webp" width="100%" alt="Pixel Matrix"><br><b>Pixel Matrix</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/editorial.webp" width="100%" alt="Editorial 12h"><br><b>Editorial 12h</b></td>
  </tr>
  <tr>
    <td width="25%" align="center"><img src="docs/images/clocks/lcars-pro.webp" width="100%" alt="LCARS Pro"><br><b>LCARS Pro</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/flip.webp" width="100%" alt="Flip"><br><b>Flip</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/analog.webp" width="100%" alt="Analógico"><br><b>Analógico</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/overlap.webp" width="100%" alt="Overlap"><br><b>Overlap</b></td>
  </tr>
  <tr>
    <td width="25%" align="center"><img src="docs/images/clocks/dashboard.webp" width="100%" alt="Dashboard"><br><b>Dashboard</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/photo-frame.webp" width="100%" alt="Photo Frame"><br><b>Photo Frame</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/muse-stage.webp" width="100%" alt="Muse Stage"><br><b>Muse Stage</b></td>
    <td width="25%" align="center"><img src="docs/images/clocks/night-red.webp" width="100%" alt="Night Red"><br><b>Night Red</b></td>
  </tr>
</table>

---

## Vídeos en acción

<table>
  <tr>
    <td width="50%" align="center">
      <b>EchoMuse v4.0 — Recorrido completo</b><br><br>
      <a href="https://youtu.be/o00rif-azVM"><img src="https://img.youtube.com/vi/o00rif-azVM/hqdefault.jpg" width="100%" alt="EchoMuse v4.0 Demo en YouTube"></a><br>
      <a href="https://youtu.be/o00rif-azVM">▶ Ver vídeo en YouTube</a>
    </td>
    <td width="50%" align="center">
      <b>EchoMuse Clock v4.0 — Esferas y relojes</b><br><br>
      <a href="https://youtu.be/1QJAARUGsVw"><img src="https://img.youtube.com/vi/1QJAARUGsVw/hqdefault.jpg" width="100%" alt="EchoMuse Clock v4.0 Demo en YouTube"></a><br>
      <a href="https://youtu.be/1QJAARUGsVw">▶ Ver vídeo en YouTube</a>
    </td>
  </tr>
</table>

---

## Funcionalidades principales

- **Interfaz Obsidian Mint unificada (`EchoUiKit`, v4.0)** — todos los menús, ajustes, Panel Rápido, Face Studio, Tiempo, Now Playing, Focus, Tarjetas y barra HUD comparten las mismas primitivas táctiles (`≥ 46dp`), cierre circular uniforme, tarjetas agrupadas de `20dp`, tiles Voz/Vídeo, steppers circulares `−/+` y `PillSwitchView`.
- **Muse Dock + Fondo dinámico + Mini-reproductor inline** — nueva esfera principal con fondo adaptable por hora y clima, dock circular de 5 accesos (Tiempo, Casa, Spotify, Radio, Skins), botón `MUTE` cristal y mini-reproductor de Spotify/Radio integrado.
- **Voz y Vídeo en directo con Muse + Avatar Grande** — activación manos libres con *"Hey Muse"* o toque, modo **Voz** o **Vídeo H.264** persistente con decodificador exclusivo, modo **Avatar Grande** con botón rápido `CC`, múltiples chats (*Side Chats*), Acciones Rápidas locales, despedida instantánea, `MicGate` por `sysfs` y ducking real de música al 35%.
- **18 esferas, 15 skins y VU Meter con audio real** — medición real de nivel musical del sistema (`MusicLevel` + `LoudnessScale`) en el *VU Meter Hi-Fi* para Spotify, Radio y Bluetooth, vista previa en vivo 2:1 en **Ajustes → Relojes** y selector visual *Face Studio*.
- **Panel Rápido Obsidian Mint + Home Assistant** — tarjetas con `PillSwitchView`, sliders de brillo y temperatura Kelvin, termostatos con steppers circulares `±0.5°`, persianas, sensores en vivo, emisoras de radio con estado activo `■ Parar` y temporizadores rápidos en 2×3 píldoras.
- **Despertador Sunrise offline y Modo Focus / Pomodoro** — alarmas locales con amanecer progresivo 20 min antes, switch `ON/OFF` sin borrarlas, briefing matutino y bloques Pomodoro con No Molestar automático.
- **Actualizaciones OTA automáticas y Web Companion local (`:8181`)** — actualización silenciosa desde GitHub Releases con hora programable, panel web con PIN de propietario de 6 dígitos, rate-limit y protección contra DNS rebinding, secretos en Android Keystore y Backup/Restore JSON.
- **Español e Inglés completos** — selector de idioma integrado en **Ajustes → Pantalla** (`Sistema / Español / English`).

---

## Changelog

### v4.0.0 — Interfaz Obsidian Mint, Muse Dock, VU Meter real y seguridad endurecida
- **Sistema de diseño Obsidian Mint (`EchoUiKit`):** unificación de forma, tamaño táctil (`≥ 46dp`) y color en Ajustes, Panel Rápido (Casa, Radio, Alarmas), Face Studio, Tiempo detallado, Now Playing, Modo Enfoque, Tarjetas interactivas y barra HUD.
- **Muse Dock y multimedia:** nueva esfera principal con fondo dinámico, dock circular de 5 accesos, mini-reproductor inline, medición real de nivel de audio (`MusicLevel` / `LoudnessScale`) en el *VU Meter Hi-Fi* y estado de emisora sonando con `■ Parar` en 1 toque en el Panel Rápido de Radio.
- **Llamadas y vídeo:** modo **Avatar Grande** sin subtítulos con botón rápido `CC`, persistencia de modo Voz/Vídeo entre reinicios y pausa automática de `MuseRoomView` en videollamadas para evitar contención del decodificador H.264.
- **OTA y seguridad:** actualizador automático silencioso desde GitHub Releases, secretos en Android Keystore, PIN de propietario de 6 dígitos, rate-limit y protección DNS rebinding en Web Companion, endurecimiento de dominios HA/HTTPS y optimización de CPU en Standby.

### v3.5.x — Ajustes con vista previa 2:1, QuickDrawer 2.0 y Web Companion
- Menú de Ajustes con vista previa en vivo 2:1 de esferas y paletas.
- Home Assistant avanzado (sliders de brillo/Kelvin, clima `±0.5°`, persianas, sensores), Radio Browser y *Now Playing 2.0* con Bluetooth AVRCP.
- Web Companion local (`:8181`) con PIN temporal, subida de fotos y Backup/Restore JSON.

### v2.0.0 — Esferas ambientales, Modo Focus y despertador Sunrise offline
- 15 paletas de color, Face Studio, *Night Red* anti burn-in, *Muse Stage* con 10 expresiones, Modo Focus/Pomodoro y despertador *Sunrise* offline.

---

## Ponerlo en marcha

Necesitas un **Amazon Echo Show 5** con Android 11+ (LineageOS) y **ADB** conectado por USB o red local:

```powershell
git clone https://github.com/Hugopvigo/EchoMuse.git
cd EchoMuse

# Compilar e instalar en el Echo Show 5
.\scripts\deploy-echomuse.ps1 -Variant release
```

O instala directamente la APK firmada de la última release:

```powershell
adb install -r -g EchoMuse-v4.0.0.apk
```

### Configuración rápida

Puedes configurar el token de Muse y Home Assistant directamente desde la pantalla del Echo Show (**⚙ Ajustes**), desde el **Web Companion (`:8181`)** o por terminal desde tu PC:

```powershell
.\scripts\set-config.ps1 -Interactive -OpenPairing
```

Una vez vinculada la cuenta desde la app de **Muse**, la pantalla queda lista para usar por voz y tacto.

---

## Agradecimientos e inspiración

EchoMuse existe gracias al trabajo de la comunidad open source. Este proyecto parte de o se inspira directamente en los siguientes repositorios:

- **[muserooms/muse-gadget-android](https://github.com/muserooms/muse-gadget-android)** (originado en **[nuitsjp/muse-gadget-android](https://github.com/nuitsjp/muse-gadget-android)**) y **[nuitsjp/echo-muse](https://github.com/nuitsjp/echo-muse)** — Base técnica del proyecto y SDK de Muse para Android (emparejamiento BLE, enlace precalentado `Noise_XX`, voz en tiempo real Opus 24 kHz y detección local de *"Hey Muse"*).
- **[muserooms/android](https://github.com/muserooms/android)** — Inspiración y patrones adaptados para `MicGate` (`sysfs` de `checkers`), `VoiceLevel` sincronizado con cola PCM, ducking real `CallVolume`, `BluetoothMusic` AVRCP, `TextScroller`, `EndWords`, `QuickActions`, `OwnerPin`, `PhoneGate` y modo Kiosk `DeviceOwner`.
- **[nyosegawa/muse-talk](https://github.com/nyosegawa/muse-talk)** — Inspiración para el sistema de 10 expresiones emocionales del personaje y la esfera *Muse Stage* con ambientación Día/Tarde/Noche.
- **[HuskerMinion/techo5](https://github.com/HuskerMinion/techo5)** — Inspiración para el diseño de las esferas (*Overlap*, *Flip*, *Dashboard*, *Night Red*), paletas de color, *Sunrise Alarm*, *Now Playing* y el trabajo pionero sobre el hardware del Echo Show 5 Gen 1 (`checkers`).
- **[wobsoriano/hey-muse](https://github.com/wobsoriano/hey-muse)** — Inspiración para la pantalla de métricas *Usage / Meters* (`POST :8181/meters`) y la presencia visual de Muse.
- **[hypery11/muse-gadget-everywhere](https://github.com/hypery11/muse-gadget-everywhere)** — Inspiración para las alarmas offline, llamadas entrantes de Muse (`call.request`), tarjetas táctiles interactivas (`screen.show`), salvapantallas `DreamService` e integración con Home Assistant.
- **[meta/muse-gadget-sdk](https://github.com/meta/muse-gadget-sdk)**, **[Open-Meteo](https://open-meteo.com/)**, **[libopus](https://opus-codec.org/)**, **[PyTorch ExecuTorch](https://github.com/pytorch/executorch)**, **[Espressif esp-nn](https://github.com/espressif/esp-nn)** y **[ESPHome esp-micro-speech-features](https://github.com/esphome/esp-micro-speech-features)** — Piezas clave que hacen posible la voz, el wake-word local y el tiempo sin dependencias pesadas.

---

## Licencia

Distribuido bajo licencia **MIT**. Ver [LICENSE](LICENSE) y [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
