<p align="center">
  <img src="docs/images/echomuse-hero.webp" alt="EchoMuse — Compañero de voz Muse AI para Amazon Echo Show 5" width="100%">
</p>

<p align="center">
  <b>Dale una segunda vida a tu Amazon Echo Show 5 convirtiéndolo en tu pantalla inteligente con Muse AI.</b><br>
  Voz en tiempo real con "Hey Muse", relojes ambientales, despertador Sunrise offline, radio y control de Home Assistant en menos de 35 MB de RAM.
</p>

<p align="center">
  <img alt="Echo Show 5" src="https://img.shields.io/static/v1?label=Echo%20Show%205&message=960x480&color=58e4d3&style=flat-square&labelColor=1a1a1e">
  <img alt="Android 11+" src="https://img.shields.io/static/v1?label=Android&message=11%2B&color=8E8E93&style=flat-square&labelColor=1a1a1e">
  <img alt="Idiomas ES y EN" src="https://img.shields.io/static/v1?label=idiomas&message=ES%20%2F%20EN&color=8E8E93&style=flat-square&labelColor=1a1a1e">
  <img alt="Licencia MIT" src="https://img.shields.io/static/v1?label=licencia&message=MIT&color=8E8E93&style=flat-square&labelColor=1a1a1e">
  <img alt="Versión 0.2.0" src="https://img.shields.io/static/v1?label=versi%C3%B3n&message=0.2.0&color=8E8E93&style=flat-square&labelColor=1a1a1e">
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
| ![Ajustes de pantalla](docs/images/screenshots/settings-display.webp) | ![Ajustes de alarmas](docs/images/screenshots/settings-alarms.webp) |
| **Personalizable:** elige idioma (ES/EN), esfera, tema de color y modo Kiosk. | **Alarmas y temporizadores:** despertador offline con amanecer progresivo (*Sunrise*). |

- **Voz en directo con Muse** — activación manos libres con *"Hey Muse"* o tocando la pantalla, subtítulos en tiempo real y soporte para múltiples chats (*Side Chats*).
- **8 esferas de reloj y 6 temas** — *Muse Hub*, *Dashboard*, *Overlap*, *Flip*, *Analog*, *LCARS Pro*, *Night Red* y *Usage Meters*, con protección *anti burn-in* para pantallas siempre encendidas.
- **Home Assistant integrado** — controla tus luces y enchufes desde el panel lateral rápido (*Quick Drawer*) o pídeselo directamente por voz a Muse.
- **Despertador Sunrise offline** — alarmas y temporizadores locales que siguen sonando aunque se caiga el Wi-Fi, con amanecer progresivo 20 minutos antes y botones grandes de *Detener / Posponer*.
- **Tiempo a 7 días** — previsión automática con **Open-Meteo** (sin necesitar clave API) o desde tu entidad de clima de Home Assistant.
- **Radio por Internet y Now Playing** — emisoras en directo con pausa automática al hablar con Muse y controles en pantalla.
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

## Próximos pasos (en desarrollo)

- **Modo Focus / Pomodoro** — bloques de 25/50 minutos en pantalla con silencio automático de llamadas entrantes.
- **Briefing matutino con Muse** — resumen automático al apagar la alarma con tu tiempo, tareas y podcasts.
- **Controles avanzados en el Panel rápido** — brillo de luces, escenas y más controles de Home Assistant a un toque.

---

## Agradecimientos e inspiración

EchoMuse existe gracias al trabajo de la comunidad open source. Este proyecto parte de o se inspira directamente en los siguientes repositorios:

- **[nuitsjp/echo-muse](https://github.com/nuitsjp/echo-muse)** y **[nuitsjp/muse-gadget-android](https://github.com/nuitsjp/muse-gadget-android)** — Base técnica del proyecto y SDK de Muse para Android (emparejamiento BLE, enlace precalentado `Noise_XX`, voz en tiempo real Opus 24 kHz y detección local de *"Hey Muse"*).
- **[HuskerMinion/techo5](https://github.com/HuskerMinion/techo5)** — Inspiración para el diseño de las esferas (*Overlap*, *Flip*, *Dashboard*, *Night Red*), paletas de color, *Sunrise Alarm*, *Now Playing* y el trabajo pionero sobre el hardware del Echo Show 5 Gen 1 (`checkers`).
- **[wobsoriano/hey-muse](https://github.com/wobsoriano/hey-muse)** — Inspiración para la pantalla de métricas *Usage / Meters* (`POST :8181/meters`) y la presencia visual de Muse.
- **[hypery11/muse-gadget-everywhere](https://github.com/hypery11/muse-gadget-everywhere)** — Inspiración para las alarmas offline, llamadas entrantes de Muse (`call.request`), tarjetas táctiles interactivas (`screen.show`), salvapantallas `DreamService` e integración con Home Assistant.
- **[meta/muse-gadget-sdk](https://github.com/meta/muse-gadget-sdk)**, **[Open-Meteo](https://open-meteo.com/)**, **[libopus](https://opus-codec.org/)**, **[PyTorch ExecuTorch](https://github.com/pytorch/executorch)**, **[Espressif esp-nn](https://github.com/espressif/esp-nn)** y **[ESPHome esp-micro-speech-features](https://github.com/esphome/esp-micro-speech-features)** — Piezas clave que hacen posible la voz, el wake-word local y el tiempo sin dependencias pesadas.

---

## Licencia

Distribuido bajo licencia **MIT**. Ver [LICENSE](LICENSE) y [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
