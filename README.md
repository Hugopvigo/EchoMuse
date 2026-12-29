<p align="center">
  <img src="docs/images/echomuse-hero.webp" alt="EchoMuse — Compañero de voz Muse AI para Amazon Echo Show 5" width="100%">
</p>

<p align="center">
  <b>Dale una segunda vida a tu Amazon Echo Show 5 convirtiéndolo en tu pantalla inteligente con Muse AI.</b><br>
  Voz en tiempo real con "Hey Muse", relojes ambientales, despertador Sunrise offline, radio y control de Home Assistant en menos de 35 MB de RAM.
</p>

<p align="center">
  <img alt="Echo Show 5 · 960x480" src="docs/images/badges/echo-show-5.svg">
  <img alt="Android 11+" src="docs/images/badges/android.svg">
  <img alt="Idiomas ES | EN" src="docs/images/badges/languages.svg">
  <img alt="Licencia MIT" src="docs/images/badges/license.svg">
  <img alt="Versión 3.5.0" src="docs/images/badges/version.svg">
</p>

---

## Qué es EchoMuse

**EchoMuse** es una app Android pensada específicamente para aprovechar un **Amazon Echo Show 5** (con LineageOS / Android 11) como pantalla de escritorio, mesilla de noche o cocina sin depender de los servicios de Amazon.

Está diseñada desde cero para hardware modesto (**1 GB de RAM** y pantalla panorámica de **960×480**), así que arranca rápido, apenas consume memoria y funciona igual de fluida las 24 horas del día.

| | |
|---|---|
| ![Muse Hub en Echo Show 5](docs/images/screenshots/clock-muse-hub.webp) | ![Llamada de voz con Muse](docs/images/screenshots/call-voice-lights-off.webp) |
| **Muse Hub:** reloj, previsión de 7 días y tu avatar de Muse siempre a la vista. | **Voz en tiempo real:** di *"Hey Muse"* o toca la pantalla para hablar con subtítulos en directo. |

---

## Qué hace

| | |
|---|---|
| ![Reloj Flip](docs/images/screenshots/clock-flip.webp) | ![Reloj Analógico](docs/images/screenshots/clock-analog.webp) |
| **Flip:** estilo clásico de paletas con fecha y tiempo. | **Analógico:** esfera minimalista con estado de escucha y temperatura. |

| | |
|---|---|
| ![Reloj Overlap](docs/images/screenshots/clock-overlap.webp) | ![Modo noche rojo](docs/images/screenshots/clock-night-red.webp) |
| **Overlap:** números grandes legibles desde el otro lado de la habitación. | **Night Red:** modo nocturno rojo automático con el sensor de luz para la mesilla. |

| | |
|---|---|
| ![Control domótico por voz](docs/images/screenshots/call-voice-ha-confirm.webp) | ![Calibración de Hey Muse](docs/images/screenshots/wake-sensitivity-tuner.webp) |
| **Home Assistant por voz y toque:** enciende o apaga luces sin sacar el móvil. | **Calibración de voz:** ajusta la sensibilidad de *"Hey Muse"* con prueba visual de 3 segundos. |

| | |
|---|---|
| ![Ajustes de pantalla con vista previa en vivo](docs/images/screenshots/settings-display.webp) | ![Ajustes de Muse y Voz](docs/images/screenshots/settings-muse-voice.webp) |
| **Ajustes modernos con vista previa en vivo:** prueba las 17 esferas y 15 paletas al instante sin salir del menú. | **Muse y Voz:** controles táctiles limpios para *"Hey Muse"*, modo voz/vídeo y colgado automático. |

| | |
|---|---|
| ![Modo Focus y Pomodoro](docs/images/screenshots/focus-pomodoro.webp) | ![Ajustes de alarmas](docs/images/screenshots/settings-alarms.webp) |
| **Modo Focus / Pomodoro:** bloques de 25 y 50 min con No Molestar integrado. | **Alarmas y temporizadores:** despertador offline con amanecer progresivo (*Sunrise*) y accesos rápidos. |

- **Voz en directo con Muse + Acciones Rápidas** — activación manos libres con *"Hey Muse"* o tocando el avatar, subtítulos en directo con efecto cristal (*FrostedGlass*), `MuseRoomView`, múltiples chats (*Side Chats*), frases rápidas en local (*"Hey Muse, siguiente canción / sube el volumen / modo noche"*), despedida instantánea (*"Adiós / Cuelga"*), `MicGate` por `sysfs` y ducking real de música al 35%.
- **17 esferas de reloj, 15 skins y vista previa en vivo** — *Muse Hub*, *Dashboard*, *Overlap*, *Flip 3D*, *Analog* (con barrido suave), *LCARS Pro*, *Night Red* (con desplazamiento anti burn-in), *Usage Meters*, *VU Meter Hi-Fi*, *Nixie*, *Split-Flap*, *Solar Horizon*, *Word Clock* (ES/EN), *Pixel Matrix 64×32*, *Editorial E-Ink*, *Photo Frame* y *Muse Stage* (con 10 expresiones emocionales). Previsualízalas al instante en **Ajustes → Pantalla** o deslizando hacia arriba (*Face & Skin Studio*).
- **Menú de Ajustes rediseñado (v3.5)** — navegación lateral limpia con iconos lineales, controles tipo píldora (switches animados y selectores segmentados), cuadrículas táctiles sin scroll horizontal y vista previa del reloj 2:1 en tiempo real.
- **UX táctil limpia con zonas semánticas y HUD auto-ocultable** — pantalla despejada sin botones fijos: toca el avatar para hablar, el clima para abrir la curva horaria de 12 h + 7 días, la música para *Now Playing* o cualquier zona libre para desplegar el HUD de 6 segundos.
- **Home Assistant avanzado (`QuickDrawer 2.0`)** — sliders de brillo y temperatura de color para luces, control `±0.5°` de termostatos, botones de persianas, badges de sensores en directo y acciones por voz con Muse.
- **Despertador Sunrise offline, Switch ON/OFF y Timers rápidos** — alarmas locales con amanecer progresivo 20 min antes, interruptor `ON/OFF` sin borrarlas y temporizadores rápidos a 1 toque (`+1m`..`+30m`).
- **Música Bluetooth AVRCP, Spotify vía HA y Radio Browser** — *Now Playing 2.0* con carátulas de Home Assistant y Bluetooth, barra de progreso interpolada, controles de volumen, scroll suave de títulos y buscador integrado de emisoras con favoritos editables.
- **Web Companion local (`:8181`)** — configura todo cómodamente desde el navegador de tu móvil o PC con PIN temporal de 15 min: autodescubrimiento de entidades HA, buscador de ciudad Open-Meteo, radios, subida de fotos `960×480` para el marco y Backup/Restore JSON.
- **Español e Inglés completos** — selector de idioma integrado en **Ajustes → Pantalla** (`Sistema / Español / English`).

---

## Ponerlo en marcha

Necesitas un **Amazon Echo Show 5** con Android 11+ (LineageOS) y **ADB** conectado por USB o red local:

```powershell
git clone https://github.com/Hugopvigo/EchoMuse.git
cd EchoMuse

# Compilar e instalar en el Echo Show 5
.\scripts\deploy-echomuse.ps1
```

### Configuración rápida

Puedes configurar el token de Muse y Home Assistant directamente desde la pantalla del Echo Show (**⚙ Ajustes**) o desde tu PC por USB sin tener que teclear en la pantalla táctil:

```powershell
# Asistente interactivo por terminal (pide token de Muse, URL/token de Home Assistant, etc.)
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
