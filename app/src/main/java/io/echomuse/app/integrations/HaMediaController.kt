package io.echomuse.app.integrations

import org.json.JSONObject

class HaMediaController(
    private val ha: HomeAssistantClient,
    private val configProvider: () -> EchoMuseConfig,
) {
    suspend fun playMedia(
        contentId: String,
        contentType: String = "music",
        targetEntityId: String? = null,
    ): JSONObject {
        val cleanContentId = contentId.trim()
        if (cleanContentId.isEmpty() || cleanContentId.length > 512) {
            throw IllegalArgumentException("Invalid media content_id")
        }
        val cleanContentType = contentType.trim()
        if (cleanContentType.isEmpty() || cleanContentType.length > 64) {
            throw IllegalArgumentException("Invalid media content_type")
        }
        val (target, matchesConfigured) = resolveTarget(targetEntityId)
        val data = JSONObject()
            .put("media_content_id", cleanContentId)
            .put("media_content_type", cleanContentType)
        return if (matchesConfigured) {
            ha.callMediaServiceForConfiguredEntity("play_media", target, data)
        } else {
            ha.callService("media_player", "play_media", target, data)
        }
    }

    suspend fun control(
        action: String,
        targetEntityId: String? = null,
    ): JSONObject {
        val service = when (action.trim().lowercase()) {
            "play" -> "media_play"
            "pause" -> "media_pause"
            "toggle" -> "media_play_pause"
            "next" -> "media_next_track"
            "previous" -> "media_previous_track"
            "stop" -> "media_stop"
            else -> throw IllegalArgumentException("Unsupported HA media action: $action")
        }
        val (target, matchesConfigured) = resolveTarget(targetEntityId)
        return dispatch(service, target, matchesConfigured, null)
    }

    suspend fun setVolume(
        level: Double,
        targetEntityId: String? = null,
    ): JSONObject {
        if (level.isNaN() || level.isInfinite()) {
            throw IllegalArgumentException("Invalid volume level")
        }
        val clamped = level.coerceIn(0.0, 1.0)
        val (target, matchesConfigured) = resolveTarget(targetEntityId)
        val data = JSONObject().put("volume_level", clamped)
        return dispatch("volume_set", target, matchesConfigured, data)
    }

    suspend fun volumeStep(
        delta: Double,
        targetEntityId: String? = null,
    ): JSONObject {
        if (delta.isNaN() || delta.isInfinite() || delta == 0.0) {
            throw IllegalArgumentException("Invalid volume step delta")
        }
        val (target, matchesConfigured) = resolveTarget(targetEntityId)
        val currentSnapshot = ha.mediaFlow.value
        val currentVolume = if (currentSnapshot.entityId == target) currentSnapshot.volumeLevel else null
        if (currentVolume != null && !currentVolume.isNaN()) {
            val next = (currentVolume + delta).coerceIn(0.0, 1.0)
            val data = JSONObject().put("volume_level", next)
            return dispatch("volume_set", target, matchesConfigured, data)
        }
        val service = if (delta > 0.0) "volume_up" else "volume_down"
        return dispatch(service, target, matchesConfigured, null)
    }

    suspend fun seek(
        positionSec: Double,
        targetEntityId: String? = null,
    ): JSONObject {
        if (positionSec.isNaN() || positionSec.isInfinite()) {
            throw IllegalArgumentException("Invalid seek position")
        }
        val clamped = positionSec.coerceAtLeast(0.0)
        val (target, matchesConfigured) = resolveTarget(targetEntityId)
        val data = JSONObject().put("seek_position", clamped)
        return dispatch("media_seek", target, matchesConfigured, data)
    }

    private suspend fun dispatch(
        service: String,
        target: String,
        matchesConfigured: Boolean,
        data: JSONObject?,
    ): JSONObject = if (matchesConfigured) {
        ha.callMediaServiceForConfiguredEntity(service, target, data)
    } else {
        ha.callService("media_player", service, target, data)
    }

    private fun resolveTarget(targetEntityId: String?): Pair<String, Boolean> {
        val configured = configProvider().haMediaEntity.trim()
        val raw = targetEntityId?.trim()?.ifEmpty { null } ?: configured
        if (raw.isEmpty()) {
            throw IllegalStateException("No Home Assistant media entity is configured")
        }
        val valid = HomeAssistantClient.validateEntityId(raw)
        if (!valid.startsWith("media_player.")) {
            throw IllegalArgumentException("HA media target must be a media_player entity")
        }
        val matchesConfigured = configured.isNotEmpty() && valid == configured
        return valid to matchesConfigured
    }
}
