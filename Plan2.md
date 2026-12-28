# EchoMuse — Plan 2 (`v2.0`): Nuevas Esferas, Skins, UX Semántica, Domótica Rica y Web Companion (`Echo Show 5` · 1 GB RAM)

> **Decisiones de Alcance Cerradas:**
> - **Arquitectura Intocable (`< 38 MB PSS` en `checkers`):** 100% Kotlin + Android `View`/`Canvas` puro (`0` Jetpack Compose, `0` AppCompat, `0` WebViews locales, `0` OkHttp/Retrofit). Todos los `Bitmap` decodificados con `inSampleSize` en `Bitmap.Config.RGB_565` y reciclados determinísticamente.
> - **Prioridad de Voz Intacta:** Ninguna animación de reloj, descarga de carátula ni petición del Web Companion compite con `AudioCaptureLoop` (`THREAD_PRIORITY_URGENT_AUDIO`) ni con `PrewarmedVoiceLink` (`Noise_XX`).
> - **16 Esferas de Reloj + 15 Skins + *Face & Skin Studio*:** Las 8 esferas actuales mejoradas (`FLIP` 3D animado y `ANALOG` con segundero continuo opcional) + **8 nuevas esferas** (`VU_METER`, `NIXIE`, `SPLIT_FLAP`, `SOLAR_HORIZON`, `WORD_CLOCK` ES/EN, `PIXEL_MATRIX`, `EDITORIAL`, `PHOTO_FRAME`) y **8 nuevos skins** con tematización unificada en todos los paneles.
> - **UX Táctil Limpia en Standby:** Pantalla despejada sin botones fijos permanentes + **zonas táctiles semánticas** (Orbe = Muse, Clima = previsión horaria + 7 días, Píldora `♫` = Now Playing, Alarma = Alarmas, zona libre = HUD auto-ocultable 6 s) + **switch en Ajustes** para conservar el modo clásico (*"tocar en cualquier sitio = hablar con Muse"*).
> - **`NowPlayingView 2.0`:** Descarga autenticada y caché `RGB_565` de carátulas `entity_picture` de Home Assistant (Spotify / Music Assistant), barra de progreso interpolada en tiempo real y controles de volumen (`− / +`).
> - **`QuickDrawer 2.0`:** Controles ricos de Home Assistant por dominio (`light.*` brillo/temperatura, `climate.*` `−/+ 0.5°`, `cover.*` `▲/■/▼`, badges `sensor.*`), switch `ON/OFF` en cada alarma sin borrarla, fila de **Timers rápidos a 1 toque** (`+1m`..`+30m`) con píldora flotante en Standby, y emisoras de Radio editables con buscador **Radio Browser**.
> - **Web Companion Local (`:8181`):** SPA ligera (< 25 KB, sin dependencias externas) servida desde `MetersHttpServer` con PIN/Bearer y ventana temporal de 15 min para configurar todo desde el móvil o PC (autodescubrimiento de entidades HA, ciudad de Open-Meteo / `zone.home`, radios, fotos del marco y backup JSON sin exponer secretos).
> - **Aportaciones Integradas de `muserooms/android` y `nyosegawa/muse-talk` (100% Kotlin puro, 0 WebViews):**
>   - **Núcleo Audio/Hardware `checkers`:** `MicGate.kt` (lectura directa `/sys/devices/platform/amazon-gating/state`), `VoiceLevel.kt` (ring buffer 0-alloc de 128 slots sincronizado con `queuedBytes / 48` del altavoz), `CallVolume.kt` (ducking real al 35% separando `STREAM_VOICE_CALL` y `STREAM_MUSIC` con recuperación tras reinicio) y mejoras de captura nativa `16 kHz` / estabilidad de llamada.
>   - **Control por Voz Rápido ES/EN:** `EndWords.kt` (*"Adiós / Cuelga / Cancela"*) y `QuickActions.kt` (*"Hey Muse, siguiente canción / para la música / sube el volumen / modo noche"* ejecutado en local sin abrir pantalla de conversación).
>   - **Música Bluetooth A2DP/AVRCP Nativa (`BluetoothMusic.kt` + `TextScroller.kt`):** Reproductor BT del móvil con carátula, progreso, cola de pistas y scroll suave sin `NotificationListener`.
>   - **Expresiones Emocionales de Personaje (`AvatarExpressions` de `muse-talk`):** 10 expresiones `.webp` (`neutral`, `happy`, `laugh`, `shy`, `surprised`, `sad`, `angry`, `thinking`, `troubled`, `sleepy`) con crossfade suave y halo reactivo a `VoiceLevel` (`< 400 KB` RAM, 0 decodificador de vídeo) + esfera `MUSE_STAGE` con ambiente Día/Tarde/Noche.
>   - **Avisos Programados Nativos (`NoticeScheduler` sin WebView):** Despierta la VM 10 min antes para preparar resúmenes/noticias diarios renderizados en nuestra `InteractiveCardView` nativa.
>   - **Seguridad & Kiosk Opcional:** `KioskController` (`DevicePolicyManager`), `OwnerPin` (PBKDF2) y `PhoneGate` (Bluetooth).

---

## 1. Mapa de Arquitectura y Ficheros Nuevos / Modificados

```text
EchoMuse/
├── Plan2.md
└── app/src/
    ├── main/
    │   ├── assets/
    │   │   └── web/
    │   │       └── companion.html                  # [NUEVO] SPA ligera (<25 KB, vanilla JS/CSS) para :8181
    │   ├── java/io/echomuse/app/
    │   │   ├── alarms/
    │   │   │   ├── AlarmModels.kt                  # [MOD] Campo enabled: Boolean + soporte multi-timer etiquetado
    │   │   │   └── AlarmScheduler.kt               # [MOD] setEnabled(id, enabled) sin perder programación ni días
    │   │   ├── audio/
    │   │   │   ├── RadioBrowserClient.kt           # [NUEVO] Búsqueda ligera HTTPS en api.radio-browser.info + store JSON
    │   │   │   └── OutputRmsMeter.kt               # [NUEVO] Cálculo RMS 0-alloc del audio de salida (Muse / Radio)
    │   │   ├── integrations/
    │   │   │   ├── IntegrationSettings.kt          # [MOD] Nuevos campos: lat/lon/city, activeClockStyles, tapAnywhereToTalk, customRadios...
    │   │   │   ├── OpenMeteoClient.kt              # [MOD] Geocoding de ciudad + sync zone.home HA + serie horaria 12h
    │   │   │   ├── HomeAssistantClient.kt          # [MOD] Descarga entity_picture RGB_565, atributos light/climate/cover/sensor, posición media
    │   │   │   ├── HaMediaController.kt            # [MOD] volume_set / volume_up / volume_down / media_seek
    │   │   │   └── MetersHttpServer.kt             # [MOD] Rutas Web Companion (/, /api/config, /api/ha/discover, /api/radios, /api/photos, /api/backup)
    │   │   └── ui/
    │   │       ├── MainActivity.kt                 # [MOD] StageVisualizer reactivo a OutputRmsMeter + brillo ventana Night Dim
    │   │       ├── EchoMuseOverlayHost.kt          # [MOD] Tick adaptativo 0-alloc, HUD 6s, zonas táctiles, swipe animado + dots
    │   │       ├── clocks/
    │   │       │   ├── ClockThemeEngine.kt         # [MOD] 16 ClockStyle + 15 ClockSkin + cálculo posición solar 24h
    │   │       │   ├── StandbyClockView.kt         # [MOD] Flip 3D, Analog sweep + delegación limpia a renderers Canvas 0-alloc
    │   │       │   ├── RetroKineticClockDrawer.kt  # [NUEVO] Renderers Canvas: VU_METER, NIXIE, SPLIT_FLAP
    │   │       │   ├── ModernAmbientClockDrawer.kt # [NUEVO] Renderers Canvas: SOLAR_HORIZON, WORD_CLOCK (ES/EN), PIXEL_MATRIX, EDITORIAL, PHOTO_FRAME
    │   │       │   └── FaceStudioOverlayView.kt    # [NUEVO] Carrusel visual en vivo (Long-Press / Swipe↑) de esferas + skins + filtro
    │   │       └── panels/
    │   │           ├── StandbyHudBarView.kt        # [NUEVO] HUD flotante auto-ocultable (6s): Brillo, Volumen, Hablar, Focus, Panel, Noche, Ajustes
    │   │           ├── WeatherDetailSheetView.kt   # [NUEVO] Modal táctil al tocar el Clima: curva horaria 12h + lluvia + 7 días
    │   │           ├── NowPlayingView.kt           # [MOD] Carátula HA RGB_565 + progreso interpolado + controles Volumen -/+ + ThemePalette
    │   │           ├── QuickDrawerView.kt          # [MOD] Sliders brillo luces, clima, persianas, sensores, switch alarmas, timers rápidos, Radio Browser
    │   │           ├── FocusPanelView.kt           # [MOD] Adaptación completa al ThemePalette activo
    │   │           └── SettingsSheetView.kt        # [MOD] Ubicación clima, modo toque Standby, botón PIN 15 min para Web Companion :8181
    │   └── res/
    │       ├── values/strings.xml                  # [MOD] Textos EN de nuevas esferas, skins, Drawer 2.0 y Web Companion
    │       └── values-es/strings.xml               # [MOD] Textos ES completos
    └── test/java/io/echomuse/app/                  # [NUEVO/MOD] Tests JUnit4 JVM para cada módulo nuevo
```

> **Principio de modularidad en `ui/clocks/`:** `StandbyClockView.kt` tiene ya ~1.578 líneas. En lugar de inflarlo a 3.500 líneas, extraemos las 8 nuevas esferas en dos colaboradores `0-allocation` (`RetroKineticClockDrawer.kt` y `ModernAmbientClockDrawer.kt`) que comparten los `Paint` y `RectF` pre-reservados.

---

## 2. Diseño Detallado de Mejoras y Nuevas Funcionalidades

### 2.1 Optimización Base 24/7 (`checkers` 1 GB RAM + Panel IPS LCD)
1. **Bucle de Reloj Adaptativo y Cero-Allocations en Reposo (`EchoMuseOverlayHost`):**
   - Cachear `List<ForecastDayUi>` únicamente cuando emite `OpenMeteoClient.forecastFlow` (cada 30 min) en lugar de ejecutar `meteo.days.map { ... }` cada segundo.
   - Calcular el próximo retardo dinámicamente:
     - Si la esfera visible muestra segundos (`MUSE_HUB`, `DASHBOARD`, `OVERLAP`, `FLIP`, `ANALOG`, `LCARS_PRO`, `NIXIE`) → tick alineado a `1_000 - (nowMs % 1_000)`.
     - Si está activa una animación corta (`SPLIT_FLAP` / `FLIP` durante 350 ms al cambiar de minuto, o `ANALOG` en modo *sweep* continuo a 16 fps, o `VU_METER` con audio sonando) → `postInvalidateOnAnimation` acotado estrictamente a la ventana activa.
     - Si la esfera no muestra segundos (`NIGHT_RED`, `WORD_CLOCK`, `EDITORIAL`, `PHOTO_FRAME`, `SOLAR_HORIZON`) → dormir hasta el cambio exacto de minuto (`60_000 - (nowMs % 60_000)`), reduciendo los despertares de CPU un **98%** durante toda la noche.
2. **Control Hardware de Brillo IPS LCD en Modo Noche:**
   - Al entrar en `nightDimEnabled` (por el sensor `Solteam JSA1214` `< 3 lux` o pulsación manual `🌙`), ajustar `window.attributes.screenBrightness = 0.01f` (además del tinte rojo `#CC1100`), y restaurar `-1f` (`BRIGHTNESS_OVERRIDE_NONE`) o el brillo diurno configurado al salir, logrando negros reales sin resplandor grisáceo del backlight LCD.
3. **Pool Acotado de Bitmaps `RGB_565`:**
   - Un único `LruBitmapPool` de máximo **2 Bitmaps** (`1× 256×256` = 128 KB para carátula `NowPlaying` y `1× 960×480` = 900 KB para `PHOTO_FRAME`), garantizando por construcción que las nuevas funciones visuales nunca sumen más de `~1,1 MB` al PSS total.
4. **Reactividad Vocal de Salida (`OutputRmsMeter`):**
   - Medidor ligero en entero fijo sobre los frames PCM de 24 kHz que reproduce Muse en `SPEAKING` (y nivel estimado/capturado en radio), alimentando tanto `StageVisualizerView` durante las llamadas como las agujas de `VU_METER`.

---

### 2.2 Sistema de Skins 2.0 (15 Skins + Unificación Visual)

Ampliamos `ClockSkin` de 7 a **15 paletas** en `ClockThemeEngine.kt` y aplicamos `ThemePalette` de forma uniforme a `QuickDrawerView`, `NowPlayingView`, `FocusPanelView`, `WeatherDetailSheetView` y `StandbyHudBarView`:

| Skin | `bgTop` → `bgBottom` | `primaryText` | `accent` / `accentAlt` | Personalidad |
| :--- | :--- | :--- | :--- | :--- |
| *Existentes (7)* | `OBSIDIAN`, `SYNTHWAVE`, `LINEN`, `PAPER`, `PRAIRIE`, `LCARS`, `NIGHT_RED` | — | — | Conservados al 100% |
| **`BRAUN_DARK`** | `#16171A` → `#1E2024` | `#F4F4F0` | `#FFD000` / `#FF5500` | Dieter Rams `DN 40` oscuro |
| **`BRAUN_LIGHT`** | `#F4F3EE` → `#E7E5DC` | `#161616` | `#FF5500` / `#D9A400` | Dieter Rams `AB 1` blanco mate |
| **`MCINTOSH`** | `#040608` → `#0A1017` | `#E8F7FF` | `#00C2FF` / `#2CE69B` | Cristal iluminado Hi-Fi audiófilo |
| **`NIXIE_AMBER`** | `#0B0502` → `#170B05` | `#FFE3C2` | `#FF6A00` / `#A838FF` | Cátodo frío incandescente |
| **`VFD_TEAL`** | `#040A0B` → `#091517` | `#E2FFF9` | `#28F7C8` / `#FF8C42` | Fluorescente vacío años 80/90 |
| **`TERMINAL_CRT`** | `#030804` → `#071209` | `#33FF66` | `#33FF66` / `#19993B` | Monitor fósforo verde retro |
| **`NORDIC`** | `#242933` → `#2E3440` | `#ECEFF4` | `#88C0D0` / `#A3BE8C` | Ártico suave de baja fatiga |
| **`TOKYO_NIGHT`** | `#13141C` → `#1A1B26` | `#C0CAF5` | `#BB9AF7` / `#7DCFFF` | Índigo nocturno moderno |

---

### 2.3 Colección Completa de 16 Esferas (`StandbyClockView` + Nuevos Drawers)

#### Mejoras en Esferas Actuales
- **`FLIP` (Animación 3D de Caída de Paleta):** Al cambiar `minutesText` o `hoursText`, anima durante `340 ms` el pliegue de la mitad superior hacia la mitad inferior usando escalado trigonométrico vertical (`cos(progress * PI)`) y sombreado proporcional en `Canvas` (0 objetos asignados).
- **`ANALOG` (Modo *Sweep* Mecánico):** Opción de segundero continuo a `8–16 Hz` (`seconds + millis / 1000f`) tipo reloj automático suizo / Braun silencioso, pasando automáticamente a `1 Hz` en modo ahorro/screensaver.

#### Las 8 Nuevas Esferas en `Canvas` Puro
1. **`VU_METER` (`RetroKineticClockDrawer`):**
   - Dos medidores analógicos gemelos en formato panorámico `960×480` con escala graduada en dB (`-20 .. 0 .. +3 dB` con zona roja), iluminación trasera radial según el skin (*McIntosh Blue* o *Warm Vintage*) y agujas con balística física (ataque `45 ms`, caída `280 ms`).
   - Cuando suena Radio, HA Media o Muse habla/escucha, las agujas bailan en vivo; en silencio reposan a `-20 dB` con micro-oscilación de piso térmico opcional y barra inferior con `HH:mm`, fecha, clima y pista actual.
2. **`NIXIE` (`RetroKineticClockDrawer`):**
   - 4 tubos de cristal (`H`, `H`, `M`, `M`) + 2 tubos pequeños o neón central `:`. Cada tubo dibuja cúpula de vidrio especular, malla hexagonal tenue, dígitos apagados superpuestos a baja opacidad (`alpha = 18`) y el dígito activo con doble trazo incandescente (`RadialGradient` precalculado).
3. **`SPLIT_FLAP` (`RetroKineticClockDrawer`):**
   - Matriz modular estilo *Vestaboard* (`2` filas principales: arriba hora grande + icono/temperatura; abajo fecha, próxima alarma o mensaje corto fijado por Muse). Al cambiar un carácter, las solapas afectadas ciclan rápidamente 4 caracteres intermedios durante `350 ms` con bisagra partida realista.
4. **`SOLAR_HORIZON` (`ModernAmbientClockDrawer`):**
   - Inspirada en *iOS StandBy Solar*: calcula la elevación solar aproximada para la latitud/longitud configurada y la hora del día, desplazando un orbe solar/lunar luminoso a lo largo del horizonte curvo y transicionando suavemente el cielo entre noche profunda, alborada rosada, azul diurno, hora dorada y crepúsculo índigo.
5. **`WORD_CLOCK` (`ModernAmbientClockDrawer`):**
   - Cuadrícula `11×10` estilo *QLOCKTWO* **bilingüe nativa**:
     - En **Español**: `E S · S O N · L A S ... U N A · D O S ... Y / M E N O S ... C U A R T O / M E D I A ...`
     - En **English**: `I T · I S · H A L F · T E N · Q U A R T E R · T W E N T Y · F I V E · T O · P A S T ...`
   - Las letras que componen la hora actual brillan con `palette.primaryText` / `palette.accent`, el resto queda a `alpha = 28`, y las **4 esquinas** muestran `1..4` puntos luminosos para el minuto exacto entre múltiplos de 5.
6. **`PIXEL_MATRIX` (`ModernAmbientClockDrawer`):**
   - Rejilla LED `64×32` sobre fondo negro con separación de sub-píxel (`pitch`), fuente bitmap `5×7` ultra-nítida, sprites pixel-art animados a `4 fps` para el clima (lluvia, sol, nieve, notas musicales) y *ticker* inferior con canción actual, clima o métricas de `:8181/meters`.
7. **`EDITORIAL` (`ModernAmbientClockDrawer`):**
   - Inspirada en *TRMNL* (E-Ink): diseño asimétrico de periódico/papel electrónico con tipografía gigante de alto contraste, curva minimalista (*sparkline*) de temperatura y probabilidad de lluvia de las próximas **12 horas** (de Open-Meteo), próxima alarma/timers activos y última nota de Muse.
8. **`PHOTO_FRAME` (`ModernAmbientClockDrawer`):**
   - Muestra fotos subidas desde el Web Companion `:8181` (`filesDir/photos/*.webp`, rotando cada 5 min con fundido suave) o, si no hay fotos locales, un paisaje vectorial generativo / carátula activa a pantalla completa, con degradado inferior oscuro de legibilidad y hora + temperatura estilo *Google Nest Hub*.

---

### 2.4 UX Táctil Semántica, HUD Auto-Ocultable y *Face & Skin Studio*

```mermaid
flowchart TD
    Touch["Toque o Gesto en Standby (960x480)"] --> Gestures{"¿Tipo de gesto?"}
    Gestures -->|"Swipe ↔ Horizontal"| Cycle["Transición suave 180ms a siguiente esfera activa + puntos indicadores"]
    Gestures -->|"Long-Press o Swipe ↑"| Studio["Abre Face & Skin Studio (carrusel en vivo de 16 esferas + 15 skins)"]
    Gestures -->|"Swipe ← desde borde derecho"| Drawer["Abre QuickDrawer 2.0"]
    Gestures -->|"Swipe ↓ desde borde superior"| Settings["Abre SettingsSheetView"]
    Gestures -->|"Single Tap"| Zone{"¿Zona semántica tocada?"}
    Zone -->|"Orbe/Avatar Muse (o modo clásico ON)"| Voice["Inicia llamada de voz con Muse"]
    Zone -->|"Tarjeta / Línea de Clima"| WeatherModal["Abre WeatherDetailSheetView (12h + 7 días)"]
    Zone -->|"Píldora ♫ Now Playing"| Player["Abre NowPlayingView 2.0"]
    Zone -->|"Próxima Alarma / Timer"| AlarmsTab["Abre QuickDrawer en pestaña Alarmas & Timers"]
    Zone -->|"Zona libre del reloj"| Hud["Muestra StandbyHudBarView durante 6s (Hablar, Brillo, Vol, Focus, Panel, 🌙, ⚙)"]
```

- **`FaceStudioOverlayView` (*Selector Visual en Vivo*):**
  - Se invoca con **pulsación larga** en cualquier reloj o `Swipe ↑` desde abajo.
  - Muestra tarjetas horizontales desplazables con **previsualización Canvas real** de cada una de las 16 esferas, un interruptor `✓ Visible en swipe` en la esquina superior de la tarjeta (para que el usuario deje en su rotación diaria solo sus 4 o 5 favoritas si quiere) y una fila inferior con las **15 píldoras de color de Skin** que actualizan el fondo al instante.
- **`StandbyHudBarView` (HUD de 6 segundos):**
  - En reposo, la pantalla queda **100% libre de botones**.
  - Al tocar una zona neutra, emerge con animación suave una barra inferior translúcida con: **`🎙 Muse`**, **`☀− / ☀+` (Brillo rápido)**, **`🔊− / 🔊+` (Volumen)**, **`⏱ Focus`**, **`☰ Panel`**, **`🌙 Noche`** y **`⚙ Ajustes`**, ocultándose sola a los 6 s de inactividad.
  - En **Ajustes → Pantalla** añadimos el switch *"Tocar cualquier parte del reloj para hablar con Muse"* (`tapAnywhereToTalk = false` por defecto) para quien prefiera el disparo directo clásico.
- **`WeatherDetailSheetView`:**
  - Al tocar la temperatura/icono del clima en cualquier esfera, abre una lámina limpia con temperatura actual, sensación/viento, gráfico horario de las próximas **12 horas** (temperatura + % lluvia) y las 7 tarjetas diarias.

---

### 2.5 `NowPlayingView 2.0` (Carátulas de Home Assistant, Progreso y Volumen)

1. **Carátula Autenticada desde Home Assistant:**
   - En `HomeAssistantClient.kt`, cuando `HaMediaSnapshot.entityPictureUrl` cambia (tanto rutas relativas `/api/media_player_proxy/...` con token como URLs HTTPS externas de CDN de Spotify), descarga la imagen en background con límite estricto de `2 MB`, `inSampleSize` a `256×256` `RGB_565` y caché por URL para no volver a descargarla en la misma canción.
2. **Barra de Progreso Interpolada sin Polling Constante:**
   - Extraemos `media_duration`, `media_position` y `media_position_updated_at` de los atributos del `media_player` de HA (y de `PlaybackState` en `MediaSessionTracker` local). Mientras `state == "playing"`, `NowPlayingView` interpola localmente `elapsed = position + (now - updatedAt)` actualizando `mm:ss / mm:ss` con coste cero de red.
3. **Controles de Volumen Directos (`Vol −` / `Vol +`) + Retorno Fácil:**
   - Botones táctiles grandes de volumen que ajustan `volume_set` (±5%) en el `media_player` de Home Assistant cuando la fuente es HA, o `AudioManager.STREAM_MUSIC` cuando la fuente es Radio / local, más botón `← Reloj` en esquina superior para volver a Standby con un toque.

---

### 2.6 `QuickDrawer 2.0`: Domótica Rica, Alarmas con Switch, Multi-Timers y Radio Browser

1. **Pestaña `Casa` (Controles Adaptados por Dominio HA):**
   - `HomeAssistantClient` parsea atributos ligeros de `quickEntitiesFlow`: `brightness` (`0..255`), `color_temp_kelvin` / `supported_color_modes`, `current_temperature` / `temperature` / `hvac_mode`, `current_position` (`0..100`) y `unit_of_measurement`.
   - **Sensores (`sensor.*`, `binary_sensor.*`):** Se agrupan arriba en chips compactos de 2 columnas (ej. *Salón `22.4 °C`*, *Humedad `48%`*, *Consumo `340 W`*).
   - **Luces (`light.*`):** Toque en tarjeta enciende/apaga; si está encendida y soporta brillo, muestra un **slider táctil grueso (`0–100%`)** con debounce de `180 ms` (`light.turn_on` con `brightness_pct`) + 3 píldoras opcionales de blanco cálido/neutro/frío (`2700K` / `4000K` / `6000K`).
   - **Clima (`climate.*`):** Muestra temperatura ambiente → consigna actual con botones `[ − ]` y `[ + ]` (`±0.5 °C`, `climate.set_temperature`).
   - **Persianas (`cover.*`):** Botones `[ ▲ ]` (`open_cover`), `[ ■ ]` (`stop_cover`), `[ ▼ ]` (`close_cover`) + `%` actual.
2. **Pestaña `Alarmas y Timers`:**
   - **Switch `ON/OFF` por alarma:** Añadimos `val enabled: Boolean = true` en `Alarm` (`AlarmModels.kt`). Desactivar una alarma cancela su `PendingIntent` en `AlarmManager` conservando intactos su hora, días, etiqueta y flag *Sunrise* en el JSON store; reactivarla recalcula `AlarmTimes.nextOccurrence(...)` y la reprograma al instante.
   - **Fila de Timers Rápidos a 1 Toque:** Botones `+1m`, `+3m`, `+5m`, `+10m`, `+15m`, `+30m`. Cuando hay uno o varios timers corriendo, se listan con cuenta atrás en vivo y botón `✕`, y en Standby aparece una **píldora flotante ámbar `⏱ 04:32`** para ver cuánto falta desde el otro lado de la cocina o escritorio.
3. **Pestaña `Música y Radio`:**
   - Emisoras persistidas en JSON editable (precargadas con las 12 actuales pero añadibles, reordenables y borrables).
   - **Buscador Integrado `Radio Browser`:** Campo de búsqueda rápido que consulta `https://de1.api.radio-browser.info/json/stations/search?name=...&limit=15&hidebroken=true` (`RadioBrowserClient.kt`), permitiendo probar una emisora con `▶` y guardarla en favoritos con `★`.

---

### 2.7 Ubicación de Clima Configurable + Sincronización con Home Assistant

- En `EchoMuseConfig` añadimos `weatherLat: Double = 42.2406`, `weatherLon: Double = -8.7207`, `weatherCityName: String = "Vigo"` y `weatherUseHaLocation: Boolean = true`.
- **Auto-Sync con Home Assistant:** Si HA está conectado y `weatherUseHaLocation == true`, `HomeAssistantClient` lee `/api/config` o `zone.home` al conectar y actualiza automáticamente las coordenadas de `OpenMeteoClient` y de `SOLAR_HORIZON`.
- **Buscador de Ciudad sin API Key:** Tanto en **Ajustes → Pantalla / Clima** como en el **Web Companion `:8181`**, un buscador consulta `https://geocoding-api.open-meteo.com/v1/search?name=<ciudad>&count=5&language=es` para elegir cualquier ciudad del mundo por nombre sin escribir coordenadas.

---

### 2.8 Web Companion Local (`http://<ip-echo>:8181`) — Cero Escritura en Pantalla Pequeña

Ampliamos `MetersHttpServer.kt` manteniendo `POST /meters` 100% compatible con `scripts/send-meters.py` y añadiendo el portal de configuración local:

- **Seguridad por Diseño:**
  - Acceso autenticado mediante **Bearer Token / PIN** (`metersKey` permanente si el usuario lo configuró, o **PIN temporal de 6 dígitos válido por 15 minutos** generado al pulsar *"Abrir Web Companion (15 min)"* en **Ajustes → Sistema**, mostrando en grande `http://192.168.x.x:8181 · PIN: 482910`).
  - Validación en tiempo constante (`MessageDigest.isEqual`), cabeceras `Content-Security-Policy`, sin CORS abierto (`Access-Control-Allow-Origin` denegado a orígenes cruzados) y **secretos enmascarados**: `GET /api/config` nunca devuelve `haToken`, `metersKey` ni tokens de Muse en claro (solo booleanos `hasHaToken: true`), y `GET /api/backup` exporta toda la personalización excluyendo credenciales.
- **Qué permite hacer desde el navegador del móvil o PC:**
  1. **Esferas y Skins en Vivo:** Cambiar reloj activo, skin, activar/desactivar esferas del carrusel y modo táctil viendo el cambio instantáneo en el Echo Show.
  2. **Autodescubrimiento de Home Assistant:** Botón *"Cargar entidades de Home Assistant"* que lista tus `light.*`, `switch.*`, `climate.*`, `cover.*`, `sensor.*`, `weather.*` y `media_player.*` reales con buscador y checkboxes para poblar el `QuickDrawer` a golpe de clic.
  3. **Clima, Radios y Alarmas:** Buscar ciudad en Open-Meteo, buscar/añadir/reordenar emisoras de radio y crear/activar alarmas.
  4. **Gestor de Fotos para `PHOTO_FRAME`:** Subir fotos desde el móvil/PC (el navegador las redimensiona en `<canvas>` cliente a `960×480` WebP/JPEG `< 180 KB` antes de enviarlas a `POST /api/photos`, ahorrando CPU y RAM al Echo Show 5, con límite de 20 fotos en `filesDir/photos/`).
  5. **Backup & Restore JSON:** Descargar y restaurar toda tu configuración (esferas, radios, entidades HA, alarmas, escenas, ubicación) en un clic.

---

## 3. Plan de Implementación por Fases (Rebanadas Verticales Verificables)

Cada fase termina compilando limpio con `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug` y tests unitarios JUnit4 en JVM.

---

### Fase 1: Optimizaciones `checkers`, Backlight Nocturno, Ubicación Clima y Skins 2.0
**Meta:** Reducir wakeups/allocations en Standby a cero, mejorar el modo noche real en el panel IPS LCD, desbloquear ubicación dinámica del clima (con curva horaria 12h) y elevar el motor de temas a 15 Skins en toda la app.

- [ ] **1.1 Tick Adaptativo 0-Alloc + Brillo Hardware IPS LCD + `OutputRmsMeter`**
  - Refactorizar el bucle de reloj de `EchoMuseOverlayHost.kt` para cachear `ForecastDayUi`, eliminar asignaciones por segundo y dormir hasta el borde de minuto cuando la esfera activa no muestre segundero.
  - Conectar `nightDimEnabled` al `window.attributes.screenBrightness = 0.01f` en `MainActivity.kt`.
  - Crear `OutputRmsMeter.kt` e integrarlo con la reproducción de voz de Muse y `StageVisualizerView`.
- [ ] **1.2 Clima Dinámico (`OpenMeteoClient` 12h + Geocoding + Sync `zone.home` HA)**
  - Añadir coordenadas, ciudad y serie horaria de 12 horas (`temperature_2m`, `precipitation_probability`) a `OpenMeteoClient.kt` + `IntegrationSettings.kt`.
  - Sincronizar latitud/longitud desde Home Assistant cuando `weatherUseHaLocation` esté activo.
- [ ] **1.3 `ClockThemeEngine` (15 Skins) y Unificación de Paleta en Paneles**
  - Añadir `BRAUN_DARK`, `BRAUN_LIGHT`, `MCINTOSH`, `NIXIE_AMBER`, `VFD_TEAL`, `TERMINAL_CRT`, `NORDIC` y `TOKYO_NIGHT` + cálculo astronómico ligero de elevación solar 24h.
  - Aplicar `ThemePalette` dinámico a `QuickDrawerView`, `FocusPanelView` y `NowPlayingView`.
- **Verificación:** Tests unitarios `ClockThemeEngineTest`, `OpenMeteoClientTest` (serie horaria + geocoding) y validación de 0 allocs en el bucle de Standby.

---

### Fase 2: Las 16 Esferas de Reloj en Canvas Puro (`RetroKinetic` + `ModernAmbient`)
**Meta:** Duplicar el catálogo de relojes con estética de primer nivel y coste mínimo de RAM/CPU.

- [ ] **2.1 Mejoras en `StandbyClockView`: `FLIP` 3D Animado y `ANALOG` *Sweep* Mecánico**
  - Añadir animación física de caída de paleta de `340 ms` en `drawFlip` al cambiar minuto/hora y modo segundero continuo opcional en `drawAnalog`.
- [ ] **2.2 `RetroKineticClockDrawer.kt` (`VU_METER`, `NIXIE`, `SPLIT_FLAP`)**
  - Implementar en `Canvas` 0-alloc las agujas balísticas Hi-Fi reactivas a `OutputRmsMeter` / música, los tubos Nixie multicapa con shaders cacheados y el tablero mecánico Split-Flap con animación de paso de letras al cambiar minuto/mensaje.
- [ ] **2.3 `ModernAmbientClockDrawer.kt` (`SOLAR_HORIZON`, `WORD_CLOCK` ES/EN, `PIXEL_MATRIX`, `EDITORIAL`, `PHOTO_FRAME`)**
  - Implementar el horizonte solar 24h, la matriz de palabras bilingüe ES/EN con puntos de minuto, la pantalla LED `64×32` con iconos animados y ticker, la vista Editorial tipo `TRMNL` con curva de 12h y el marco fotográfico `RGB_565` con rotación desde `filesDir/photos/`.
- **Verificación:** Tests unitarios del motor de palabras `WordClockLayoutTest` (todas las franjas horarias en ES y EN), cálculo solar y compilación limpia sin warnings de Lint.

---

### Fase 3: UX Táctil Semántica, HUD Auto-Ocultable, *Face & Skin Studio* y `NowPlaying 2.0`
**Meta:** Transformar la experiencia diaria al mirar y tocar el Echo Show 5.

- [ ] **3.1 Pantalla Limpia, Zonas Semánticas, `StandbyHudBarView` y `WeatherDetailSheetView`**
  - Retirar la barra fija permanente en Standby y activar detección de zonas táctiles (Orbe Muse, Clima → `WeatherDetailSheetView`, Píldora `♫` → `NowPlayingView`, Alarma → Alarmas, zona neutra → `StandbyHudBarView` auto-ocultable tras 6 s) + switch en Ajustes para modo toque clásico.
  - Añadir transición suave (`180 ms`) + indicador de puntos al hacer `Swipe ↔` entre esferas habilitadas, más píldora flotante de cuenta atrás cuando haya un Timer activo.
- [ ] **3.2 `FaceStudioOverlayView` (`Long-Press` / `Swipe ↑`)**
  - Construir el selector visual en vivo con miniaturas Canvas reales de las 16 esferas, toggle de visibilidad en carrusel y selector instantáneo de los 15 skins.
- [ ] **3.3 `NowPlayingView 2.0` (Carátulas HA + Progreso Interpolado + Volumen `−/+`)**
  - Implementar descarga segura `RGB_565` `256×256` con caché de `entity_picture` en `HomeAssistantClient.kt`, lectura/interpolación de `media_position` / `media_duration` y botones `Vol −` / `Vol +` conectados a `HaMediaController` y `AudioManager`.
- **Verificación:** Tests unitarios de interpolación de progreso multimedia, validación de URLs de `entity_picture` y navegación fluida entre las 16 esferas.

---

### Fase 4: `QuickDrawer 2.0` (Domótica Rica HA, Switch de Alarmas, Multi-Timers y Radio Browser)
**Meta:** Controlar luces, clima, persianas, sensores, alarmas, timers de cocina/escritorio y miles de emisoras a un toque.

- [ ] **4.1 Controles Domóticos Avanzados en `HomeAssistantClient` y `QuickDrawerView`**
  - Parsear atributos de `light`, `climate`, `cover` y `sensor` en `HomeAssistantClient.kt` y añadir métodos `setLightBrightness`, `setLightColorTemp`, `setClimateTemperature` y `controlCover`.
  - Renderizar badges de sensores en cabecera, sliders táctiles de brillo con debounce para luces, botones `−/+ 0.5°` para clima y `▲/■/▼` para persianas en `QuickDrawerView.kt`.
- [ ] **4.2 Switch `ON/OFF` de Alarmas + Timers Rápidos a 1 Toque**
  - Añadir `enabled: Boolean = true` a `AlarmModels.kt` y `AlarmScheduler.setEnabled(...)`, mostrando un interruptor táctil junto a cada alarma en `QuickDrawerView` y `SettingsSheetView`.
  - Añadir fila de píldoras de timer rápido (`+1m`, `+3m`, `+5m`, `+10m`, `+15m`, `+30m`) con lista de timers activos.
- [ ] **4.3 Emisoras Editables + `RadioBrowserClient.kt`**
  - Persistir lista personalizada de emisoras en `IntegrationSettings` y añadir buscador en vivo contra `api.radio-browser.info` con preescucha `▶` y guardado `★` en favoritos.
- **Verificación:** Tests unitarios `AlarmEnabledToggleTest`, `HaRichControlsValidationTest` y `RadioBrowserParserTest`.

---

### Fase 5: Web Companion Local (`:8181`), Fotos y Pulido Final
**Meta:** Configurar todo el Echo Show 5 cómodamente desde el navegador del móvil o PC sin teclear en la pantalla de 5.5", con seguridad local estricta.

- [ ] **5.1 Endpoints REST Locales Seguros en `MetersHttpServer.kt` + PIN Temporal 15 min**
  - Añadir generación de PIN temporal de 6 dígitos (15 min) en `SettingsSheetView` (*Sistema → Web Companion*), manteniendo soporte Bearer con `metersKey`.
  - Implementar rutas autenticadas: `GET /` (`assets/web/companion.html`), `GET/POST /api/config` (secretos siempre enmascarados en lectura), `GET /api/ha/discover` (proxy local de descubrimiento de entidades HA), `GET/POST/DELETE /api/radios`, `GET/POST/DELETE /api/photos` (máx. 20 fotos `<= 256 KB` para `PHOTO_FRAME`) y `GET/POST /api/backup`.
- [ ] **5.2 `companion.html` (SPA Responsive Móvil/Desktop < 25 KB) + Strings ES/EN + Soak Check**
  - Construir la interfaz web limpia en HTML/CSS/JS vanilla (cero CDN externos para funcionar 100% offline en tu LAN) con redimensionado automático de fotos a `960×480` en `<canvas>` antes de subirlas.
  - Completar traducciones `values/strings.xml` y `values-es/strings.xml`, ejecutar suite completa de tests + Lint + build Debug/Release y verificar en el Echo Show 5 (`dumpsys meminfo io.echomuse.app < 38 MB PSS`).
