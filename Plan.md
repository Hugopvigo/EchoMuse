# EchoMuse — Análisis Técnico y Plan de Implementación (`Echo Show 5 Gen 1` · Android 11+)

> **Decisiones de Diseño Cerradas:**
> - **Identificador limpio desde cero:** `applicationId = "io.echomuse.app"` (con keystore local persistente para actualizar con `adb install -r` sin perder nunca el pairing BLE).
> - **Plataforma mínima:** **Android 11+ (`minSdk = 30`, LineageOS 18.1+)** — APIs modernas limpias sin código legado de Android 9/10.
> - **Hardware de referencia principal:** **Amazon Echo Show 5 Gen 1 (`checkers` / `H23K37`)** — **1 GB de RAM**, MediaTek MT8163 (4× Cortex-A53 @ 1.3 GHz), GPU Mali-T720, pantalla `960×480`, 2 micrófonos (`TLV320AIC3101` + FPGA), códec `RT5616` + jack 3.5 mm, sensor de luz `Solteam JSA1214`. (Funciona igualmente en Show 5 Gen 2 `cronos`, Show 8 y tablets Android 11+).
> - **Prioridad nº 1 — Latencia de Voz:** Igual o **menor** que `nuitsjp/echo-muse`, conservando su sesión `Noise_XX` precalentada + `RealtimeVoiceCall` Opus a 24 kHz y aplicando **6 optimizaciones específicas** de red, hilo de audio, cero-GC y ganancia de micro para `checkers`.
> - **Música y Spotify:** Vía **Home Assistant (`media_player` / Spotify / Music Assistant)** + control reactivo `MediaSession` de Android + Radio HTTP nativa (**0 MB de sobrecoste de Spotify en el Echo Show**; Spotify Connect local queda descartado del core como accesorio opcional futuro).

---

## 1. Análisis de los 4 Proyectos y Por Qué Esta Combinación Gana en 1 GB de RAM

| Proyecto | Qué aporta a nuestro proyecto | Qué descartamos (y por qué) |
| :--- | :--- | :--- |
| **[`nuitsjp/echo-muse`](https://github.com/nuitsjp/echo-muse)** + **[`muse-gadget-android`](https://github.com/nuitsjp/muse-gadget-android)** | **Base del fork.** Kotlin puro + Android `View`/`Canvas` (0 Compose, 0 AppCompat), ~22 MB RAM. Protocolo oficial `muse-gadget-sdk`: BLE Pairing v5, `Noise_XX`, **sesión de voz precalentada (`PrewarmedVoiceLink`)**, `RealtimeVoiceCall` Opus 24 kHz bidireccional, wake-word nativo `"Hey Muse"` (`libmuse_wakeword.so` con `PreRollFrameBuffer`) y `AvatarSync` oficial. | Su UI es muy básica (un solo reloj), no tiene alarmas offline, ni llamadas entrantes de Muse, ni integración con Home Assistant, y tiene pequeñas ineficiencias de GC/earcons en el bucle de audio que optimizaremos. |
| **[`HuskerMinion/techo5`](https://github.com/HuskerMinion/techo5)** | **Diseño visual, UX táctil y hallazgos hardware de `checkers`.** Relojes (*Overlap, Flip, Dashboard, Red Night*), skins, *Sunrise Alarm* (amanecer 20 min antes), pantalla *Now Playing* con carátula, clima de Home Assistant, gestos táctiles de borde y mapa exacto de quirks del Echo Show 5 Gen 1. | Sustituye Android por Alpine Linux en Go y no soporta el protocolo `RealtimeVoiceCall` / WebRTC oficial de Muse. Portaremos sus pantallas a `Canvas` nativo Android sin peso. |
| **[`wobsoriano/hey-muse`](https://github.com/wobsoriano/hey-muse)** | **Pantalla *Usage / Meters*** (`POST :8181/meters` con Bearer token para ver barras de uso de Claude Code / servidores) y presencia visual del personaje Muse en los turnos. | **Su pipeline de voz es lento (7–11 s de retardo)**: graba un WAV de hasta 60 s, lo sube como nota de voz, espera el texto completo y usa TTS externo (OpenAI o SVOX Pico). Nosotros usamos **Opus streaming en tiempo real (< 1 s)**. |
| **[`hypery11/muse-gadget-everywhere`](https://github.com/hypery11/muse-gadget-everywhere)** | **Alarmas offline (`Alarms.kt`)**, **llamadas entrantes de Muse (`IncomingCall.kt` / `call.request`)**, **tarjetas interactivas con botones (`screen.show`)**, **`StandbyDream` (`DreamService`)**, **integración Home Assistant (`home.states`, `home.call`, WebSocket `state_changed`)**, cola de eventos y escenas locales. | **Descartamos por completo CPython 3.11/3.13 embebido, SQLite pesado y OCR/ML** (~120–160 MB RAM extra, mortal para el 1 GB del Show 5 Gen 1). Reescribimos las ~200 líneas de HA/eventos en **Kotlin con corrutinas (~3 MB RAM)**. |

---

## 2. Ingeniería de Latencia de Voz (Objetivo: Igualar o Superar a `echo-muse`)

Tras auditar `AudioCaptureLoop.kt`, `LinkCoordinator.kt`, `EchoMuseService.kt` y `AndroidAudioEngine.kt` de `nuitsjp/echo-muse`, así funciona su ruta crítica hoy y **dónde ganamos milisegundos reales en el Echo Show 5 Gen 1 (`checkers`)**:

```mermaid
sequenceDiagram
    participant Mic as Mic 24kHz (AudioCaptureLoop)
    participant WW as libmuse_wakeword.so (JNI)
    participant Link as PrewarmedVoiceLink (Noise_XX)
    participant Muse as Muse Cloud VM (Opus 24kHz)
    participant Spk as AudioTrack Low-Latency

    Note over Mic,Link: En Standby: LinkSession Noise_XX YA abierta + Wi-Fi Low-Latency Lock activo
    Mic->>WW: Frame PCM 20ms (0 allocs + Preamp Gain checkers)
    WW-->>Mic: "¡Hey Muse!" detectado (T + 0 ms)
    Mic->>Spk: Earcon Wake pre-cargado (MODE_STATIC warm, 0 Binder lag)
    Mic->>Link: takePrewarmedVoiceLink() -> 0 ms DNS/TLS/Noise handshake!
    Mic->>Muse: Envía PreRollFrameBuffer + voz en vivo (Opus 24kHz)
    Muse-->>Spk: Primer chunk de audio respuesta + TranscriptDelta en vivo
    Note over Link,Muse: Al colgar (T_end + 300ms): re-precalienta siguiente LinkSession en background
```

### Las 6 Optimizaciones de Latencia y Audio para `checkers` (Gen 1)

1. **Sesión `Noise_XX` Precalentada Instantánea (`LinkCoordinator`) + Re-warm en 300 ms:**
   - Conservamos intacto el mecanismo estrella de `echo-muse`: mientras el reloj está en Standby, mantiene una segunda `LinkSession` (`appId = "hatch-web"`, `registerDevice = false`) con el handshake criptográfico `Noise_XX` y el WebSocket ya abiertos. Al decir `"Hey Muse"`, ahorra **600–1.200 ms** de conexión.
   - **Mejora:** Re-precalentar una nueva sesión a los **300 ms** de colgar una llamada (en vez de esperar varios segundos) para que dos preguntas seguidas tengan también **0 ms de handshake**.
2. **`WifiManager.WifiLock(WIFI_MODE_FULL_LOW_LATENCY)` Permanente en Corriente:**
   - El chip MediaTek MT7668 SDIO del Echo Show 5 entra en ahorro de energía Wi-Fi (PSM / DTIM sleep) en LineageOS 18.1, añadiendo **80–220 ms de latencia** al primer paquete tras estar en reposo y jitter en los paquetes Opus. Como el Echo Show trabaja enchufado a red eléctrica, mantener `WIFI_MODE_FULL_LOW_LATENCY` elimina ese retardo de raíz.
3. **Bucle de Captura 24 kHz *Zero-Allocation* (`AudioCaptureLoop`) + Prioridad `URGENT_AUDIO`:**
   - En `echo-muse` original, cada frame de 20 ms (50 veces/seg) ejecuta `pcmBytes.all { it == 0.toByte() }` y `ByteBuffer.wrap(pcmBytes)...asShortBuffer()`, generando miles de objetos por minuto y pausas del Garbage Collector de Android (muy notables en 1 GB de RAM).
   - **Mejora:** Conversión Little-Endian `ByteArray → ShortArray` en bucle primitivo sin asignar un solo objeto en heap + `Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)` en captura y reproducción para que ninguna animación de UI ni mensaje de Home Assistant compita jamás con la voz.
4. **Preamplificador Digital Configurable (`+0 dB` a `+15 dB` con *soft-limiter*) para `checkers`:**
   - En LineageOS 18.1 sobre Echo Show 5 Gen 1 (`checkers`), el HAL entrega el micrófono crudo sin la ganancia propietaria de Amazon (se escucha más bajo de lejos). Añadimos ganancia digital en entero fijo con limitador suave antes de `WakeWordDetector` y `RealtimeVoiceCall`, más activación condicional de `AcousticEchoCanceler` / `NoiseSuppressor` si el HAL los expone.
5. **Earcons Pre-construidos + Ventana de Mute Reducida + Anti-Pop `RT5616`:**
   - `echo-muse` crea y destruye un `AudioTrack` nuevo por Binder IPC en cada pitido (`40–110 ms`) y silencia el micro `340 ms + 190 ms = 530 ms`, pudiendo comerse la primera palabra si hablas seguido (`"Hey Muse qué hora es"`).
   - **Mejora:** Mantener los `AudioTrack` estáticos pre-inicializados con `PERFORMANCE_MODE_LOW_LATENCY`, acortar el earcon de wake a ~120 ms (reduciendo la guarda de mute a <150 ms) y gestionar el despertar del amplificador `RT5616` de `checkers`.
6. **`RealtimeVoiceCall` + Avatar Local como Ruta Rápida por Defecto en 1 GB RAM:**
   - En `checkers` (1 GB RAM), el modo por defecto será **Voz Realtime Opus (`RealtimeVoiceCall`) + Avatar oficial sincronizado local (MP4/Canvas)**, que evita levantar ICE/STUN + decodificador H.264 en vivo en cada turno (ahorrando ~200–400 ms de negociación de vídeo y ~12 MB de buffers `MediaCodec`), dejando `RealtimeVideoCall` H.264 como opción activable con un toque en Ajustes.

---

## 3. Peculiaridades Hardware del Echo Show 5 Gen 1 (`checkers`) Contempladas

1. **Presupuesto estricto de RAM (< 35 MB PSS total):**
   - **0 Jetpack Compose, 0 AppCompat, 0 Material Components, 0 OkHttp/Retrofit, 0 Room, 0 Python, 0 Librespot.**
   - Solo `kotlinx-coroutines-android` + `muse-gadget-android` (`media-rtc` + `wakeword`) + APIs nativas de Android 11 (`java.net.HttpURLConnection` / `java.net.http` o cliente WebSocket ligero sobre `SSLSocket`, `Canvas`, `SharedPreferences`, `JSONObject`).
   - Imágenes de fondo/tarjetas/carátulas siempre sub-muestreadas con `inSampleSize` al tamaño exacto del hueco (`<= 960×480`) en formato `Bitmap.Config.RGB_565` (2 bytes/píxel = máx. 0,9 MB) y recicladas al salir de pantalla.
2. **Botón físico Mute / Privacidad y Keylayout en `checkers` vs `cronos`:**
   - En Gen 1 (`checkers`) el botón mute actúa sobre el latch hardware `amazon-gating` (corta alimentación a micros y enciende LED rojo; en algunas builds de LineageOS 18.1 mapea pulsación corta a `POWER`). Nuestro script de despliegue detectará `ro.product.device` (`checkers` o `cronos`), aplicará el keylayout adecuado (`WAKEUP` en lugar de bloquear pantalla) y `AudioCaptureLoop` detectará el mute físico por flujo de ceros PCM en 600 ms mostrando el icono rojo de micro silenciado.
3. **Salida de Audio Dual (`checkers` tiene altavoz interno `RT5616` + jack 3.5 mm):**
   - Respeto automático del enrutamiento de audio de Android 11 cuando conectas un altavoz externo por jack 3.5 mm o auriculares Bluetooth.
4. **Sensor de Luz Ambiental (`Solteam JSA1214`):**
   - Lectura de `Sensor.TYPE_LIGHT` con histéresis de 15 s para entrar y salir solo del **Modo Noche Rojo (`NightRedClockView`)** al apagar la luz de la habitación.

---

## 4. Arquitectura y Estructura Limpia del Proyecto (`io.echomuse.app`)

```text
EchoMuse/
├── Plan.md
├── settings.gradle.kts                # Google, MavenCentral y JitPack (restringido a muse-gadget-android)
├── build.gradle.kts
├── gradle.properties                  # R8 fullMode, JVM args, non-transitive R classes
├── scripts/
│   ├── deploy-echomuse.ps1            # Build + install -r -g + appops overlay/settings/notif-listener por ADB
│   ├── set-sdk-token.ps1              # Inyección rápida de token mgst_ + apertura ventana BLE 10 min
│   ├── send-meters.py                 # Envío de métricas (ej. Claude Code statusLine) a POST :8181/meters
│   └── keylayout/
│       ├── gpio-privacy-button.kl     # Echo Show 5 Gen 2 (cronos)
│       └── amazon-gating-checkers.kl  # Echo Show 5 Gen 1 (checkers)
└── app/
    ├── build.gradle.kts               # namespace/applicationId = "io.echomuse.app", minSdk = 30, compileSdk = 35
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/io/echomuse/app/
        │   │   ├── audio/
        │   │   │   ├── LowLatencyEarcons.kt       # AudioTracks MODE_STATIC precalentados (wake, ready, end)
        │   │   │   ├── MicPreampProcessor.kt      # Conversión PCM 0-alloc + ganancia +0..+15dB soft-clip (checkers)
        │   │   │   └── RadioStreamPlayer.kt       # Radio HTTP/AAC/MP3 nativa con auto-duck en Hey Muse
        │   │   ├── alarms/
        │   │   │   ├── AlarmModels.kt             # Alarm, Timer, cálculo TZ/DST y elapsedRealtime + BOOT_COUNT
        │   │   │   ├── AlarmScheduler.kt          # AlarmManager.setAlarmClock offline + JSON store
        │   │   │   ├── AlarmReceiver.kt           # BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED, disparo alarma
        │   │   │   └── AlarmRinger.kt             # Timbre progresivo (gentle wake), snooze 9m, timeout 10m
        │   │   ├── calls/
        │   │   │   └── IncomingCallController.kt  # call.request de Muse: timbre 45s, DND, micro OFF hasta aceptar
        │   │   ├── integrations/
        │   │   │   ├── HomeAssistantClient.kt     # REST (/api/states, /api/services) + WS (state_changed) en Kotlin
        │   │   │   ├── HaMediaController.kt       # Control Spotify / Music Assistant vía media_player.* de HA
        │   │   │   ├── EventStore.kt              # Cola 200 eventos, dedup 2s, forward a Muse side-chat (1/5s)
        │   │   │   ├── SceneRunner.kt             # Escenas locales offline por hora o evento
        │   │   │   └── MetersHttpServer.kt        # Servidor ligero :8181/meters con Bearer token (Usage clock)
        │   │   ├── media/
        │   │   │   └── MediaSessionTracker.kt     # NotificationListenerService reactivo + carátula 256x256 RGB_565
        │   │   ├── service/
        │   │   │   ├── EchoMuseService.kt         # Único ForegroundService + WifiLock LOW_LATENCY
        │   │   │   ├── EchoMuseUiState.kt         # StateFlow inmutable de toda la pantalla
        │   │   │   ├── AudioCaptureLoop.kt        # Hilo URGENT_AUDIO 24kHz + libmuse_wakeword.so + PreRoll
        │   │   │   ├── CallCoordinator.kt         # RealtimeVoiceCall / VideoCall + subtítulos + AvatarSync
        │   │   │   ├── LinkCoordinator.kt         # Noise_XX + PrewarmedVoiceLink (re-warm 300ms) + VM wake
        │   │   │   ├── ChatController.kt          # Gestión de side-chats (Main / habitaciones / eventos)
        │   │   │   ├── DeviceCommandHandler.kt    # Router tipado de comandos Muse + UI + Escenas
        │   │   │   ├── CommandPermissions.kt      # Flujo de permisos diferidos (2 min) al volver de Ajustes
        │   │   │   ├── AmbientLightController.kt  # Sensor JSA1214 -> Auto Night Red Mode
        │   │   │   └── BootReceiver.kt            # Arranque automático del servicio en LineageOS
        │   │   └── ui/
        │   │       ├── MainActivity.kt            # Gestos TECHO5 + Kiosk Home Launcher opcional
        │   │       ├── PerimeterFrameView.kt      # Marco perimetral luminoso animado (Listening/Thinking/Speaking)
        │   │       ├── StageVisualizerView.kt     # Barras de voz RMS + Avatar Muse MP4/H.264 + Subtítulos
        │   │       ├── clocks/
        │   │       │   ├── ClockThemeEngine.kt    # Skins TECHO5 + interpolador Sunrise 20 min antes de alarma
        │   │       │   ├── StandbyClockView.kt    # Estilos: Overlap, Flip, Dashboard (Clima HA + Tarjeta), Night Red
        │   │       │   └── UsageMetersView.kt     # Barras de cuota estilo hey-muse
        │   │       ├── panels/
        │   │       │   ├── NowPlayingView.kt      # Carátula + progreso + controles MediaSession / HA MediaPlayer
        │   │       │   ├── InteractiveCardView.kt # screen.show con título, texto, imagen y botones interactivos
        │   │       │   ├── AlarmRingView.kt       # Pantalla completa DETENER / POSPONER (9 min)
        │   │       │   ├── IncomingCallView.kt    # Pantalla completa RESPONDER / RECHAZAR llamada de Muse
        │   │       │   ├── SettingsSheetView.kt   # Swipe↓ Ajustes por tarjetas laterales estilo TECHO5
        │   │       │   └── QuickDrawerView.kt     # Swipe← Drawer (Favoritos HA, Spotify/Música HA, Radio, Alarmas)
        │   │       └── standby/
        │   │           ├── StandbyMotion.kt       # Micro-desplazamiento anti burn-in
        │   │           └── StandbyDreamService.kt # DreamService (salvapantallas Android opcional)
        │   └── res/
        │       ├── values/strings.xml             # Inglés
        │       └── values-es/strings.xml          # Español completo
        └── test/java/io/echomuse/app/             # Suite JUnit4 rápida en JVM
```

---

## 5. Catálogo de Comandos Muse (`LinkSession`)

| Categoría | Comandos registrados en Muse | Qué permiten hacer a Muse |
| :--- | :--- | :--- |
| **Sistema** | `echomuse.health`, `device.guide`, `audio.set_volume`, `display.set_brightness`, `sound.play` | Consultar RAM/estado, ajustar volumen/brillo y reproducir efectos MP3 de la VM de Muse. |
| **Side Chats** | `chat.list`, `chat.current`, `chat.switch`, `chat.create` | Separar conversaciones por sala/tema (ej. *"Crea un chat Cocina y úsalo desde la próxima llamada"*). |
| **Pantalla y Tarjetas** | `display.card`, `screen.show`, `screen.clear`, `screen.status`, `screen.page` | Mostrar tarjetas con texto, imagen y **botones pulsables**, fijar avisos en Standby o cambiar a Clima/Música/Meters. |
| **Wakeup y Alarmas** | `alarm.set`, `timer.set`, `alarm.list`, `alarm.delete`, `alarm.stop` | Despertador local offline con días de la semana, etiqueta y modo *Sunrise* 20 min antes + temporizadores. |
| **Llamadas Proactivas** | `call.request` (`reason`, `video`) | Que Muse haga sonar el Echo Show mostrando en pantalla por qué llama (el micro sigue apagado hasta pulsar *Responder*). |
| **Home Assistant** | `home.status`, `home.states`, `home.call` | Leer sensores/clima/estados y ejecutar servicios (`light.turn_on`, `scene.turn_on`, `script.*`, `climate.*`, etc.) con lista explícita y opt-in local. |
| **Música / Spotify (vía HA + Local)** | `media.play`, `media.pause`, `media.next`, `media.previous`, `media.now_playing`, `ha.media_play`, `radio.play`, `radio.stop` | Controlar `MediaSession` local, lanzar playlists/canciones de **Spotify / Music Assistant** a través del `media_player` de Home Assistant, o poner emisoras de radio directamente en el Echo Show. |
| **Eventos y Escenas** | `events.list`, `events.emit`, `automation.put`, `automation.list`, `automation.run`, `automation.delete` | Recibir eventos de sensores HA / botones de tarjetas / alarmas y programar rutinas locales offline. |

---

## 6. Plan de Implementación por Fases (Rebanadas Verticales Verificables)

Cada fase deja el proyecto compilando limpio (`.\gradlew.bat testDebugUnitTest lintDebug assembleDebug`), con tests unitarios pasando y listo para probar en el **Echo Show 5 Gen 1 (`checkers`)** por ADB.

---

### Fase 1: Núcleo Ultra-Rápido `io.echomuse.app` y Optimización `checkers` (Gen 1)
**Meta:** Tener el motor base de voz en tiempo real, wake-word `"Hey Muse"`, avatar oficial y emparejamiento BLE funcionando en tu Echo Show 5 Gen 1 con **latencia mínima** y `< 28 MB RAM`.

- [ ] **1.1 Scaffolding limpio `io.echomuse.app` (`minSdk = 30`, `compileSdk = 35`)**
  - Inicializar el repositorio Gradle en `c:\Users\Hugop\Dev\EchoMuse` partiendo de la arquitectura de `nuitsjp/echo-muse` bajo el paquete limpio `io.echomuse.app`, con keystore persistente local para actualizaciones `-r` sin perder el pairing.
  - Configurar `muse-gadget-android` (`media-rtc:v0.4.0` y `wakeword:v0.4.0`) + `kotlinx-coroutines-android`, habilitando R8/shrink en release y splits opcionales por ABI (`armeabi-v7a` / `arm64-v8a`).
- [ ] **1.2 Pipeline de Audio Baja Latencia y Ganancia `checkers`**
  - Implementar `MicPreampProcessor.kt`: conversión PCM 24 kHz Little-Endian **cero-allocations**, detección de mute hardware en la misma pasada y ganancia digital ajustable (`0 dB` a `+15 dB`, con preset recomendado `+6 dB` al detectar `Build.DEVICE == "checkers"`).
  - Elevar `AudioCaptureLoop` a `THREAD_PRIORITY_URGENT_AUDIO`, activar `WifiLock(WIFI_MODE_FULL_LOW_LATENCY)` en `EchoMuseService` y configurar `LinkCoordinator` con re-precalentamiento de `PrewarmedVoiceLink` a los `300 ms` de colgar.
  - Implementar `LowLatencyEarcons.kt` con `AudioTrack` `MODE_STATIC` pre-inicializados y ventana de mute reducida (`< 150 ms`).
- [ ] **1.3 Arranque Kiosk/Boot, Sensor de Luz `JSA1214`, Español y Script ADB `checkers`**
  - Añadir `BootReceiver`, `<activity-alias>` opcional de Home Launcher (modo Kiosk para no gastar RAM en Trebuchet/Launcher3 de LineageOS), `AmbientLightController` (`Sensor.TYPE_LIGHT`) y traducción completa `values-es/strings.xml`.
  - Crear `scripts/deploy-echomuse.ps1` y `scripts/set-sdk-token.ps1` adaptados a `io.echomuse.app` y al keylayout del botón mute en `checkers`.
- **Verificación en el Echo Show 5 Gen 1:** Emparejar BLE con la app Muse, medir tiempo desde fin de `"Hey Muse"` hasta estado `LISTENING` (`adb logcat -s EchoMuseChat:I`) y comprobar `adb shell dumpsys meminfo io.echomuse.app` (`< 30 MB PSS`).

---

### Fase 2: Wakeup, Alarmas Offline con *Sunrise* y Llamadas Entrantes de Muse
**Meta:** Despertador de mesilla 100% autónomo (funciona sin Wi-Fi ni Muse) con amanecer visual de TECHO5 y soporte de llamadas entrantes proactivas `call.request`.

- [ ] **2.1 `AlarmScheduler`, `AlarmReceiver` y Persistencia Exacta**
  - Implementar alarmas recurrentes/únicas (`HH:MM`, `days`, `label`, `sunrise`) con `AlarmManager.setAlarmClock` y timers con `elapsedRealtime` + `BOOT_COUNT`.
  - Reprogramación automática tras reinicio, actualización de APK o cambio de hora/zona horaria; registro de `alarm.missed` si estuvo apagado >10 min.
- [ ] **2.2 `AlarmRinger`, `AlarmRingView` y *Sunrise Pre-Alarm***
  - Timbre con subida progresiva de volumen (*gentle wake* 30 s), pantalla táctil gigante **DETENER / POSPONER (9 min)**, parada con botón físico y comandos Muse `alarm.set/list/delete/stop` y `timer.set`.
  - Motor *Sunrise*: 20 min antes de una alarma con amanecer, el reloj ilumina progresivamente la habitación de rojo oscuro a ámbar/dorado cálido.
- [ ] **2.3 `IncomingCallController` + `IncomingCallView` (`call.request`)**
  - Timbre de 45 s cuando Muse solicita hablar contigo mostrando el `reason` en pantalla, respetando DND y alarmas, con **micrófono estrictamente cerrado hasta pulsar Responder**, cooldowns anti-molestia y eventos `call.answered/declined/missed`.
- **Verificación:** Tests unitarios de cálculo de alarmas/DST + prueba real en `checkers` con Wi-Fi apagado y prueba de `call.request` desde Muse.

---

### Fase 3: Interfaz Gráfica TECHO5 + Hey-Muse, Gestos y Tarjetas Interactivas
**Meta:** Dar el salto visual completo en `960×480` usando únicamente `View` y `Canvas` de alto rendimiento (cero Compose, cero fugas de Bitmaps).

- [ ] **3.1 `ClockThemeEngine` y Estilos de Reloj TECHO5 en Canvas**
  - Relojes intercambiables con swipe horizontal: **Overlap** (bicolor superpuesto), **Flip** (láminas retro), **Dashboard** (2 columnas: reloj + clima HA + próxima alarma + aviso/tarjeta Muse) y **Night Red** (`#CC1100` sobre negro puro para oscuridad total).
  - Paletas/Skins: *Obsidian, Synthwave, Linen, Paper, Prairie, LCARS* + micro-movimiento anti burn-in (`StandbyMotion`).
- [ ] **3.2 `UsageMetersView` (de `wobsoriano/hey-muse`)**
  - Reloj/panel de métricas alimentado por `MetersHttpServer` (`POST http://<ip-echo>:8181/meters` con Bearer token, apagado por defecto hasta activarlo en Ajustes) + `scripts/send-meters.py` compatible con Claude Code.
- [ ] **3.3 `InteractiveCardView` (`screen.show`) y `StandbyDreamService`**
  - Tarjetas enviadas por Muse con título, texto, imagen escalada en `RGB_565` (`<= 480×320`), `ttl_s` y **botones táctiles** que emiten eventos al pulsarlos, más resumen en Standby (`LastCard`) y `DreamService` opcional.
- [ ] **3.4 Navegación Táctil TECHO5 (`SettingsSheetView` + `QuickDrawerView`)**
  - Swipe↓ desde arriba: panel de Ajustes con categorías laterales grandes (*Pantalla, Audio/Ganancia Micro, Alarmas, Home Assistant, Muse*).
  - Swipe← desde la derecha: Drawer rápido (*Controles HA, Música/Spotify HA & Radio, Alarmas*).
- **Verificación:** 60 fps fluidos en `checkers`, inspección `dumpsys gfxinfo` y `dumpsys meminfo` confirmando que no sube de ~35 MB PSS tras cambiar entre todos los relojes y mostrar tarjetas con imágenes.

---

### Fase 4: Integración Bidireccional con Home Assistant, Música/Spotify vía HA y Radio
**Meta:** Unir Muse, la pantalla del Echo Show y tu música/Spotify a través de **Home Assistant** (sin binarios pesados en el Echo Show).

- [ ] **4.1 `HomeAssistantClient` en Kotlin Puro (REST + WebSocket)**
  - Configuración local de URL + Long-Lived Access Token (con bloqueo de redirecciones HTTP/WS para proteger el token).
  - Comandos Muse: `home.status`, `home.states(entity_id)` y `home.call(domain, service, entity_id, data)` (protegido por switch local *"Permitir acciones en HA"* y validación de `entity_id` explícitos).
  - WebSocket `state_changed` suscrito solo a las entidades elegidas: actualiza al instante el **Clima** (`weather.*`), los interruptores del **Quick Drawer** y el reproductor multimedia seleccionado.
- [ ] **4.2 Música y Spotify vía Home Assistant (`HaMediaController`) + `MediaSessionTracker` + `NowPlayingView`**
  - Vincular uno o varios `media_player.*` de Home Assistant (Spotify, Music Assistant, altavoz conectado al jack 3.5 mm o grupo del salón):
    - `NowPlayingView` (estilo TECHO5) muestra automáticamente título, artista, estado, controles táctiles (Prev / Play-Pause / Next / Volumen) y carátula (`entity_picture` de HA o `MediaSession` local escalada a `256×256` `RGB_565`).
    - Comando `ha.media_play(media_content_id, media_content_type, entity_id)` para que puedas pedir a Muse: *"Pon mi playlist de jazz de Spotify en el despacho"* y Muse lo lance directamente por Home Assistant.
  - Añadir `RadioStreamPlayer` (`radio.play` / `radio.stop`) usando el `MediaPlayer` nativo de Android para escuchar emisoras de radio directamente por el altavoz del Echo Show con **auto-duck / pausa instantánea** cuando dices `"Hey Muse"`.
- [ ] **4.3 `EventStore`, Escenas Offline (`SceneRunner`) y Estado hacia HA**
  - Cola acotada de 200 eventos con deduplicación (2 s) y reenvío opcional a un side-chat de eventos en Muse (máx. 1 cada 5 s) para que Muse reaccione a eventos de tu casa o botones de tarjetas.
  - Escenas offline `automation.put/list/run/delete` + envío opcional por webhook a Home Assistant del estado del Echo Show (`call_phase`, `alarm_sounding`, `mic_muted`, `next_alarm`) para que HA pueda bajar la música de la habitación automáticamente mientras hablas con Muse.
- **Verificación:** Ver clima real y carátula de Spotify desde HA en el Echo Show 5 Gen 1, lanzar música y encender/apagar luces por voz con Muse y desde el Drawer táctil.

---

### Fase 5: Endurecimiento 24/7 en el Echo Show 5 Gen 1 (Soak Test)
**Meta:** Dejar el dispositivo funcionando como un electrodoméstico sólido que no se degrada tras semanas encendido.

- [ ] **5.1 Parada estricta de animaciones ocultas y auditoría de recursos**
  - Asegurar que ningún `View` ejecute `postInvalidateDelayed` cuando `onVisibilityChanged` no sea visible, cuando haya un overlay encima o con la pantalla atenuada/apagada.
  - Comprobar reconexión limpia de `LinkSession` + WebSocket de Home Assistant tras cortes de Wi-Fi o reinicio del router.
- [ ] **5.2 Prueba de estabilidad y latencia en hardware real (`checkers`)**
  - Verificar en tu Echo Show 5 Gen 1:
    1. `TOTAL PSS < 38 MB` sostenido tras decenas de llamadas, alarmas y cambios de canción.
    2. Latencia desde wake-word hasta escucha activa consistente gracias a `PrewarmedVoiceLink` + `WIFI_MODE_FULL_LOW_LATENCY`.
    3. Sensibilidad del micro desde 2–3 metros ajustando el preamplificador digital de `checkers` y la pantalla de calibración de `"Hey Muse"`.
