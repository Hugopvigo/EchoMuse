package io.echomuse.app.integrations

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EchoMuseConfig(
    val haUrl: String = "",
    val haToken: String = "",
    val haActionsEnabled: Boolean = false,
    val haEventsEnabled: Boolean = false,
    val haWeatherEntity: String = "weather.forecast_home",
    val haMediaEntity: String = "",
    val haWatchedEntities: List<String> = emptyList(),
    val haQuickEntities: List<String> = emptyList(),
    val forwardEventsToMuse: Boolean = false,
    val allowMuseCalls: Boolean = true,
    val metersKey: String = "",
    val micGainDb: Int = -1,
    val autoNightLight: Boolean = true,
    val clockStyle: String = "DASHBOARD",
    val clockSkin: String = "OBSIDIAN",
    val kioskLauncherEnabled: Boolean = false,
    val appLanguage: String = "",
    val morningBriefingEnabled: Boolean = true,
)

object IntegrationSettings {
    private const val PREFS_NAME = "echomuse_integrations"

    private const val KEY_HA_URL = "ha_url"
    private const val KEY_HA_TOKEN = "ha_token"
    private const val KEY_HA_ACTIONS_ENABLED = "ha_actions_enabled"
    private const val KEY_HA_EVENTS_ENABLED = "ha_events_enabled"
    private const val KEY_HA_WEATHER_ENTITY = "ha_weather_entity"
    private const val KEY_HA_MEDIA_ENTITY = "ha_media_entity"
    private const val KEY_HA_WATCHED_ENTITIES = "ha_watched_entities"
    private const val KEY_HA_QUICK_ENTITIES = "ha_quick_entities"
    private const val KEY_FORWARD_EVENTS_TO_MUSE = "forward_events_to_muse"
    private const val KEY_ALLOW_MUSE_CALLS = "allow_muse_calls"
    private const val KEY_METERS_KEY = "meters_key"
    private const val KEY_MIC_GAIN_DB = "mic_gain_db"
    private const val KEY_AUTO_NIGHT_LIGHT = "auto_night_light"
    private const val KEY_CLOCK_STYLE = "clock_style"
    private const val KEY_CLOCK_SKIN = "clock_skin"
    private const val KEY_KIOSK_LAUNCHER_ENABLED = "kiosk_launcher_enabled"
    private const val KEY_APP_LANGUAGE = "app_language"
    private const val KEY_MORNING_BRIEFING_ENABLED = "morning_briefing_enabled"

    private val lock = Any()
    @Volatile private var cached: EchoMuseConfig? = null
    private val _configFlow = MutableStateFlow(EchoMuseConfig())
    val configFlow: StateFlow<EchoMuseConfig> = _configFlow.asStateFlow()

    fun load(context: Context): EchoMuseConfig = synchronized(lock) {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaults = EchoMuseConfig()
        val loaded = EchoMuseConfig(
            haUrl = prefs.getString(KEY_HA_URL, defaults.haUrl).orEmpty(),
            haToken = prefs.getString(KEY_HA_TOKEN, defaults.haToken).orEmpty(),
            haActionsEnabled = prefs.getBoolean(KEY_HA_ACTIONS_ENABLED, defaults.haActionsEnabled),
            haEventsEnabled = prefs.getBoolean(KEY_HA_EVENTS_ENABLED, defaults.haEventsEnabled),
            haWeatherEntity = prefs.getString(KEY_HA_WEATHER_ENTITY, defaults.haWeatherEntity)
                .orEmpty()
                .ifBlank { defaults.haWeatherEntity },
            haMediaEntity = prefs.getString(KEY_HA_MEDIA_ENTITY, defaults.haMediaEntity).orEmpty(),
            haWatchedEntities = parseEntityList(prefs.getString(KEY_HA_WATCHED_ENTITIES, "")),
            haQuickEntities = parseEntityList(prefs.getString(KEY_HA_QUICK_ENTITIES, "")),
            forwardEventsToMuse = prefs.getBoolean(KEY_FORWARD_EVENTS_TO_MUSE, defaults.forwardEventsToMuse),
            allowMuseCalls = prefs.getBoolean(KEY_ALLOW_MUSE_CALLS, defaults.allowMuseCalls),
            metersKey = prefs.getString(KEY_METERS_KEY, defaults.metersKey).orEmpty(),
            micGainDb = prefs.getInt(KEY_MIC_GAIN_DB, defaults.micGainDb),
            autoNightLight = prefs.getBoolean(KEY_AUTO_NIGHT_LIGHT, defaults.autoNightLight),
            clockStyle = prefs.getString(KEY_CLOCK_STYLE, defaults.clockStyle)
                .orEmpty()
                .ifBlank { defaults.clockStyle },
            clockSkin = prefs.getString(KEY_CLOCK_SKIN, defaults.clockSkin)
                .orEmpty()
                .ifBlank { defaults.clockSkin },
            kioskLauncherEnabled = prefs.getBoolean(KEY_KIOSK_LAUNCHER_ENABLED, defaults.kioskLauncherEnabled),
            appLanguage = io.echomuse.app.service.AppLocale.normalize(
                prefs.getString(KEY_APP_LANGUAGE, defaults.appLanguage),
            ),
            morningBriefingEnabled = prefs.getBoolean(KEY_MORNING_BRIEFING_ENABLED, defaults.morningBriefingEnabled),
        )
        cached = loaded
        _configFlow.value = loaded
        loaded
    }

    fun save(context: Context, config: EchoMuseConfig) = synchronized(lock) {
        val normalized = config.copy(
            haUrl = config.haUrl.trim(),
            haToken = config.haToken.trim(),
            haWeatherEntity = config.haWeatherEntity.trim(),
            haMediaEntity = config.haMediaEntity.trim(),
            haWatchedEntities = config.haWatchedEntities.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            haQuickEntities = config.haQuickEntities.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            metersKey = config.metersKey.trim(),
            clockStyle = config.clockStyle.trim().ifBlank { "DASHBOARD" },
            clockSkin = config.clockSkin.trim().ifBlank { "OBSIDIAN" },
            appLanguage = io.echomuse.app.service.AppLocale.normalize(config.appLanguage),
        )
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_HA_URL, normalized.haUrl)
            .putString(KEY_HA_TOKEN, normalized.haToken)
            .putBoolean(KEY_HA_ACTIONS_ENABLED, normalized.haActionsEnabled)
            .putBoolean(KEY_HA_EVENTS_ENABLED, normalized.haEventsEnabled)
            .putString(KEY_HA_WEATHER_ENTITY, normalized.haWeatherEntity)
            .putString(KEY_HA_MEDIA_ENTITY, normalized.haMediaEntity)
            .putString(KEY_HA_WATCHED_ENTITIES, normalized.haWatchedEntities.joinToString(","))
            .putString(KEY_HA_QUICK_ENTITIES, normalized.haQuickEntities.joinToString(","))
            .putBoolean(KEY_FORWARD_EVENTS_TO_MUSE, normalized.forwardEventsToMuse)
            .putBoolean(KEY_ALLOW_MUSE_CALLS, normalized.allowMuseCalls)
            .putString(KEY_METERS_KEY, normalized.metersKey)
            .putInt(KEY_MIC_GAIN_DB, normalized.micGainDb)
            .putBoolean(KEY_AUTO_NIGHT_LIGHT, normalized.autoNightLight)
            .putString(KEY_CLOCK_STYLE, normalized.clockStyle)
            .putString(KEY_CLOCK_SKIN, normalized.clockSkin)
            .putBoolean(KEY_KIOSK_LAUNCHER_ENABLED, normalized.kioskLauncherEnabled)
            .putString(KEY_APP_LANGUAGE, normalized.appLanguage)
            .putBoolean(KEY_MORNING_BRIEFING_ENABLED, normalized.morningBriefingEnabled)
            .apply()
        cached = normalized
        _configFlow.value = normalized
    }

    private fun parseEntityList(raw: String?): List<String> =
        raw.orEmpty()
            .split(',', '\n', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
