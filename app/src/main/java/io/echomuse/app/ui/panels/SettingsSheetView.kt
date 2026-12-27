package io.echomuse.app.ui.panels

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.echomuse.app.BuildConfig
import io.echomuse.app.alarms.Alarm
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.audio.MicPreampProcessor
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.IntegrationSettings
import io.echomuse.app.service.EchoMuseRuntime
import io.echomuse.app.service.EchoMuseUiState
import io.echomuse.app.service.WakeTest
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

enum class SettingsCategory(val title: String) {
    MUSE_VOICE("Muse y Voz"),
    DISPLAY("Pantalla"),
    HOME_ASSISTANT("Home Assistant"),
    ALARMS("Alarmas"),
    SYSTEM("Meters y Sistema"),
}

/**
 * Full-screen responsive TECHO5-style Settings panel using density-independent dp/sp units
 * so it scales cleanly from Echo Show 5 (960x480, 160dpi) to phones/tablets (2400x1080, 440dpi).
 */
class SettingsSheetView(
    context: Context,
    private val uiScope: CoroutineScope,
    private val onClose: () -> Unit,
    private val onOpenChatPicker: () -> Unit,
    private val onOpenWakeTuning: () -> Unit,
    private val onOpenRepair: () -> Unit,
    private val onOpenTokenDialog: () -> Unit,
    private val onConfigUpdated: (EchoMuseConfig) -> Unit,
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val sidebar = LinearLayout(context)
    private val contentScroll = ScrollView(context)
    private val contentBox = LinearLayout(context)
    private val tabButtons = LinkedHashMap<SettingsCategory, TextView>()

    private var activeCategory = SettingsCategory.MUSE_VOICE
    private var latestState = EchoMuseUiState()
    private var latestAlarms: List<Alarm> = emptyList()

    // Cached dynamic labels for Muse & Voice tab so live state updates don't rebuild EditTexts
    private var chatValueView: TextView? = null
    private var wakeSwitchView: Switch? = null
    private var sensitivityValueView: TextView? = null
    private var pairStatusView: TextView? = null
    private var tokenStatusView: TextView? = null
    private var voiceBtnView: TextView? = null
    private var videoBtnView: TextView? = null
    private var micGainLabelView: TextView? = null

    init {
        setBackgroundColor(0xFF0B1120.toInt())
        isClickable = true
        isFocusable = true

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Top header bar
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setBackgroundColor(0xFF11192C.toInt())
        }
        val title = TextView(context).apply {
            text = "Ajustes · EchoMuse"
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF4F7FC.toInt())
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = chipButton("✕ Cerrar", active = false) { onClose() }
        header.addView(closeBtn)
        outer.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Main split: left sidebar + right scrollable content
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        sidebar.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F1627.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        for (cat in SettingsCategory.values()) {
            val btn = TextView(context).apply {
                text = cat.title
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener { selectCategory(cat) }
            }
            tabButtons[cat] = btn
            sidebar.addView(
                btn,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                },
            )
        }
        val sidebarScroll = ScrollView(context).apply { addView(sidebar) }
        body.addView(sidebarScroll, LinearLayout.LayoutParams(dp(188), LayoutParams.MATCH_PARENT))

        contentBox.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        contentScroll.addView(contentBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        body.addView(contentScroll, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        outer.addView(body, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        selectCategory(SettingsCategory.MUSE_VOICE)
    }

    fun updateState(state: EchoMuseUiState, alarms: List<Alarm>) {
        latestState = state
        latestAlarms = alarms
        if (visibility != View.VISIBLE) return
        if (activeCategory == SettingsCategory.MUSE_VOICE) {
            refreshMuseVoiceDynamicViews()
        } else if (activeCategory == SettingsCategory.ALARMS) {
            rebuildContent()
        }
    }

    fun open(category: SettingsCategory = activeCategory) {
        visibility = View.VISIBLE
        selectCategory(category)
    }

    fun selectCategory(category: SettingsCategory) {
        activeCategory = category
        for ((cat, btn) in tabButtons) {
            val selected = cat == category
            btn.setTextColor(if (selected) 0xFF081217.toInt() else 0xFFCBD5E1.toInt())
            btn.background = rounded(
                if (selected) 0xFF58E4D3.toInt() else 0xFF182238.toInt(),
                12f,
                if (selected) 0xFF58E4D3.toInt() else 0xFF283552.toInt(),
            )
        }
        rebuildContent()
    }

    private fun rebuildContent() {
        contentBox.removeAllViews()
        chatValueView = null
        wakeSwitchView = null
        sensitivityValueView = null
        pairStatusView = null
        tokenStatusView = null
        voiceBtnView = null
        videoBtnView = null
        micGainLabelView = null

        when (activeCategory) {
            SettingsCategory.MUSE_VOICE -> buildMuseVoiceTab()
            SettingsCategory.DISPLAY -> buildDisplayTab()
            SettingsCategory.HOME_ASSISTANT -> buildHomeAssistantTab()
            SettingsCategory.ALARMS -> buildAlarmsTab()
            SettingsCategory.SYSTEM -> buildSystemTab()
        }
        contentScroll.scrollTo(0, 0)
    }

    private fun buildMuseVoiceTab() {
        val cfg = IntegrationSettings.load(context)

        // Conversation card
        val convCard = card("Conversación")
        val chatRow = row("Destino de chat")
        val chatBtn = chipButton("Principal ▾", active = false) { onOpenChatPicker() }
        chatValueView = chatBtn
        chatRow.addView(chatBtn)
        convCard.addView(chatRow)

        val modeRow = row("Modo de llamada")
        val voiceBtn = chipButton("Voz", active = !latestState.videoCallEnabled) {
            if (latestState.videoCallEnabled) EchoMuseRuntime.toggleVideoCallMode()
        }
        val videoBtn = chipButton("Vídeo", active = latestState.videoCallEnabled) {
            if (!latestState.videoCallEnabled) EchoMuseRuntime.toggleVideoCallMode()
        }
        voiceBtnView = voiceBtn
        videoBtnView = videoBtn
        modeRow.addView(voiceBtn)
        modeRow.addView(spacer(8))
        modeRow.addView(videoBtn)
        convCard.addView(modeRow)
        contentBox.addView(convCard)

        // Hey Muse & Mic Preamp card
        val wakeCard = card("Hey Muse y Micrófono")
        val wakeRow = row("Activar por voz (\"Hey Muse\")")
        val sw = Switch(context).apply {
            isChecked = latestState.wakeWordEnabled
            setOnCheckedChangeListener { _, checked ->
                if (checked != latestState.wakeWordEnabled) {
                    EchoMuseRuntime.setWakeWordEnabled(checked)
                }
            }
        }
        wakeSwitchView = sw
        wakeRow.addView(sw)
        wakeCard.addView(wakeRow)

        val sensRow = row("Calibrar sensibilidad (Prueba 3 s)")
        val sensBtn = chipButton("Normal ›", active = true) { onOpenWakeTuning() }
        sensitivityValueView = sensBtn
        sensRow.addView(sensBtn)
        wakeCard.addView(sensRow)

        val currentGain = if (cfg.micGainDb >= 0) cfg.micGainDb else MicPreampProcessor.defaultGainDbForDevice()
        val gainRow = row("Ganancia Preamp Micro (Echo Show Gen1 = +6 dB)")
        val minusBtn = chipButton("−", active = false) {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) - 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        val gainLbl = TextView(context).apply {
            text = "+$currentGain dB"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF58E4D3.toInt())
            setPadding(dp(12), 0, dp(12), 0)
        }
        micGainLabelView = gainLbl
        val plusBtn = chipButton("+", active = false) {
            val c = IntegrationSettings.load(context)
            val g = ((if (c.micGainDb >= 0) c.micGainDb else MicPreampProcessor.defaultGainDbForDevice()) + 1).coerceIn(0, 15)
            saveAndNotify(c.copy(micGainDb = g))
            micGainLabelView?.text = "+$g dB"
        }
        gainRow.addView(minusBtn)
        gainRow.addView(gainLbl)
        gainRow.addView(plusBtn)
        wakeCard.addView(gainRow)
        contentBox.addView(wakeCard)

        // Connection card
        val connCard = card("Conexión Muse")
        val pairRow = row("Vinculación Bluetooth")
        val pairTxt = subtitleText("")
        pairStatusView = pairTxt
        pairRow.addView(pairTxt)
        pairRow.addView(spacer(10))
        pairRow.addView(chipButton("Revincular", active = false) { onOpenRepair() })
        connCard.addView(pairRow)

        val tokRow = row("Token SDK")
        val tokTxt = subtitleText("")
        tokenStatusView = tokTxt
        tokRow.addView(tokTxt)
        tokRow.addView(spacer(10))
        tokRow.addView(chipButton("Cambiar", active = false) { onOpenTokenDialog() })
        connCard.addView(tokRow)
        contentBox.addView(connCard)

        refreshMuseVoiceDynamicViews()
    }

    private fun refreshMuseVoiceDynamicViews() {
        val st = latestState
        chatValueView?.text = "${st.chats?.selected ?: "Principal"} ▾"
        wakeSwitchView?.let { sw ->
            if (sw.isChecked != st.wakeWordEnabled) sw.isChecked = st.wakeWordEnabled
        }
        val sensLabel = when (st.wakeThreshold) {
            WakeTest.LOW -> "Baja"
            WakeTest.DEFAULT -> "Normal"
            WakeTest.HIGH -> "Alta"
            else -> "Manual ${String.format(Locale.ROOT, "%.2f", st.wakeThreshold / 100f)}"
        }
        sensitivityValueView?.text = "$sensLabel ›"
        sensitivityValueView?.isEnabled = st.wakeWordEnabled
        sensitivityValueView?.alpha = if (st.wakeWordEnabled) 1f else 0.45f
        styleChip(voiceBtnView, !st.videoCallEnabled)
        styleChip(videoBtnView, st.videoCallEnabled)
        pairStatusView?.text = if (st.isPaired) {
            "${st.bleName} · ${if (st.linkConnected) "Conectado" else "Desconectado"}"
        } else {
            "Sin vincular"
        }
        tokenStatusView?.text = if (st.hasSdkToken) "Registrado" else "No configurado"
    }

    private fun buildDisplayTab() {
        val cfg = IntegrationSettings.load(context)
        val currentStyle = runCatching { ClockStyle.valueOf(cfg.clockStyle) }.getOrDefault(ClockStyle.DASHBOARD)
        val currentSkin = runCatching { ClockSkin.valueOf(cfg.clockSkin) }.getOrDefault(ClockSkin.OBSIDIAN)

        val styleCard = card("Estilo de Reloj en Standby (o desliza lateralmente)")
        val styleWrap = flowRow()
        for (style in ClockStyle.values()) {
            styleWrap.addView(
                chipButton(style.name.replace('_', ' '), active = style == currentStyle) {
                    saveAndNotify(IntegrationSettings.load(context).copy(clockStyle = style.name))
                    rebuildContent()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = dp(8) }
                },
            )
        }
        styleCard.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(styleWrap)
        })
        contentBox.addView(styleCard)

        val skinCard = card("Tema / Paleta (TECHO5)")
        val skinWrap = flowRow()
        for (skin in ClockSkin.values()) {
            skinWrap.addView(
                chipButton(skin.name.replace('_', ' '), active = skin == currentSkin) {
                    saveAndNotify(IntegrationSettings.load(context).copy(clockSkin = skin.name))
                    rebuildContent()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = dp(8) }
                },
            )
        }
        skinCard.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(skinWrap)
        })
        contentBox.addView(skinCard)

        val optCard = card("Comportamiento de Pantalla")
        optCard.addView(toggleRow("Modo noche rojo automático (sensor de luz)", cfg.autoNightLight) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(autoNightLight = checked))
        })
        optCard.addView(toggleRow("Modo Kiosk Launcher (Home del Echo Show)", cfg.kioskLauncherEnabled) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(kioskLauncherEnabled = checked))
        })
        contentBox.addView(optCard)
    }

    private fun buildHomeAssistantTab() {
        val cfg = IntegrationSettings.load(context)
        val haCard = card("Conexión Home Assistant (Kotlin nativo)")

        val urlInput = inputField("URL (ej. http://192.168.1.50:8123)", cfg.haUrl)
        val tokenInput = inputField("Long-Lived Access Token", cfg.haToken, secret = true)
        val weatherInput = inputField("Entidad Clima (ej. weather.forecast_home)", cfg.haWeatherEntity)
        val mediaInput = inputField("Entidad Media / Spotify (ej. media_player.spotify)", cfg.haMediaEntity)
        val quickInput = inputField("Entidades rápidas Drawer (coma: light.salon,switch.mesa)", cfg.haQuickEntities.joinToString(","))
        val watchedInput = inputField("Entidades vigiladas para eventos (opcional)", cfg.haWatchedEntities.joinToString(","))

        haCard.addView(urlInput)
        haCard.addView(tokenInput)
        haCard.addView(weatherInput)
        haCard.addView(mediaInput)
        haCard.addView(quickInput)
        haCard.addView(watchedInput)

        var actionsEnabled = cfg.haActionsEnabled
        var eventsEnabled = cfg.haEventsEnabled
        haCard.addView(toggleRow("Permitir que Muse controle entidades (home.call)", actionsEnabled) { actionsEnabled = it })
        haCard.addView(toggleRow("Escuchar cambios de estado en vivo (WebSocket)", eventsEnabled) { eventsEnabled = it })

        val statusOut = subtitleText(
            if (EchoMuseRuntime.haClient?.connectedFlow?.value == true) "WebSocket conectado" else "Sin probar todavía",
        ).apply { setPadding(0, dp(6), 0, dp(10)) }
        haCard.addView(statusOut)

        val actionsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        actionsRow.addView(
            chipButton("Guardar Home Assistant", active = true) {
                val updated = IntegrationSettings.load(context).copy(
                    haUrl = urlInput.text.toString().trim(),
                    haToken = tokenInput.text.toString().trim(),
                    haWeatherEntity = weatherInput.text.toString().trim().ifEmpty { "weather.forecast_home" },
                    haMediaEntity = mediaInput.text.toString().trim(),
                    haQuickEntities = parseCsv(quickInput.text.toString()),
                    haWatchedEntities = parseCsv(watchedInput.text.toString()),
                    haActionsEnabled = actionsEnabled,
                    haEventsEnabled = eventsEnabled,
                )
                saveAndNotify(updated)
                statusOut.text = "Guardado. Reconectando…"
                Toast.makeText(context, "Home Assistant guardado", Toast.LENGTH_SHORT).show()
            },
        )
        actionsRow.addView(spacer(12))
        actionsRow.addView(
            chipButton("Probar conexión", active = false) {
                val updated = IntegrationSettings.load(context).copy(
                    haUrl = urlInput.text.toString().trim(),
                    haToken = tokenInput.text.toString().trim(),
                    haWeatherEntity = weatherInput.text.toString().trim().ifEmpty { "weather.forecast_home" },
                    haMediaEntity = mediaInput.text.toString().trim(),
                    haQuickEntities = parseCsv(quickInput.text.toString()),
                    haWatchedEntities = parseCsv(watchedInput.text.toString()),
                    haActionsEnabled = actionsEnabled,
                    haEventsEnabled = eventsEnabled,
                )
                saveAndNotify(updated)
                statusOut.text = "Probando conexión…"
                uiScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { EchoMuseRuntime.haClient?.status() }
                    }
                    statusOut.text = result.fold(
                        onSuccess = { json -> "✓ Conectado (${json?.optString("message").orEmpty().ifEmpty { "API OK" }})" },
                        onFailure = { err -> "✕ Error: ${err.message ?: err.javaClass.simpleName}" },
                    )
                }
            },
        )
        haCard.addView(actionsRow)
        contentBox.addView(haCard)
    }

    private fun buildAlarmsTab() {
        val cfg = IntegrationSettings.load(context)
        val callCard = card("Llamadas Entrantes de Muse y Pruebas Rápidas")
        callCard.addView(toggleRow("Permitir que Muse llame a este dispositivo (call.request)", cfg.allowMuseCalls) { checked ->
            saveAndNotify(IntegrationSettings.load(context).copy(allowMuseCalls = checked))
        })

        val testRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        testRow.addView(
            chipButton("+ Nueva alarma", active = true) {
                showAddAlarmDialog()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton("+ Timer 5 min", active = false) {
                AlarmScheduler.setTimer(context, 300, "Temporizador 5 min")
                Toast.makeText(context, "Timer de 5 min activado", Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton("+ Timer 10 s (test)", active = false) {
                AlarmScheduler.setTimer(context, 10, "Prueba rápida")
                Toast.makeText(context, "Timer de 10 s activado", Toast.LENGTH_SHORT).show()
                rebuildContent()
            },
        )
        testRow.addView(spacer(10))
        testRow.addView(
            chipButton("Probar timbre Muse", active = false) {
                onClose()
                runCatching {
                    io.echomuse.app.calls.IncomingCallController.request(
                        context,
                        "Prueba de timbre entrante (micro sigue cerrado hasta responder)",
                        false,
                    )
                }
            },
        )
        callCard.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(testRow)
        })
        contentBox.addView(callCard)

        val listCard = card("Alarmas y Timers Programados (${latestAlarms.size})")
        if (latestAlarms.isEmpty()) {
            listCard.addView(subtitleText("No hay alarmas ni timers activos. Pídele una a Muse por voz o usa el botón de prueba."))
        } else {
            for (alarm in latestAlarms) {
                val timeStr = if (alarm.hour != null) {
                    String.format(Locale.ROOT, "%02d:%02d%s", alarm.hour, alarm.minute, if (alarm.sunrise) " ☀" else "")
                } else {
                    "Timer · ${DateUtils.formatDateTime(context, alarm.at, DateUtils.FORMAT_SHOW_TIME)}"
                }
                val r = row("$timeStr  ${alarm.label}")
                r.addView(chipButton("Borrar", active = false) {
                    AlarmScheduler.delete(context, alarm.id)
                    rebuildContent()
                })
                listCard.addView(r)
            }
        }
        contentBox.addView(listCard)
    }

    private fun buildSystemTab() {
        val cfg = IntegrationSettings.load(context)
        val metersCard = card("Pantalla Usage / Meters (estilo Hey-Muse)")
        val ip = localIpv4Address() ?: "<ip-dispositivo>"
        metersCard.addView(subtitleText("Endpoint LAN: POST http://$ip:8181/meters  (Authorization: Bearer <clave>)"))
        val keyInput = inputField("Clave Bearer (vacío = servidor apagado)", cfg.metersKey, secret = true)
        metersCard.addView(keyInput)
        val metersBtns = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        metersBtns.addView(
            chipButton("Guardar clave Meters", active = true) {
                saveAndNotify(IntegrationSettings.load(context).copy(metersKey = keyInput.text.toString().trim()))
                Toast.makeText(context, "Servidor Meters actualizado", Toast.LENGTH_SHORT).show()
            },
        )
        metersBtns.addView(spacer(12))
        metersBtns.addView(
            chipButton("Cargar demo en Usage", active = false) {
                val nowSec = System.currentTimeMillis() / 1000L
                val demo = org.json.JSONObject()
                    .put("title", "Usage · Demo")
                    .put("note", "Datos de ejemplo")
                    .put("updated_at", nowSec)
                    .put(
                        "rows",
                        org.json.JSONArray()
                            .put(org.json.JSONObject().put("label", "Claude 5h").put("percent", 34).put("resets_at", nowSec + 7200))
                            .put(org.json.JSONObject().put("label", "Claude Semanal").put("percent", 18).put("resets_at", nowSec + 259200))
                            .put(org.json.JSONObject().put("label", "RAM Echo").put("percent", 42)),
                    )
                EchoMuseRuntime.metersServer.pushLocalBoard(demo)
                saveAndNotify(IntegrationSettings.load(context).copy(clockStyle = ClockStyle.USAGE_METERS.name))
                onClose()
            },
        )
        metersCard.addView(metersBtns)
        contentBox.addView(metersCard)

        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val infoCard = card("Diagnóstico del Dispositivo")
        infoCard.addView(subtitleText("Modelo: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (${android.os.Build.DEVICE})"))
        infoCard.addView(subtitleText("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"))
        infoCard.addView(subtitleText("Muse Gadget SDK: ${BuildConfig.MUSE_GADGET_SDK_VERSION} · JVM Heap usado: ${usedMb} MB"))
        infoCard.addView(subtitleText("Node ID: ${latestState.nodeId} · BLE: ${latestState.bleName}"))
        contentBox.addView(infoCard)
    }

    fun showAddAlarmDialog() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val picker = android.widget.TimePicker(context).apply {
            setIs24HourView(true)
        }
        val labelEdit = EditText(context).apply {
            hint = "Etiqueta (ej. Despertar)"
            isSingleLine = true
        }
        val sunriseCheck = android.widget.CheckBox(context).apply {
            text = "Amanecer progresivo 20 min antes (Sunrise)"
            isChecked = true
        }
        box.addView(picker)
        box.addView(labelEdit)
        box.addView(sunriseCheck)
        android.app.AlertDialog.Builder(context)
            .setTitle("Nueva alarma")
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton("Guardar") { _, _ ->
                val timeStr = String.format(Locale.ROOT, "%02d:%02d", picker.hour, picker.minute)
                val lbl = labelEdit.text.toString().trim().ifEmpty { "Alarma" }
                AlarmScheduler.setAlarm(context, timeStr, emptyList(), lbl, sunriseCheck.isChecked)
                Toast.makeText(context, "Alarma programada a las $timeStr", Toast.LENGTH_SHORT).show()
                if (activeCategory == SettingsCategory.ALARMS) rebuildContent()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveAndNotify(updated: EchoMuseConfig) {
        EchoMuseRuntime.applyConfigChanges(context, updated)
        onConfigUpdated(updated)
    }

    private fun parseCsv(raw: String): List<String> =
        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun card(heading: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0xFF141D31.toInt(), 16f, 0xFF263452.toInt())
        setPadding(dp(18), dp(14), dp(18), dp(14))
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        }
        addView(
            TextView(context).apply {
                text = heading
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFF58E4D3.toInt())
                setPadding(0, 0, 0, dp(10))
            },
        )
    }

    private fun row(labelText: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        addView(
            TextView(context).apply {
                text = labelText
                textSize = 15f
                setTextColor(0xFFF1F5F9.toInt())
            },
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) },
        )
    }

    private fun toggleRow(labelText: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
        row(labelText).apply {
            addView(
                Switch(context).apply {
                    isChecked = initial
                    setOnCheckedChangeListener { _, checked -> onChange(checked) }
                },
            )
        }

    private fun inputField(hintText: String, initial: String, secret: Boolean = false): EditText =
        EditText(context).apply {
            hint = hintText
            setText(initial)
            textSize = 14f
            setTextColor(0xFFF8FAFC.toInt())
            setHintTextColor(0xFF7B8AA8.toInt())
            background = rounded(0xFF0C1222.toInt(), 10f, 0xFF2D3C5C.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

    private fun subtitleText(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(0xFFA7B7D6.toInt())
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun flowRow(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    private fun chipButton(text: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            isFocusable = true
            styleChip(this, active)
            setOnClickListener { onClick() }
        }

    private fun styleChip(view: TextView?, active: Boolean) {
        if (view == null) return
        view.setTextColor(if (active) 0xFF071318.toInt() else 0xFFE2E8F0.toInt())
        view.background = rounded(
            if (active) 0xFF58E4D3.toInt() else 0xFF1F2B44.toInt(),
            12f,
            if (active) 0xFF58E4D3.toInt() else 0xFF3A4B6E.toInt(),
        )
    }

    private fun spacer(dpWidth: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun localIpv4Address(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }
}
