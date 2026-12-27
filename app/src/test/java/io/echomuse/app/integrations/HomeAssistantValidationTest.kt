package io.echomuse.app.integrations

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class HomeAssistantValidationTest {

    @Test
    fun validateBaseUrl_acceptsValidHttpAndHttps() {
        assertEquals("http://192.168.1.10:8123", HomeAssistantClient.validateBaseUrl("http://192.168.1.10:8123/"))
        assertEquals("https://ha.example.com", HomeAssistantClient.validateBaseUrl("  https://ha.example.com///  "))
        assertEquals("https://ha.example.com/hass", HomeAssistantClient.validateBaseUrl("https://ha.example.com/hass/"))
    }

    @Test
    fun validateBaseUrl_rejectsCredsQueryFragmentAndBadSchemes() {
        val badUrls = listOf(
            "",
            "   ",
            "ftp://ha.example.com",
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

    private fun expectIllegalArgument(message: String, block: () -> Unit) {
        try {
            block()
            fail(message)
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
