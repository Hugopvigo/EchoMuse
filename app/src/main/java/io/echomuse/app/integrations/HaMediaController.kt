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
        return if (matchesConfigured) {
            ha.callMediaServiceForConfiguredEntity(service, target, null)
        } else {
            ha.callService("media_player", service, target, null)
        }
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
