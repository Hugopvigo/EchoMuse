(() => {
  const dict = {
    es: {
      nav_preview: "Galería",
      nav_features: "Funciones",
      nav_videos: "Vídeos",
      nav_install: "Instalar",
      hero_kicker: "Diseñada para Amazon Echo Show 5 · Android 11+",
      hero_title: 'Tu Echo Show 5,<br><span class="text-gradient">renacido con Muse AI.</span>',
      hero_lead:
        'Convierte un Echo Show 5 con LineageOS en una pantalla inteligente rápida, privada y sin bloatware: voz en directo con <strong>"Hey Muse"</strong>, 8 esferas ambientales, Home Assistant nativo, Modo Focus/Pomodoro y despertador Sunrise offline.',
      cta_download: "Descargar APK v1.0.0",
      cta_release: "Ver notas de versión",
      spec_screen: "Pantalla nativa",
      spec_ram: "JVM Heap real",
      spec_voice: "Voz Opus 24 kHz",
      spec_lang: "Idioma integrado",
      preview_tag: "Capturas reales en hardware",
      preview_title: "Así se ve en un Echo Show 5 real",
      preview_sub:
        "Explora las esferas de reloj, las llamadas de voz con Home Assistant y los paneles táctiles directamente sobre el marco 960×480.",
      tab_voice: "Voz + HA",
      tab_confirm: "Confirmación",
      tab_analog: "Analógico",
      tab_tuner: "Calibración",
      tab_settings: "Ajustes",
      features_tag: "Pensada para vivir 24/7 en tu mesa o mesilla",
      features_title: "Todo lo que importa, sin peso extra",
      f1_title: 'Voz en tiempo real con "Hey Muse"',
      f1_desc:
        "Enlace precalentado <code>Noise_XX</code> con audio Opus a 24 kHz, subtítulos en directo, múltiples chats (<em>Side Chats</em>) y calibrador de sensibilidad para micrófonos far-field.",
      f2_title: "Modo Focus / Pomodoro",
      f2_desc:
        "Bloques de 25/50 min y descansos con <strong>No Molestar automático</strong> para llamadas entrantes. Actívalo con un toque o por voz.",
      f3_title: "Sunrise Alarm + Briefing",
      f3_desc:
        "Alarmas offline con amanecer progresivo 20 min antes. Al detenerla, tarjeta <em>Buenos días</em> con tiempo, radio y acceso directo a tu briefing con Muse.",
      f4_title: "Home Assistant nativo",
      f4_desc:
        "WebSocket persistente con heartbeat cada 30 s, control táctil rápido desde el <em>Quick Drawer</em> y control por voz de tus luces, enchufes y música.",
      f5_title: "8 esferas y protección anti burn-in",
      f5_desc:
        "<em>Muse Hub</em>, <em>Dashboard</em>, <em>Flip</em>, <em>Analog</em>, <em>Overlap</em>, <em>LCARS Pro</em>, <em>Night Red</em> y <em>Usage Meters</em> con desplazamiento automático y sensor de luz.",
      f6_title: "Ultra-ligera: hecha para 1 GB de RAM",
      f6_desc:
        "Kotlin puro sobre Canvas Android sin Compose, AppCompat ni Python embebido. APK release de <strong>2,64 MB</strong> y un consumo típico de ~4 MB de heap JVM.",
      videos_tag: "En acción",
      videos_title: "Vídeos y demos en el Echo Show 5",
      videos_sub:
        "Espacio preparado para demos reales de voz, control de Home Assistant y Modo Focus. Basta con soltar un <code>.mp4</code> en <code>docs/videos/</code> o enlazar YouTube.",
      vid_soon: "Vídeo demo próximamente",
      vid1_title: '"Hey Muse" + Home Assistant',
      vid1_desc: "Respuesta por voz en menos de 1 segundo encendiendo y apagando luces del despacho.",
      vid2_title: "Esferas, Focus y Briefing matutino",
      vid2_desc: "Deslizamiento lateral entre relojes, Quick Drawer, Pomodoro y despertador Sunrise.",
      install_tag: "En marcha en 2 minutos",
      install_title: "Instalación rápida por ADB",
      s1_title: "Descarga e instala la APK",
      s1_desc:
        "Conecta tu Echo Show 5 con LineageOS 18.1+ (Android 11+) por USB o ADB Wi-Fi e instala la última release firmada:",
      s2_title: "Configura Muse y Home Assistant",
      s2_desc:
        "Hazlo desde la propia pantalla táctil (<strong>⚙ Ajustes</strong>) o más cómodo desde tu PC con el asistente interactivo:",
      s3_title: "Vincula y disfruta",
      s3_desc:
        'Añade el dispositivo desde la app oficial de <strong>Muse</strong> en tu móvil y di <em>"Hey Muse"</em>. Las futuras versiones se actualizan encima sin perder tus datos.',
      cta_download_now: "Descargar EchoMuse v1.0.0",
      btn_copy: "Copiar",
      btn_copied: "¡Copiado!",
      credits_title: "Hecho sobre hombros de gigantes",
      credits_desc: "EchoMuse nace de y se inspira en proyectos increíbles de la comunidad open source:",
    },
    en: {
      nav_preview: "Gallery",
      nav_features: "Features",
      nav_videos: "Videos",
      nav_install: "Install",
      hero_kicker: "Built for Amazon Echo Show 5 · Android 11+",
      hero_title: 'Your Echo Show 5,<br><span class="text-gradient">reborn with Muse AI.</span>',
      hero_lead:
        'Turn a LineageOS Echo Show 5 into a fast, private, bloat-free smart display: real-time <strong>"Hey Muse"</strong> voice, 8 ambient clock faces, native Home Assistant, Focus/Pomodoro mode, and offline Sunrise alarms.',
      cta_download: "Download APK v1.0.0",
      cta_release: "Release notes",
      spec_screen: "Native display",
      spec_ram: "Real JVM Heap",
      spec_voice: "24 kHz Opus voice",
      spec_lang: "Built-in switcher",
      preview_tag: "Real hardware screenshots",
      preview_title: "Running on a real Echo Show 5",
      preview_sub:
        "Explore the clock faces, Home Assistant voice calls, and touch panels right inside the 960×480 frame.",
      tab_voice: "Voice + HA",
      tab_confirm: "Confirm",
      tab_analog: "Analog",
      tab_tuner: "Wake Tuner",
      tab_settings: "Settings",
      features_tag: "Built to live 24/7 on your desk or nightstand",
      features_title: "Everything that matters, zero bloat",
      f1_title: 'Real-time "Hey Muse" voice',
      f1_desc:
        "Prewarmed <code>Noise_XX</code> link with 24 kHz Opus streaming, live captions, multiple <em>Side Chats</em>, and a 3-second far-field wake sensitivity tuner.",
      f2_title: "Focus / Pomodoro mode",
      f2_desc:
        "25/50 min focus blocks and breaks with <strong>automatic Do Not Disturb</strong> for incoming calls. Start it by tap or voice.",
      f3_title: "Sunrise Alarm + Briefing",
      f3_desc:
        "Offline alarms with a 20-minute gradual sunrise. Dismissing opens a <em>Good Morning</em> card with weather, radio, and one-tap Muse briefing.",
      f4_title: "Native Home Assistant",
      f4_desc:
        "Persistent WebSocket with 30 s heartbeat, one-tap <em>Quick Drawer</em> toggles, and voice control for lights, switches, and media.",
      f5_title: "8 clock faces & burn-in protection",
      f5_desc:
        "<em>Muse Hub</em>, <em>Dashboard</em>, <em>Flip</em>, <em>Analog</em>, <em>Overlap</em>, <em>LCARS Pro</em>, <em>Night Red</em>, and <em>Usage Meters</em> with pixel shift and light sensor.",
      f6_title: "Ultra-light: crafted for 1 GB RAM",
      f6_desc:
        "Pure Kotlin on Android Canvas with zero Compose, AppCompat, or embedded Python. <strong>2.64 MB</strong> signed release APK and ~4 MB typical JVM heap.",
      videos_tag: "In action",
      videos_title: "Echo Show 5 demos & clips",
      videos_sub:
        "Ready for real voice, Home Assistant, and Focus demos. Just drop an <code>.mp4</code> into <code>docs/videos/</code> or embed YouTube.",
      vid_soon: "Demo video coming soon",
      vid1_title: '"Hey Muse" + Home Assistant',
      vid1_desc: "Sub-second voice response switching office lights on and off.",
      vid2_title: "Clock faces, Focus & Morning Briefing",
      vid2_desc: "Swiping between clock faces, Quick Drawer, Pomodoro timer, and Sunrise alarm.",
      install_tag: "Up and running in 2 minutes",
      install_title: "Quick ADB install",
      s1_title: "Download & install the APK",
      s1_desc:
        "Connect your LineageOS 18.1+ (Android 11+) Echo Show 5 via USB or wireless ADB and install the signed release:",
      s2_title: "Configure Muse & Home Assistant",
      s2_desc:
        "Set it up on-screen (<strong>⚙ Settings</strong>) or comfortably from your PC with the interactive helper:",
      s3_title: "Pair & talk",
      s3_desc:
        'Add the device in the official <strong>Muse</strong> mobile app and say <em>"Hey Muse"</em>. Future updates install cleanly on top without losing pairing.',
      cta_download_now: "Download EchoMuse v1.0.0",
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
