package io.echomuse.app.service

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EndWordsAndQuickActionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        MicGate.resetForTest()
    }

    @Test
    fun micGateReadsSysfsValuesAndCachesFor300Ms() {
        val gateFile = tmp.newFile("gate_state")
        gateFile.writeText("1\n")
        MicGate.resetForTest(gateFile)

        assertEquals(true, MicGate.muted(nowElapsedMs = 1000L))

        // Change file within 300 ms window -> still returns cached true.
        gateFile.writeText("0\n")
        assertEquals(true, MicGate.muted(nowElapsedMs = 1299L))

        // At +300 ms -> re-reads file and observes unmuted (false).
        assertEquals(false, MicGate.muted(nowElapsedMs = 1300L))

        // Missing file -> null.
        val missing = File(tmp.root, "does-not-exist")
        MicGate.resetForTest(missing)
        assertNull(MicGate.muted(nowElapsedMs = 2000L))
    }

    @Test
    fun endWordsMatchesBilingualGoodbyesWithAccentsRepeatsAndPoliteTails() {
        assertTrue(EndWords.matches("¡Adiós!"))
        assertTrue(EndWords.matches("Adiós, adiós"))
        assertTrue(EndWords.matches("adiosadios"))
        assertTrue(EndWords.matches("Hasta luego, gracias."))
        assertTrue(EndWords.matches("Cuelga, por favor"))
        assertTrue(EndWords.matches("Eso es todo, gracias"))
        assertTrue(EndWords.matches("That's all, please"))
        assertTrue(EndWords.matches("Goodbye please"))
        assertTrue(EndWords.matches("End call"))
        assertTrue(EndWords.matches("Hang up"))
        assertTrue(EndWords.matches("Bye bye"))

        // Non-end phrases must not trigger.
        assertFalse(EndWords.matches("Gracias"))
        assertFalse(EndWords.matches("Por favor"))
        assertFalse(EndWords.matches("Fin"))
        assertFalse(EndWords.matches("¿Qué tal el fin de semana?"))
        assertFalse(EndWords.matches(""))
    }

    @Test
    fun endWordsFirstOnlyRequiresFirstUtterance() {
        val firstWords = listOf(
            "Cancela",
            "Cancelar",
            "Nada",
            "Olvídalo",
            "Déjalo ya",
            "Déjalo",
            "Para",
            "Stop",
            "Cancel",
            "Never mind",
            "Nothing",
            "Olvídalo, por favor",
        )
        for (phrase in firstWords) {
            assertTrue("Expected '$phrase' to match on firstUtterance=true", EndWords.matches(phrase, firstUtterance = true))
            assertFalse("Expected '$phrase' NOT to match on firstUtterance=false", EndWords.matches(phrase, firstUtterance = false))
        }
    }

    @Test
    fun quickActionsMatchesBuiltInMusicVolumeBrightnessNightAndRadio() {
        val qa = QuickActions(File(tmp.root, QuickActions.FILE_NAME))

        // Music: explicit phrases work regardless of musicActive.
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PLAY), qa.match("Pon música", musicActive = false))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PLAY), qa.match("Reproduce", musicActive = false))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PLAY), qa.match("Play", musicActive = false))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PAUSE), qa.match("Para la música", musicActive = false))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.RESTART), qa.match("Desde el principio", musicActive = false))

        // Music: bare transport words depend on musicActive.
        assertEquals(QuickActionMatch.Media(QuickMediaAction.NEXT), qa.match("Siguiente", musicActive = true))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.NEXT), qa.match("Next", musicActive = true))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PREVIOUS), qa.match("Anterior", musicActive = true))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PREVIOUS), qa.match("Previous", musicActive = true))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.PAUSE), qa.match("Pausa", musicActive = true))
        assertEquals(QuickActionMatch.Media(QuickMediaAction.RESTART), qa.match("Restart", musicActive = true))
        assertNull(qa.match("Siguiente", musicActive = false))
        assertNull(qa.match("Anterior", musicActive = false))

        // Volume & small step detection.
        assertEquals(QuickActionMatch.Volume(up = true, small = false), qa.match("Sube el volumen"))
        assertEquals(QuickActionMatch.Volume(up = true, small = true), qa.match("Sube un poco el volumen"))
        assertEquals(QuickActionMatch.Volume(up = false, small = false), qa.match("Volume down"))
        assertEquals(QuickActionMatch.Volume(up = false, small = true), qa.match("Volume down a little"))

        // Brightness.
        assertEquals(QuickActionMatch.Brightness(up = true, small = false), qa.match("Sube el brillo"))
        assertEquals(QuickActionMatch.Brightness(up = false, small = true), qa.match("Brightness down a little"))

        // Night mode & Radio stop.
        assertEquals(QuickActionMatch.NightMode, qa.match("Modo noche"))
        assertEquals(QuickActionMatch.NightMode, qa.match("Night mode"))
        assertEquals(QuickActionMatch.RadioStop, qa.match("Para la radio"))
        assertEquals(QuickActionMatch.RadioStop, qa.match("Stop radio"))
    }

    @Test
    fun quickActionsRejectsQuestions() {
        val qa = QuickActions(File(tmp.root, QuickActions.FILE_NAME))
        val questions = listOf(
            "¿Qué hora es?",
            "que es esto",
            "cual es la siguiente cancion",
            "como sube el volumen",
            "cuando para la radio",
            "por que para la musica",
            "what is playing",
            "how do I turn up the volume",
            "why did the radio stop",
            "tell me a joke",
            "dime el tiempo",
        )
        for (q in questions) {
            assertNull("Expected question '$q' to be rejected", qa.match(q, musicActive = true))
        }
    }

    @Test
    fun quickActionsCustomPhrasesPersistAndExposeMuseCommands() {
        val storeFile = File(tmp.root, QuickActions.FILE_NAME)
        val qa = QuickActions(storeFile)

        // Add via Muse command quick.add (only allowlisted safe local commands)
        val stepsJson = JSONArray()
            .put(JSONObject().put("command", "audio.set_volume").put("params", JSONObject().put("percent", 30)))
            .put(JSONObject().put("command", "radio.stop"))
        val addRes = qa.executeCommand(
            "quick.add",
            JSONObject().put("phrase", "Buenas noches").put("steps", stepsJson),
        )
        assertTrue(addRes.getBoolean("added"))
        assertEquals(2, addRes.getInt("steps_count"))

        // Reload from disk in a fresh instance
        val reloaded = QuickActions(storeFile)
        assertEquals(1, reloaded.list().size)
        val matched = reloaded.match("buenas noches", musicActive = false)
        assertTrue(matched is QuickActionMatch.Custom)
        val custom = matched as QuickActionMatch.Custom
        assertEquals("Buenas noches", custom.phrase)
        assertEquals(2, custom.steps.size)
        assertEquals("audio.set_volume", custom.steps[0].command)
        assertEquals("radio.stop", custom.steps[1].command)

        // List via Muse command quick.list
        val listRes = reloaded.executeCommand("quick.list", JSONObject())
        assertEquals(1, listRes.getJSONArray("actions").length())

        // Remove via Muse command quick.remove
        val rmRes = reloaded.executeCommand("quick.remove", JSONObject().put("phrase", "buenas noches"))
        assertTrue(rmRes.getBoolean("removed"))
        assertTrue(reloaded.list().isEmpty())
        assertNull(reloaded.match("buenas noches"))
    }

    @Test
    fun quickActionsRejectsDisallowedCommandsAndClearsOnUnpair() {
        val storeFile = File(tmp.root, QuickActions.FILE_NAME)
        val qa = QuickActions(storeFile)

        // Disallowed command (e.g. home.call) is rejected via Muse command
        val forbiddenSteps = JSONArray()
            .put(JSONObject().put("command", "home.call").put("params", JSONObject().put("domain", "lock")))
        val ex = runCatching {
            qa.executeCommand(
                "quick.add",
                JSONObject().put("phrase", "Abre la puerta").put("steps", forbiddenSteps),
            )
        }.exceptionOrNull()
        assertTrue(ex is io.github.muserooms.muse.protocol.CommandFailure)
        assertEquals("forbidden_command", (ex as io.github.muserooms.muse.protocol.CommandFailure).code)
        assertTrue(qa.list().isEmpty())

        // Disallowed commands tampered on disk are filtered out on load
        storeFile.writeText(
            JSONObject().put(
                "actions",
                JSONArray().put(
                    JSONObject()
                        .put("phrase", "Tampered")
                        .put("steps", forbiddenSteps),
                ),
            ).toString(),
        )
        val reloaded = QuickActions(storeFile)
        assertTrue(reloaded.list().isEmpty())

        // Valid action is cleared on clear()
        reloaded.add("Noche", listOf(QuickStep("radio.stop")))
        assertEquals(1, reloaded.list().size)
        reloaded.clear()
        assertTrue(reloaded.list().isEmpty())
        assertFalse(storeFile.exists())
    }
}
