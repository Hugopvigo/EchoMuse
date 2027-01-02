(() => {
  const dict = {
    es: {
      nav_preview: "Galería",
      nav_features: "Funciones",
      nav_changelog: "Changelog",
      nav_install: "Instalar",
      nav_guide: "Guía Echo Show 5",
      hero_kicker: "Diseñada para Amazon Echo Show 5 · Android 11+",
      hero_title: 'Tu Echo Show 5,<br><span class="text-gradient">renacido con Muse AI.</span>',
      hero_lead:
        'Convierte un Echo Show 5 con LineageOS en una pantalla inteligente rápida, privada y sin bloatware: nueva interfaz <strong>Obsidian Mint</strong>, <strong>Muse Dock</strong> con fondo dinámico y mini-reproductor de Spotify/Radio, voz y vídeo en directo con <strong>"Hey Muse"</strong>, 18 esferas con VU Meter real, Home Assistant y actualizaciones OTA automáticas.',
      cta_download: "Descargar APK v4.0.0",
      cta_release: "Ver novedades v4.0",
      spec_screen: "Pantalla nativa",
      spec_ram: "JVM Heap real",
      spec_voice: "Voz Opus 24 kHz",
      spec_lang: "Idioma integrado",
      preview_tag: "Capturas reales en hardware",
      preview_title: "Así se ve en un Echo Show 5 real",
      preview_sub:
        "Explora las esferas de reloj, las llamadas de voz y vídeo con Muse y los paneles táctiles Obsidian Mint directamente sobre el marco 960×480.",
      tab_mini_player: "Spotify Inline",
      tab_hud: "HUD Táctil",
      tab_full_avatar: "Avatar Grande",
      tab_voice: "Voz + Subtítulos",
      tab_now_playing: "Now Playing",
      tab_radio_live: "Radio en vivo",
      tab_drawer_ha: "Casa (HA)",
      tab_drawer_radio: "Panel Radio",
      tab_drawer_alarms: "Panel Alarmas",
      tab_studio: "Face Studio",
      tab_weather: "Tiempo 12h/7d",
      tab_settings_voice: "Ajustes · Voz",
      tab_settings_clocks: "Ajustes · Relojes",
      tab_settings_system: "Ajustes · Sistema",
      clocks_tag: "18 esferas · 15 paletas",
      clocks_title: "Catálogo de relojes en vivo",
      clocks_sub: "Desliza lateralmente en el Echo Show 5 o elige qué esferas rotan desde Face Studio.",
      features_tag: "Pensada para vivir 24/7 en tu mesa o mesilla",
      features_title: "Todo lo que importa, sin peso extra",
      f1_title: "Interfaz Obsidian Mint unificada (v4.0)",
      f1_desc:
        "Todos los menús, ajustes, paneles y overlays comparten un único sistema táctil (<code>EchoUiKit</code>): píldoras amplias (<code>≥ 46dp</code>), cierre circular uniforme, tarjetas agrupadas de <code>20dp</code>, tiles Voz/Vídeo, steppers circulares <code>−/+</code> y <code>PillSwitchView</code> en toda la app.",
      f2_title: "Muse Dock, Spotify y Radio",
      f2_desc:
        "Nueva esfera <strong>Muse Dock</strong> con fondo dinámico por hora/clima, dock circular de 5 accesos, botón <code>MUTE</code> cristal, mini-reproductor inline, carátulas en <em>Now Playing 2.0</em> y estado de emisora activa con <strong>Parar</strong> en 1 toque.",
      f3_title: "Voz, Vídeo H.264 y Avatar Grande",
      f3_desc:
        "Llamadas en modo <strong>Voz</strong> o <strong>Vídeo en directo</strong> persistente con decodificador H.264 dedicado, vista inmersiva <strong>Avatar Grande</strong> con botón <code>CC</code>, Acciones Rápidas, <code>MicGate</code> por <code>sysfs</code> y ducking al 35%.",
      f4_title: "Panel Rápido + Home Assistant",
      f4_desc:
        "Tarjetas Obsidian Mint con <code>PillSwitchView</code>, sliders de brillo y temperatura Kelvin, termostatos con steppers circulares <code>±0.5°</code>, persianas, sensores en vivo y temporizadores rápidos 2×3.",
      f5_title: "18 esferas, 15 skins y VU Meter real",
      f5_desc:
        "<em>Muse Dock</em>, <em>VU Meter Hi-Fi</em> con medición real del audio del sistema (Spotify, Radio y Bluetooth), <em>Nixie</em>, <em>Split-Flap</em>, <em>Solar Horizon</em>, <em>Word Clock</em> ES/EN, <em>Photo Frame</em> y vista previa en vivo 2:1.",
      f6_title: "OTA automática, Web Companion y seguridad endurecida",
      f6_desc:
        "Actualizaciones silenciosas desde GitHub Releases con hora programable, Web Companion local (<code>:8181</code>) con PIN de 6 dígitos, rate-limit y protección DNS rebinding, secretos en Android Keystore y APK release de <strong>2,30 MB</strong>.",
      cl_tag: "Historial de versiones",
      cl_title: "Changelog",
      cl_sub: "Evolución reciente de EchoMuse para Amazon Echo Show 5.",
      cl_400_title: "Interfaz Obsidian Mint, Muse Dock, VU Meter real y seguridad endurecida",
      cl_400_items:
        "<li><strong>Sistema de diseño Obsidian Mint (<code>EchoUiKit</code>):</strong> botones píldora táctiles (<code>≥ 46dp</code>), tarjetas agrupadas, cierre circular único, tiles Voz/Vídeo, steppers circulares <code>−/+</code> y <code>PillSwitchView</code> unificado en Ajustes, Panel Rápido, Face Studio, Tiempo, Now Playing, Focus y HUD.</li>" +
        "<li><strong>Muse Dock y multimedia:</strong> nueva esfera principal con fondo dinámico por hora y clima, dock circular de 5 accesos, mini-reproductor inline de Spotify/Radio, medición real de nivel musical (<code>MusicLevel</code>) en el <em>VU Meter</em> y estado activo con <code>■ Parar</code> en el Panel Rápido de Radio.</li>" +
        "<li><strong>Llamadas y vídeo:</strong> modo <strong>Avatar Grande</strong> sin subtítulos con botón rápido <code>CC</code>, modo Vídeo persistente tras reinicios y liberación exclusiva del decodificador H.264 (pausando <code>MuseRoomView</code> durante videollamadas).</li>" +
        "<li><strong>Actualizaciones OTA y seguridad:</strong> actualizador automático silencioso desde GitHub Releases, secretos en Android Keystore, PIN de propietario de 6 dígitos, rate-limit y protección contra DNS rebinding en Web Companion, endurecimiento de dominios HA/HTTPS y reducción de CPU en Standby.</li>",
      cl_350_title: "Ajustes con vista previa 2:1, QuickDrawer 2.0 y Web Companion",
      cl_350_items:
        "<li><strong>Ajustes con vista previa en vivo:</strong> previsualización 2:1 en tiempo real de esferas y paletas sin salir del menú.</li>" +
        "<li><strong>Home Assistant avanzado y Radio Browser:</strong> sliders de brillo/Kelvin, control de clima <code>±0.5°</code>, persianas, buscador de emisoras y <em>Now Playing 2.0</em> con Bluetooth AVRCP.</li>" +
        "<li><strong>Web Companion local (<code>:8181</code>):</strong> configuración desde móvil/PC con PIN temporal, subida de fotos y Backup/Restore JSON.</li>",
      cl_200_title: "Esferas ambientales, Modo Focus y despertador Sunrise offline",
      cl_200_items:
        "<li><strong>Esferas y paletas:</strong> introducción de 15 skins de color, Face Studio, <em>Night Red</em> anti burn-in y <em>Muse Stage</em> con expresiones.</li>" +
        "<li><strong>Productividad y alarmas:</strong> Modo Focus / Pomodoro con No Molestar y despertador local con amanecer progresivo <em>Sunrise</em>.</li>",
      videos_tag: "En acción",
      videos_title: "Vídeos y demos en el Echo Show 5",
      videos_sub:
        "Demostraciones reales de EchoMuse v4.0 corriendo en un Amazon Echo Show 5.",
      vid1_title: "EchoMuse v4.0 — Recorrido completo",
      vid1_desc: "Interfaz Obsidian Mint, Muse Dock, llamadas con Muse, Panel Rápido, Spotify, Radio y Home Assistant en directo.",
      vid2_title: "EchoMuse Clock v4.0 — Esferas y relojes",
      vid2_desc: "Recorrido por las 18 esferas ambientales, VU Meter real, Face Studio y paletas de color en el Echo Show 5.",
      install_tag: "En marcha en 2 minutos",
      install_title: "Instalación rápida por ADB",
      install_guide_hint:
        '¿Partes de un Echo Show 5 de fábrica? Sigue la <a href="guia-instalacion.html" style="color: var(--teal); text-decoration: underline; text-underline-offset: 3px;">guía completa paso a paso (desbloqueo + LineageOS + EchoMuse) →</a>',
      s1_title: "Descarga e instala la APK",
      s1_desc:
        "Conecta tu Echo Show 5 con LineageOS 18.1+ (Android 11+) por USB o ADB Wi-Fi e instala la última release firmada:",
      s2_title: "Configura Muse y Home Assistant",
      s2_desc:
        "Hazlo desde la propia pantalla táctil (<strong>⚙ Ajustes</strong>) o más cómodo desde tu PC con el asistente interactivo:",
      s3_title: "Vincula y disfruta",
      s3_desc:
        'Añade el dispositivo desde la app oficial de <strong>Muse</strong> en tu móvil y di <em>"Hey Muse"</em>. Las futuras versiones se actualizan encima sin perder tus datos.',
      cta_download_now: "Descargar EchoMuse v4.0.0",
      btn_copy: "Copiar",
      btn_copied: "¡Copiado!",
      credits_title: "Hecho sobre hombros de gigantes",
      credits_desc: "EchoMuse nace de y se inspira en proyectos increíbles de la comunidad open source:",
    },
    en: {
      nav_preview: "Gallery",
      nav_features: "Features",
      nav_changelog: "Changelog",
      nav_install: "Install",
      nav_guide: "Echo Show 5 Guide",
      hero_kicker: "Built for Amazon Echo Show 5 · Android 11+",
      hero_title: 'Your Echo Show 5,<br><span class="text-gradient">reborn with Muse AI.</span>',
      hero_lead:
        'Turn a LineageOS Echo Show 5 into a fast, private, bloat-free smart display: unified <strong>Obsidian Mint</strong> UI, <strong>Muse Dock</strong> with dynamic backdrop and inline Spotify/Radio player, real-time <strong>"Hey Muse"</strong> voice & video, 18 clock faces with a real VU Meter, Home Assistant, and automatic OTA updates.',
      cta_download: "Download APK v4.0.0",
      cta_release: "What's new in v4.0",
      spec_screen: "Native display",
      spec_ram: "Real JVM Heap",
      spec_voice: "24 kHz Opus voice",
      spec_lang: "Built-in switcher",
      preview_tag: "Real hardware screenshots",
      preview_title: "Running on a real Echo Show 5",
      preview_sub:
        "Explore the clock faces, Muse voice & video calls, and Obsidian Mint touch panels right inside the 960×480 frame.",
      tab_mini_player: "Spotify Inline",
      tab_hud: "Touch HUD",
      tab_full_avatar: "Large Avatar",
      tab_voice: "Voice + Captions",
      tab_now_playing: "Now Playing",
      tab_radio_live: "Live Radio",
      tab_drawer_ha: "Home (HA)",
      tab_drawer_radio: "Radio Drawer",
      tab_drawer_alarms: "Alarms Drawer",
      tab_studio: "Face Studio",
      tab_weather: "Weather 12h/7d",
      tab_settings_voice: "Settings · Voice",
      tab_settings_clocks: "Settings · Clocks",
      tab_settings_system: "Settings · System",
      clocks_tag: "18 faces · 15 palettes",
      clocks_title: "Live clock face gallery",
      clocks_sub: "Swipe sideways on your Echo Show 5 or pick which faces rotate in Face Studio.",
      features_tag: "Built to live 24/7 on your desk or nightstand",
      features_title: "Everything that matters, zero bloat",
      f1_title: "Unified Obsidian Mint UI (v4.0)",
      f1_desc:
        "Every menu, settings tab, drawer, and overlay shares one touch-first kit (<code>EchoUiKit</code>): generous pills (<code>≥ 46dp</code>), circular close buttons, grouped <code>20dp</code> cards, Voice/Video mode tiles, circular <code>−/+</code> steppers, and <code>PillSwitchView</code> everywhere.",
      f2_title: "Muse Dock, Spotify & Radio",
      f2_desc:
        "New <strong>Muse Dock</strong> face with time-of-day & weather dynamic backdrop, 5-icon quick dock, frosted <code>MUTE</code> pill, inline mini-player, <em>Now Playing 2.0</em> artwork, and 1-tap active station <strong>Stop</strong> state.",
      f3_title: "Voice, H.264 Video & Large Avatar",
      f3_desc:
        "Real-time <strong>Voice</strong> or persisted <strong>Live Video</strong> calls with exclusive H.264 hardware decoding, immersive <strong>Large Avatar</strong> view with 1-tap <code>CC</code> toggle, Quick Actions, <code>sysfs</code> <code>MicGate</code>, and 35% ducking.",
      f4_title: "Quick Drawer + Home Assistant",
      f4_desc:
        "Obsidian Mint cards with <code>PillSwitchView</code>, brightness & Kelvin sliders, circular <code>±0.5°</code> climate steppers, cover controls, live sensor badges, and 2×3 quick timers.",
      f5_title: "18 clock faces, 15 skins & real VU Meter",
      f5_desc:
        "<em>Muse Dock</em>, <em>Hi-Fi VU Meter</em> driven by live system audio (Spotify, Radio & Bluetooth), <em>Nixie</em>, <em>Split-Flap</em>, <em>Solar Horizon</em>, bilingual <em>Word Clock</em>, <em>Photo Frame</em>, and live 2:1 preview.",
      f6_title: "Auto OTA, Web Companion & hardened security",
      f6_desc:
        "Silent GitHub Releases OTA updater with scheduled hour, local Web Companion (<code>:8181</code>) with 6-digit PIN, rate-limiting & DNS rebinding protection, Android Keystore secrets, and a <strong>2.30 MB</strong> release APK.",
      cl_tag: "Release history",
      cl_title: "Changelog",
      cl_sub: "Recent evolution of EchoMuse for Amazon Echo Show 5.",
      cl_400_title: "Obsidian Mint UI, Muse Dock, real VU Meter & hardened security",
      cl_400_items:
        "<li><strong>Obsidian Mint design system (<code>EchoUiKit</code>):</strong> touch-first pills (<code>≥ 46dp</code>), grouped cards, unified circular close button, Voice/Video tiles, circular <code>−/+</code> steppers, and <code>PillSwitchView</code> across Settings, Quick Drawer, Face Studio, Weather, Now Playing, Focus, and HUD.</li>" +
        "<li><strong>Muse Dock & media:</strong> new flagship clock with time/weather dynamic backdrop, 5-icon quick dock, inline Spotify/Radio mini-player, live system audio level (<code>MusicLevel</code>) for the <em>VU Meter</em>, and live playing/<code>■ Stop</code> state in the Radio drawer.</li>" +
        "<li><strong>Calls & live video:</strong> distraction-free <strong>Large Avatar</strong> layout with 1-tap <code>CC</code> toggle, persisted Video mode across restarts, and exclusive H.264 decoder handoff (pausing <code>MuseRoomView</code> during video calls).</li>" +
        "<li><strong>OTA updates & security:</strong> silent GitHub Releases auto-updater, Android Keystore secrets, 6-digit Owner PIN, Web Companion rate-limit & DNS rebinding guard, HA domain/HTTPS hardening, and lower standby CPU load.</li>",
      cl_350_title: "Live 2:1 Settings preview, QuickDrawer 2.0 & Web Companion",
      cl_350_items:
        "<li><strong>Live Settings preview:</strong> real-time 2:1 clock and palette preview right inside Settings.</li>" +
        "<li><strong>Rich Home Assistant & Radio Browser:</strong> brightness/Kelvin sliders, <code>±0.5°</code> climate controls, covers, Radio Browser search, and <em>Now Playing 2.0</em> with Bluetooth AVRCP.</li>" +
        "<li><strong>Local Web Companion (<code>:8181</code>):</strong> configure from phone/PC with a temporary PIN, photo uploads, and JSON Backup/Restore.</li>",
      cl_200_title: "Ambient clock faces, Focus Mode & offline Sunrise alarm",
      cl_200_items:
        "<li><strong>Clock faces & palettes:</strong> 15 color skins, Face Studio, burn-in-safe <em>Night Red</em>, and <em>Muse Stage</em> with expressions.</li>" +
        "<li><strong>Productivity & alarms:</strong> Focus / Pomodoro mode with DND and offline <em>Sunrise</em> progressive wake-up alarm.</li>",
      videos_tag: "In action",
      videos_title: "Echo Show 5 demos & clips",
      videos_sub:
        "Real EchoMuse v4.0 demos running on an Amazon Echo Show 5.",
      vid1_title: "EchoMuse v4.0 — Full Walkthrough",
      vid1_desc: "Obsidian Mint UI, Muse Dock, live Muse calls, Quick Drawer, Spotify, Radio, and Home Assistant in action.",
      vid2_title: "EchoMuse Clock v4.0 — Clocks & Faces",
      vid2_desc: "Tour of all 18 ambient clock faces, real VU Meter, Face Studio, and color palettes on Echo Show 5.",
      install_tag: "Up and running in 2 minutes",
      install_title: "Quick ADB install",
      install_guide_hint:
        'Starting from a stock Echo Show 5? Follow the <a href="guia-instalacion.html" style="color: var(--teal); text-decoration: underline; text-underline-offset: 3px;">full step-by-step guide (unlock + LineageOS + EchoMuse) →</a>',
      s1_title: "Download & install the APK",
      s1_desc:
        "Connect your LineageOS 18.1+ (Android 11+) Echo Show 5 via USB or wireless ADB and install the signed release:",
      s2_title: "Configure Muse & Home Assistant",
      s2_desc:
        "Set it up on-screen (<strong>⚙ Settings</strong>) or comfortably from your PC with the interactive helper:",
      s3_title: "Pair & talk",
      s3_desc:
        'Add the device in the official <strong>Muse</strong> mobile app and say <em>"Hey Muse"</em>. Future updates install cleanly on top without losing pairing.',
      cta_download_now: "Download EchoMuse v4.0.0",
      btn_copy: "Copy",
      btn_copied: "Copied!",
      credits_title: "Standing on the shoulders of giants",
      credits_desc: "EchoMuse builds on and takes inspiration from awesome open-source projects:",
    },
  };

  let currentLang = "es";

  const imgEl = document.getElementById("showcase-img");
  const captionEl = document.getElementById("showcase-caption");
  const tabs = Array.from(document.querySelectorAll(".tab-pill"));

  function updateActiveCaption() {
    const active = tabs.find((t) => t.classList.contains("active")) || tabs[0];
    if (!active || !captionEl) return;
    captionEl.textContent =
      currentLang === "en" ? active.dataset.captionEn : active.dataset.captionEs;
  }

  tabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      tabs.forEach((t) => {
        t.classList.remove("active");
        t.setAttribute("aria-selected", "false");
      });
      tab.classList.add("active");
      tab.setAttribute("aria-selected", "true");
      if (imgEl && tab.dataset.src) {
        imgEl.style.opacity = "0.25";
        imgEl.onload = () => {
          imgEl.style.opacity = "1";
        };
        imgEl.src = tab.dataset.src;
      }
      updateActiveCaption();
    });
  });

  function applyLang(lang) {
    currentLang = lang === "en" ? "en" : "es";
    document.documentElement.lang = currentLang;
    document.querySelectorAll(".lang-btn").forEach((b) => {
      b.classList.toggle("active", b.dataset.lang === currentLang);
    });
    const table = dict[currentLang];
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      if (key && table[key]) {
        el.innerHTML = table[key];
      }
    });
    updateActiveCaption();
  }

  document.querySelectorAll(".lang-btn").forEach((btn) => {
    btn.addEventListener("click", () => applyLang(btn.dataset.lang));
  });

  document.querySelectorAll(".copy-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const text = btn.getAttribute("data-copy") || "";
      try {
        await navigator.clipboard.writeText(text);
        btn.textContent = dict[currentLang].btn_copied;
        setTimeout(() => {
          btn.textContent = dict[currentLang].btn_copy;
        }, 1600);
      } catch (_) {}
    });
  });
})();
