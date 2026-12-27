package io.echomuse.app.integrations

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EventStoreAndSceneTest {

    @Test
    fun eventStore_deduplicatesWithinTwoSeconds() {
        var now = 10_000L
        val store = EventStore(clockMs = { now })

        val first = store.emit("home.state", JSONObject().put("entity_id", "light.desk").put("state", "on"))
        assertNotNull(first)

        // Same payload with different key insertion order within 2s -> deduped
        now = 11_500L
        val duplicate = store.emit("home.state", JSONObject().put("state", "on").put("entity_id", "light.desk"))
        assertNull(duplicate)

        // Different payload within 2s -> accepted
        val different = store.emit("home.state", JSONObject().put("entity_id", "light.desk").put("state", "off"))
        assertNotNull(different)

        // Same original payload at exactly +2000ms -> accepted
        now = 12_000L
        val afterWindow = store.emit("home.state", JSONObject().put("entity_id", "light.desk").put("state", "on"))
        assertNotNull(afterWindow)
    }

    @Test
    fun eventStore_capsAtTwoHundredEvents() {
        var now = 0L
        val store = EventStore(maxEvents = 200, clockMs = { now++ })

        for (i in 1..250) {
            assertNotNull(store.emit("tick", JSONObject().put("n", i)))
        }

        val all = store.list(300)
        assertEquals(200, all.size)
        // Newest first
        assertEquals(250, all.first().payload.getInt("n"))
        assertEquals(51, all.last().payload.getInt("n"))
    }

    @Test
    fun eventStore_throttlesForwardingToFiveSeconds() {
        var now = 1_000L
        val store = EventStore(forwardMinIntervalMs = 5_000L, clockMs = { now })

        val e1 = store.emit("motion", JSONObject().put("room", "hall"), requestForward = true)!!
        val e2 = store.emit("motion", JSONObject().put("room", "kitchen"), requestForward = true)!!

        val firstPick = store.nextToForward()
        assertEquals(e1.id, firstPick?.id)
        store.markForwarded(e1.id)

        // Still inside 5s cooldown
        now = 5_999L
        assertNull(store.nextToForward())

        // After 5s cooldown
        now = 6_000L
        val secondPick = store.nextToForward()
        assertEquals(e2.id, secondPick?.id)
        store.markForwarded(e2.id)

        // No more pending
        now = 20_000L
        assertNull(store.nextToForward())
        assertTrue(store.list(10).all { it.forwarded })
    }

    @Test
    fun sceneRunner_putListRunTriggerAndDelete() = runBlocking {
        val executed = mutableListOf<Pair<String, JSONObject>>()
        var now = 100_000L
        val runner = SceneRunner { command, params ->
            executed.add(command to params)
            JSONObject().put("ok", true)
        }
        runner.clockMs = { now }

        val scene = LocalScene(
            id = "good_night",
            actions = listOf(
                "home.call" to JSONObject().put("domain", "light").put("service", "turn_off"),
                "display.set_brightness" to JSONObject().put("percent", 5),
            ),
            triggerEvent = "home.state",
            cooldownSec = 30,
        )
        runner.put(scene)
        assertEquals(1, runner.list().size)

        // Trigger by event
        val triggered1 = runner.onEvent("home.state", JSONObject().put("state", "on"))
        assertEquals(1, triggered1.size)
        assertTrue(triggered1[0].getBoolean("ok"))
        assertEquals(2, executed.size)

        // Within cooldown -> skipped
        now += 15_000L
        val triggeredCooldown = runner.onEvent("home.state", JSONObject())
        assertEquals(0, triggeredCooldown.size)

        // After cooldown -> runs again
        now += 20_000L
        val triggered2 = runner.onEvent("home.state", JSONObject())
        assertEquals(1, triggered2.size)
        assertEquals(4, executed.size)

        // Explicit run works
        val manual = runner.run("good_night")
        assertTrue(manual.getBoolean("ok"))
        assertEquals(6, executed.size)

        // Delete
        assertTrue(runner.delete("good_night"))
        assertFalse(runner.delete("good_night"))
        assertEquals(0, runner.list().size)
    }

    @Test
    fun sceneRunner_enforcesLimits() {
        val runner = SceneRunner { _, _ -> JSONObject() }

        // 0 actions rejected
        try {
            runner.put(LocalScene(id = "empty", actions = emptyList()))
            fail("0 actions should fail")
        } catch (_: IllegalArgumentException) {
        }

        // 11 actions rejected
        try {
            val actions = (1..11).map { "cmd.$it" to JSONObject() }
            runner.put(LocalScene(id = "too_many", actions = actions))
            fail("11 actions should fail")
        } catch (_: IllegalArgumentException) {
        }

        // Max 100 scenes
        for (i in 1..100) {
            runner.put(LocalScene(id = "scene_$i", actions = listOf("cmd" to JSONObject())))
        }
        try {
            runner.put(LocalScene(id = "scene_101", actions = listOf("cmd" to JSONObject())))
            fail("101st scene should fail")
        } catch (_: IllegalStateException) {
        }
    }
}
