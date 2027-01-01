package io.echomuse.app.integrations

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.OffsetDateTime

class HomeAssistantValidationTest {

    @Test
    fun validateBaseUrl_acceptsValidHttpAndHttps() {
        assertEquals("http://192.168.1.10:8123", HomeAssistantClient.validateBaseUrl("http://192.168.1.10:8123/"))
        assertEquals("http://homeassistant.local:8123", HomeAssistantClient.validateBaseUrl("http://homeassistant.local:8123/"))
        assertEquals("https://ha.example.com", HomeAssistantClient.validateBaseUrl("  https://ha.example.com///  "))
        assertEquals("https://ha.example.com/hass", HomeAssistantClient.validateBaseUrl("https://ha.example.com/hass/"))
    }

    @Test
    fun validateBaseUrl_rejectsCredsQueryFragmentPublicHttpAndBadSchemes() {
        val badUrls = listOf(
            "",
            "   ",
            "ftp://ha.example.com",
            "http://ha.example.com:8123",
            "http://user:pass@ha.example.com:8123",
            "https://token@ha.example.com",
            "https://ha.example.com?token=secret",
            "https://ha.example.com#section",
            "ha.example.com:8123",
        )
        for (url in badUrls) {
            expectIllegalArgument("URL should be rejected: $url") {
                HomeAssistantClient.validateBaseUrl(url)
            }
        }
    }

    @Test
    fun validateServiceCall_rejectsDisallowedDomains() {
        for (domain in listOf("shell_command", "homeassistant", "hassio", "lock", "alarm_control_panel")) {
            expectIllegalArgument("domain '$domain' must be rejected") {
                HomeAssistantClient.validateServiceCall(domain, "turn_off", "light.desk", null)
            }
        }
    }

    @Test
    fun validateEntityId_enforcesStrictRegex() {
        assertEquals("light.living_room", HomeAssistantClient.validateEntityId("light.living_room"))
        assertEquals("sensor.temp_1", HomeAssistantClient.validateEntityId("  sensor.temp_1  "))

        val badIds = listOf(
            "",
            "all",
            "light.*",
            "Light.living_room",
            "light.living-room",
            "light.a.b",
            "light",
            "../api/config",
            "light.a b",
        )
        for (id in badIds) {
            expectIllegalArgument("entity_id should be rejected: $id") {
                HomeAssistantClient.validateEntityId(id)
            }
        }
    }

    @Test
    fun validateDomainOrService_enforcesRegexAndLength() {
        assertEquals("media_player", HomeAssistantClient.validateDomainOrService("media_player"))
        assertEquals("turn_on", HomeAssistantClient.validateDomainOrService("turn_on"))

        expectIllegalArgument("uppercase rejected") {
            HomeAssistantClient.validateDomainOrService("Light")
        }
        expectIllegalArgument("over 80 chars rejected") {
            HomeAssistantClient.validateDomainOrService("a".repeat(81))
        }
        expectIllegalArgument("hyphen rejected") {
            HomeAssistantClient.validateDomainOrService("turn-on")
        }
    }

    @Test
    fun validateServiceCall_rejectsForbiddenWildcardKeys() {
        val forbiddenKeys = listOf("target", "area_id", "device_id", "floor_id", "label_id")
        for (key in forbiddenKeys) {
            val data = JSONObject().put(key, "living_room")
            expectIllegalArgument("forbidden key '$key' must be rejected") {
                HomeAssistantClient.validateServiceCall("light", "turn_on", "light.desk", data)
            }
        }

        val nested = JSONObject().put("nested", JSONObject().put("area_id", "kitchen"))
        expectIllegalArgument("nested forbidden key must be rejected") {
            HomeAssistantClient.validateServiceCall("light", "turn_on", "light.desk", nested)
        }

        val wildcardEntity = JSONObject().put("entity_id", "all")
        expectIllegalArgument("data.entity_id=all must be rejected") {
            HomeAssistantClient.validateServiceCall("light", "turn_on", "light.desk", wildcardEntity)
        }

        val wildcardArray = JSONObject().put("entity_id", JSONArray().put("light.*"))
        expectIllegalArgument("data.entity_id wildcard array must be rejected") {
            HomeAssistantClient.validateServiceCall("light", "turn_on", "light.desk", wildcardArray)
        }
    }

    @Test
    fun validateServiceCall_enforcesMaxTwentyEntities() {
        val twenty = (1..20).joinToString(",") { "light.lamp_$it" }
        val (domain, service, entities) = HomeAssistantClient.validateServiceCall(
            "light",
            "turn_off",
            twenty,
            JSONObject().put("transition", 2),
        )
        assertEquals("light", domain)
        assertEquals("turn_off", service)
        assertEquals(20, entities.size)

        val twentyOne = (1..21).joinToString(",") { "light.lamp_$it" }
        expectIllegalArgument("21 entities must be rejected") {
            HomeAssistantClient.validateServiceCall("light", "turn_off", twentyOne, null)
        }

        expectIllegalArgument("empty entities must be rejected") {
            HomeAssistantClient.validateServiceCall("light", "turn_off", "   ", null)
        }
    }

    @Test
    fun parseEntityState_extractsRichLightClimateCoverAndSensorAttributes() {
        val lightObj = JSONObject()
            .put("entity_id", "light.living_room")
            .put("state", "on")
            .put(
                "attributes",
                JSONObject()
                    .put("friendly_name", "Living Room")
                    .put("brightness", 180)
                    .put("color_temp_kelvin", 3200)
                    .put("supported_color_modes", JSONArray().put("color_temp").put("hs")),
            )
        val light = HomeAssistantClient.parseEntityState(lightObj)
        assertNotNull(light)
        assertEquals("light.living_room", light!!.entityId)
        assertEquals("Living Room", light.friendlyName)
        assertEquals(180, light.brightness)
        assertEquals(3200, light.colorTempKelvin)
        assertTrue(light.supportsBrightness)
        assertTrue(light.supportsColorTemp)

        val miredLightObj = JSONObject()
            .put("entity_id", "light.desk")
            .put("state", "on")
            .put(
                "attributes",
                JSONObject()
                    .put("color_temp", 250)
                    .put("supported_color_modes", JSONArray().put("color_temp")),
            )
        val miredLight = HomeAssistantClient.parseEntityState(miredLightObj)!!
        assertEquals(4000, miredLight.colorTempKelvin)
        assertTrue(miredLight.supportsBrightness)
        assertTrue(miredLight.supportsColorTemp)

        val onOffLightObj = JSONObject()
            .put("entity_id", "light.porch")
            .put("state", "off")
            .put(
                "attributes",
                JSONObject().put("supported_color_modes", JSONArray().put("onoff")),
            )
        val onOffLight = HomeAssistantClient.parseEntityState(onOffLightObj)!!
        assertFalse(onOffLight.supportsBrightness)
        assertFalse(onOffLight.supportsColorTemp)

        val climateObj = JSONObject()
            .put("entity_id", "climate.thermostat")
            .put("state", "heat")
            .put(
                "attributes",
                JSONObject()
                    .put("friendly_name", "Hallway")
                    .put("current_temperature", 20.5)
                    .put("temperature", 22.0),
            )
        val climate = HomeAssistantClient.parseEntityState(climateObj)!!
        assertEquals(20.5, climate.currentTemperature!!, 0.001)
        assertEquals(22.0, climate.targetTemperature!!, 0.001)

        val coverObj = JSONObject()
            .put("entity_id", "cover.blinds")
            .put("state", "open")
            .put("attributes", JSONObject().put("current_position", 65))
        val cover = HomeAssistantClient.parseEntityState(coverObj)!!
        assertEquals(65, cover.coverPosition)

        val sensorObj = JSONObject()
            .put("entity_id", "sensor.energy_today")
            .put("state", "12.4")
            .put("attributes", JSONObject().put("unit_of_measurement", "kWh"))
        val sensor = HomeAssistantClient.parseEntityState(sensorObj)!!
        assertEquals("kWh", sensor.unitOfMeasurement)
    }

    @Test
    fun resolveArtworkRequest_isolatesBearerTokenFromExternalHosts() {
        val baseUrl = "http://192.168.1.10:8123"

        val relative = HomeAssistantClient.resolveArtworkRequest(
            baseUrl,
            "/api/media_player_proxy/media_player.living?token=abc",
        )
        assertEquals(
            "http://192.168.1.10:8123/api/media_player_proxy/media_player.living?token=abc" to true,
            relative,
        )

        val sameOrigin = HomeAssistantClient.resolveArtworkRequest(
            baseUrl,
            "http://192.168.1.10:8123/api/media_player_proxy/media_player.living",
        )
        assertEquals(
            "http://192.168.1.10:8123/api/media_player_proxy/media_player.living" to true,
            sameOrigin,
        )

        val externalHttps = HomeAssistantClient.resolveArtworkRequest(
            baseUrl,
            "https://i.scdn.co/image/ab67616d0000b273",
        )
        assertEquals(
            "https://i.scdn.co/image/ab67616d0000b273" to false,
            externalHttps,
        )

        val differentPortHttps = HomeAssistantClient.resolveArtworkRequest(
            "https://ha.example.com",
            "https://ha.example.com:8443/art.jpg",
        )
        assertEquals("https://ha.example.com:8443/art.jpg" to false, differentPortHttps)

        assertNull(HomeAssistantClient.resolveArtworkRequest(baseUrl, "http://evil.example.com/art.jpg"))
        assertNull(HomeAssistantClient.resolveArtworkRequest(baseUrl, "//evil.example.com/art.jpg"))
        assertNull(HomeAssistantClient.resolveArtworkRequest(baseUrl, "https://user:pass@evil.example.com/art.jpg"))
        assertNull(HomeAssistantClient.resolveArtworkRequest(baseUrl, "   "))
    }

    @Test
    fun parseMediaSnapshot_extractsDurationPositionAndTimestamp() {
        val ts = "2026-12-27T22:15:54.500+00:00"
        val expectedMs = OffsetDateTime.parse(ts).toInstant().toEpochMilli()
        val obj = JSONObject()
            .put("entity_id", "media_player.spotify")
            .put("state", "playing")
            .put(
                "attributes",
                JSONObject()
                    .put("media_title", "Midnight City")
                    .put("media_artist", "M83")
                    .put("media_album_name", "Hurry Up, We're Dreaming")
                    .put("entity_picture", "/api/media_player_proxy/media_player.spotify?token=xyz")
                    .put("volume_level", 0.65)
                    .put("media_duration", 243.5)
                    .put("media_position", 42.0)
                    .put("media_position_updated_at", ts),
            )

        val snap = HomeAssistantClient.parseMediaSnapshot("http://192.168.1.10:8123", obj)
        assertEquals("media_player.spotify", snap.entityId)
        assertEquals("playing", snap.state)
        assertEquals("Midnight City", snap.title)
        assertEquals("M83", snap.artist)
        assertEquals("Hurry Up, We're Dreaming", snap.album)
        assertEquals("http://192.168.1.10:8123/api/media_player_proxy/media_player.spotify?token=xyz", snap.entityPictureUrl)
        assertEquals(0.65, snap.volumeLevel!!, 0.001)
        assertEquals(243.5, snap.durationSec!!, 0.001)
        assertEquals(42.0, snap.positionSec!!, 0.001)
        assertEquals(expectedMs, snap.positionUpdatedAtMs)
        assertNull(snap.artwork)

        val badTsObj = JSONObject()
            .put("entity_id", "media_player.spotify")
            .put("state", "idle")
            .put("attributes", JSONObject().put("media_position_updated_at", "not-a-timestamp"))
        val badSnap = HomeAssistantClient.parseMediaSnapshot("http://192.168.1.10:8123", badTsObj)
        assertEquals(0L, badSnap.positionUpdatedAtMs)
        assertNull(badSnap.durationSec)
        assertNull(badSnap.positionSec)
    }

    private fun expectIllegalArgument(message: String, block: () -> Unit) {
        try {
            block()
            fail(message)
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
