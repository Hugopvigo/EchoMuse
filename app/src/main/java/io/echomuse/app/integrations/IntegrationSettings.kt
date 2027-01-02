package io.echomuse.app.integrations

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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
    val weatherLat: Double = OpenMeteoClient.DEFAULT_LAT,
    val weatherLon: Double = OpenMeteoClient.DEFAULT_LON,
    val weatherCityName: String = "Vigo",
    val weatherUseHaLocation: Boolean = true,
    val enabledClockStyles: List<String> = emptyList(),
    val tapAnywhereToTalk: Boolean = false,
    val analogSweepSeconds: Boolean = true,
    val quickActionsEnabled: Boolean = true,
    val customRadioStationsJson: String = "",
    val phoneGateEnabled: Boolean = false,
    val phoneGateAddress: String = "",
    val phoneGateName: String = "",
    /** 0 = Fast (10s), 1 = Normal (15s), 2 = Relaxed (25s) after Muse finishes speaking. */
    val callSilencePreset: Int = 0,
    /** Call overall time limit in minutes (1..60, default 5). */
    val callLimitMinutes: Int = 5,
    /** Optional centered large-avatar no-text call layout. */
    val callFullAvatarMode: Boolean = false,
    /** Persist Voice vs Video call mode across restarts. */
    val videoCallEnabled: Boolean = false,
    /** Clock styles explicitly excluded from Standby swipe rotation (new styles auto-included). */
    val disabledClockStyles: List<String> = emptyList(),
    /** Show quick circular dock + 3x red Mute button on Standby clock. */
    val standbyDockEnabled: Boolean = false,
    /** Show compact inline Now Playing mini-player on Standby clock when media is active. */
    val standbyMiniPlayerEnabled: Boolean = true,
    /** Use dynamic time-of-day + weather gradient background instead of static skin background. */
    val dynamicBackgroundEnabled: Boolean = false,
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
    private const val KEY_WEATHER_LAT_BITS = "weather_lat_bits"
    private const val KEY_WEATHER_LON_BITS = "weather_lon_bits"
    private const val KEY_WEATHER_CITY_NAME = "weather_city_name"
    private const val KEY_WEATHER_USE_HA_LOCATION = "weather_use_ha_location"
    private const val KEY_ENABLED_CLOCK_STYLES = "enabled_clock_styles"
    private const val KEY_TAP_ANYWHERE_TO_TALK = "tap_anywhere_to_talk"
    private const val KEY_ANALOG_SWEEP_SECONDS = "analog_sweep_seconds"
    private const val KEY_QUICK_ACTIONS_ENABLED = "quick_actions_enabled"
    private const val KEY_CUSTOM_RADIO_STATIONS_JSON = "custom_radio_stations_json"
    private const val KEY_PHONE_GATE_ENABLED = "phone_gate_enabled"
    private const val KEY_PHONE_GATE_ADDRESS = "phone_gate_address"
    private const val KEY_PHONE_GATE_NAME = "phone_gate_name"
    private const val KEY_CALL_SILENCE_PRESET = "call_silence_preset"
    private const val KEY_CALL_LIMIT_MINUTES = "call_limit_minutes"
    private const val KEY_CALL_FULL_AVATAR_MODE = "call_full_avatar_mode"
    private const val KEY_VIDEO_CALL_ENABLED = "video_call_enabled"
    private const val KEY_DISABLED_CLOCK_STYLES = "disabled_clock_styles"
    private const val KEY_STANDBY_DOCK_ENABLED = "standby_dock_enabled"
    private const val KEY_STANDBY_MINI_PLAYER_ENABLED = "standby_mini_player_enabled"
    private const val KEY_DYNAMIC_BACKGROUND_ENABLED = "dynamic_background_enabled"

    private val lock = Any()
    @Volatile private var cached: EchoMuseConfig? = null
    private val _configFlow = MutableStateFlow(EchoMuseConfig())
    val configFlow: StateFlow<EchoMuseConfig> = _configFlow.asStateFlow()

    fun load(context: Context): EchoMuseConfig = synchronized(lock) {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaults = EchoMuseConfig()
        val weatherLat = if (prefs.contains(KEY_WEATHER_LAT_BITS)) {
            Double.fromBits(prefs.getLong(KEY_WEATHER_LAT_BITS, defaults.weatherLat.toBits()))
                .takeIf { it.isFinite() && it in -90.0..90.0 }
                ?: defaults.weatherLat
        } else {
            defaults.weatherLat
        }
        val weatherLon = if (prefs.contains(KEY_WEATHER_LON_BITS)) {
            Double.fromBits(prefs.getLong(KEY_WEATHER_LON_BITS, defaults.weatherLon.toBits()))
                .takeIf { it.isFinite() && it in -180.0..180.0 }
                ?: defaults.weatherLon
        } else {
            defaults.weatherLon
        }
        val loaded = EchoMuseConfig(
            haUrl = prefs.getString(KEY_HA_URL, defaults.haUrl).orEmpty(),
            haToken = unprotectSecret(prefs.getString(KEY_HA_TOKEN, defaults.haToken).orEmpty()),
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
            metersKey = unprotectSecret(prefs.getString(KEY_METERS_KEY, defaults.metersKey).orEmpty()),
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
            weatherLat = weatherLat,
            weatherLon = weatherLon,
            weatherCityName = prefs.getString(KEY_WEATHER_CITY_NAME, defaults.weatherCityName)
                .orEmpty()
                .ifBlank { defaults.weatherCityName },
            weatherUseHaLocation = prefs.getBoolean(KEY_WEATHER_USE_HA_LOCATION, defaults.weatherUseHaLocation),
            enabledClockStyles = parseEntityList(prefs.getString(KEY_ENABLED_CLOCK_STYLES, "")),
            tapAnywhereToTalk = prefs.getBoolean(KEY_TAP_ANYWHERE_TO_TALK, defaults.tapAnywhereToTalk),
            analogSweepSeconds = prefs.getBoolean(KEY_ANALOG_SWEEP_SECONDS, defaults.analogSweepSeconds),
            quickActionsEnabled = prefs.getBoolean(KEY_QUICK_ACTIONS_ENABLED, defaults.quickActionsEnabled),
            customRadioStationsJson = prefs.getString(
                KEY_CUSTOM_RADIO_STATIONS_JSON,
                defaults.customRadioStationsJson,
            ).orEmpty(),
            phoneGateEnabled = prefs.getBoolean(KEY_PHONE_GATE_ENABLED, defaults.phoneGateEnabled),
            phoneGateAddress = prefs.getString(KEY_PHONE_GATE_ADDRESS, defaults.phoneGateAddress).orEmpty(),
            phoneGateName = prefs.getString(KEY_PHONE_GATE_NAME, defaults.phoneGateName).orEmpty(),
            callSilencePreset = prefs.getInt(KEY_CALL_SILENCE_PRESET, defaults.callSilencePreset).coerceIn(0, 2),
            callLimitMinutes = prefs.getInt(KEY_CALL_LIMIT_MINUTES, defaults.callLimitMinutes).coerceIn(1, 60),
            callFullAvatarMode = prefs.getBoolean(KEY_CALL_FULL_AVATAR_MODE, defaults.callFullAvatarMode),
            videoCallEnabled = prefs.getBoolean(KEY_VIDEO_CALL_ENABLED, defaults.videoCallEnabled),
            disabledClockStyles = parseEntityList(prefs.getString(KEY_DISABLED_CLOCK_STYLES, "")),
            standbyDockEnabled = prefs.getBoolean(KEY_STANDBY_DOCK_ENABLED, defaults.standbyDockEnabled),
            standbyMiniPlayerEnabled = prefs.getBoolean(KEY_STANDBY_MINI_PLAYER_ENABLED, defaults.standbyMiniPlayerEnabled),
            dynamicBackgroundEnabled = prefs.getBoolean(KEY_DYNAMIC_BACKGROUND_ENABLED, defaults.dynamicBackgroundEnabled),
        )
        cached = loaded
        _configFlow.value = loaded
        loaded
    }

    fun save(context: Context, config: EchoMuseConfig) = synchronized(lock) {
        val defaults = EchoMuseConfig()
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
            weatherLat = config.weatherLat.takeIf { it.isFinite() && it in -90.0..90.0 } ?: defaults.weatherLat,
            weatherLon = config.weatherLon.takeIf { it.isFinite() && it in -180.0..180.0 } ?: defaults.weatherLon,
            weatherCityName = config.weatherCityName.trim().ifBlank { defaults.weatherCityName },
            enabledClockStyles = config.enabledClockStyles.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            customRadioStationsJson = config.customRadioStationsJson.trim(),
            phoneGateAddress = config.phoneGateAddress.trim(),
            phoneGateName = config.phoneGateName.trim(),
            callSilencePreset = config.callSilencePreset.coerceIn(0, 2),
            callLimitMinutes = config.callLimitMinutes.coerceIn(1, 60),
            disabledClockStyles = config.disabledClockStyles.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        )
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_HA_URL, normalized.haUrl)
            .putString(KEY_HA_TOKEN, protectSecret(normalized.haToken))
            .putBoolean(KEY_HA_ACTIONS_ENABLED, normalized.haActionsEnabled)
            .putBoolean(KEY_HA_EVENTS_ENABLED, normalized.haEventsEnabled)
            .putString(KEY_HA_WEATHER_ENTITY, normalized.haWeatherEntity)
            .putString(KEY_HA_MEDIA_ENTITY, normalized.haMediaEntity)
            .putString(KEY_HA_WATCHED_ENTITIES, normalized.haWatchedEntities.joinToString(","))
            .putString(KEY_HA_QUICK_ENTITIES, normalized.haQuickEntities.joinToString(","))
            .putBoolean(KEY_FORWARD_EVENTS_TO_MUSE, normalized.forwardEventsToMuse)
            .putBoolean(KEY_ALLOW_MUSE_CALLS, normalized.allowMuseCalls)
            .putString(KEY_METERS_KEY, protectSecret(normalized.metersKey))
            .putInt(KEY_MIC_GAIN_DB, normalized.micGainDb)
            .putBoolean(KEY_AUTO_NIGHT_LIGHT, normalized.autoNightLight)
            .putString(KEY_CLOCK_STYLE, normalized.clockStyle)
            .putString(KEY_CLOCK_SKIN, normalized.clockSkin)
            .putBoolean(KEY_KIOSK_LAUNCHER_ENABLED, normalized.kioskLauncherEnabled)
            .putString(KEY_APP_LANGUAGE, normalized.appLanguage)
            .putBoolean(KEY_MORNING_BRIEFING_ENABLED, normalized.morningBriefingEnabled)
            .putLong(KEY_WEATHER_LAT_BITS, normalized.weatherLat.toBits())
            .putLong(KEY_WEATHER_LON_BITS, normalized.weatherLon.toBits())
            .putString(KEY_WEATHER_CITY_NAME, normalized.weatherCityName)
            .putBoolean(KEY_WEATHER_USE_HA_LOCATION, normalized.weatherUseHaLocation)
            .putString(KEY_ENABLED_CLOCK_STYLES, normalized.enabledClockStyles.joinToString(","))
            .putBoolean(KEY_TAP_ANYWHERE_TO_TALK, normalized.tapAnywhereToTalk)
            .putBoolean(KEY_ANALOG_SWEEP_SECONDS, normalized.analogSweepSeconds)
            .putBoolean(KEY_QUICK_ACTIONS_ENABLED, normalized.quickActionsEnabled)
            .putString(KEY_CUSTOM_RADIO_STATIONS_JSON, normalized.customRadioStationsJson)
            .putBoolean(KEY_PHONE_GATE_ENABLED, normalized.phoneGateEnabled)
            .putString(KEY_PHONE_GATE_ADDRESS, normalized.phoneGateAddress)
            .putString(KEY_PHONE_GATE_NAME, normalized.phoneGateName)
            .putInt(KEY_CALL_SILENCE_PRESET, normalized.callSilencePreset)
            .putInt(KEY_CALL_LIMIT_MINUTES, normalized.callLimitMinutes)
            .putBoolean(KEY_CALL_FULL_AVATAR_MODE, normalized.callFullAvatarMode)
            .putBoolean(KEY_VIDEO_CALL_ENABLED, normalized.videoCallEnabled)
            .putString(KEY_DISABLED_CLOCK_STYLES, normalized.disabledClockStyles.joinToString(","))
            .putBoolean(KEY_STANDBY_DOCK_ENABLED, normalized.standbyDockEnabled)
            .putBoolean(KEY_STANDBY_MINI_PLAYER_ENABLED, normalized.standbyMiniPlayerEnabled)
            .putBoolean(KEY_DYNAMIC_BACKGROUND_ENABLED, normalized.dynamicBackgroundEnabled)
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

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "echomuse_secrets_v1"
    private const val ENC_PREFIX = "enc:v1:"

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            gen.init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            gen.generateKey()
        }
    }.getOrNull()

    private fun protectSecret(plain: String): String {
        if (plain.isEmpty()) return ""
        val key = getOrCreateSecretKey() ?: return plain
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val enc = Base64.getEncoder()
            "$ENC_PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(ct)}"
        }.getOrElse { plain }
    }

    private fun unprotectSecret(stored: String): String {
        if (stored.isEmpty() || !stored.startsWith(ENC_PREFIX)) return stored
        val body = stored.removePrefix(ENC_PREFIX)
        val sep = body.indexOf(':')
        if (sep <= 0) return ""
        val key = getOrCreateSecretKey() ?: return ""
        return runCatching {
            val dec = Base64.getDecoder()
            val iv = dec.decode(body.substring(0, sep))
            val ct = dec.decode(body.substring(sep + 1))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }
}
