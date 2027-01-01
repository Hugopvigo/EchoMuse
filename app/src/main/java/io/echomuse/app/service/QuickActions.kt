package io.echomuse.app.service

import android.content.Context
import io.github.muserooms.muse.protocol.Command
import io.github.muserooms.muse.protocol.CommandFailure
import io.github.muserooms.muse.protocol.JsonType
import io.github.muserooms.muse.protocol.Parameter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.Locale

enum class QuickMediaAction {
    NEXT,
    PREVIOUS,
    PLAY,
    PAUSE,
    RESTART,
}

data class QuickStep(
    val command: String,
    val params: JSONObject = JSONObject(),
)

data class CustomQuickAction(
    val phrase: String,
    val steps: List<QuickStep>,
)

sealed class QuickActionMatch {
    data class Media(val action: QuickMediaAction) : QuickActionMatch()
    data class Volume(val up: Boolean, val small: Boolean) : QuickActionMatch()
    data class Brightness(val up: Boolean, val small: Boolean) : QuickActionMatch()
    data object NightMode : QuickActionMatch()
    data object RadioStop : QuickActionMatch()
    data class Custom(val phrase: String, val steps: List<QuickStep>) : QuickActionMatch()
}

/**
 * Bilingual (Spanish + English) local quick-action matcher and JSON persistence
 * (`filesDir/quick-actions.json`) for short voice commands after "Hey Muse".
 */
class QuickActions(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    private val entries = LinkedHashMap<String, CustomQuickAction>()

    init {
        loadFromDisk()
    }

    @Synchronized
    fun add(phrase: String, steps: List<QuickStep>): CustomQuickAction {
        val trimmed = phrase.trim()
        val key = normalizePhrase(trimmed)
        require(key.isNotEmpty()) { "phrase must not be blank" }
        require(steps.isNotEmpty()) { "steps must not be empty" }
        require(steps.size <= MAX_STEPS_PER_ACTION) { "too many steps (max $MAX_STEPS_PER_ACTION)" }
        require(steps.all { it.command.isNotBlank() }) { "every step must have a non-blank command" }
        val disallowed = steps.firstOrNull { !isAllowedStepCommand(it.command) }
        require(disallowed == null) { "command not allowed in quick action: ${disallowed?.command}" }
        if (key !in entries && entries.size >= MAX_ACTIONS) {
            throw IllegalStateException("maximum of $MAX_ACTIONS custom quick actions reached")
        }
        val entry = CustomQuickAction(trimmed, steps.toList())
        val previous = entries[key]
        entries[key] = entry
        try {
            saveToDisk()
        } catch (e: IOException) {
            if (previous != null) entries[key] = previous else entries.remove(key)
            throw e
        }
        return entry
    }

    @Synchronized
    fun remove(phrase: String): Boolean {
        val key = normalizePhrase(phrase)
        if (key.isEmpty()) return false
        val previous = entries.remove(key) ?: return false
        try {
            saveToDisk()
        } catch (e: IOException) {
            entries[key] = previous
            throw e
        }
        return true
    }

    @Synchronized
    fun clear() {
        entries.clear()
        runCatching {
            if (file.exists()) file.delete()
            File(file.parentFile, "${file.name}.tmp").delete()
        }
    }

    @Synchronized
    fun list(): List<CustomQuickAction> = entries.values.toList()

    fun match(said: String, musicActive: Boolean = false): QuickActionMatch? {
        if (said.isBlank()) return null
        if (said.contains('?') || said.contains('¿')) return null

        val norm = normalizePhrase(said)
        if (norm.isEmpty()) return null
        if (isQuestion(norm)) return null

        // 1. Custom registered phrases take precedence over built-ins.
        val custom = synchronized(this) { entries[norm] }
        if (custom != null) {
            return QuickActionMatch.Custom(custom.phrase, custom.steps)
        }

        // 2. Radio stop (check before generic pause/stop).
        if (norm in RADIO_STOP_PHRASES) {
            return QuickActionMatch.RadioStop
        }

        // 3. Night mode.
        if (norm in NIGHT_MODE_PHRASES) {
            return QuickActionMatch.NightMode
        }

        // 4. Volume up / down (detecting "a little" / "un poco" for small step).
        matchVolume(norm)?.let { return it }

        // 5. Brightness up / down (detecting "a little" / "un poco" for small step).
        matchBrightness(norm)?.let { return it }

        // 6. Built-in music intents.
        return matchMusic(norm, musicActive)
    }

    fun buildMuseCommands(guard: suspend (String, JSONObject) -> JSONObject): List<Command> = listOf(
        Command(
            name = "quick.add",
            description = "Register or update a local quick-action voice phrase and its command steps.",
            required = mapOf(
                "phrase" to Parameter(JsonType.STRING, "Short trigger phrase (Spanish or English)."),
                "steps" to Parameter(JsonType.STRING, "JSON array of {command, params?} objects to run locally."),
            ),
        ) { params -> guard("quick.add", params) },
        Command(
            name = "quick.list",
            description = "List all registered custom local quick-action voice phrases.",
        ) { params -> guard("quick.list", params) },
        Command(
            name = "quick.remove",
            description = "Remove a registered custom local quick-action voice phrase.",
            required = mapOf("phrase" to Parameter(JsonType.STRING, "Registered phrase to remove.")),
        ) { params -> guard("quick.remove", params) },
    )

    fun executeCommand(name: String, params: JSONObject): JSONObject = when (name) {
        "quick.add" -> {
            val phrase = params.optString("phrase", "").trim()
            val steps = parseSteps(params.opt("steps"))
            if (phrase.isEmpty() || steps.isEmpty()) {
                throw CommandFailure("invalid_params", "phrase and non-empty steps are required")
            }
            val disallowed = steps.firstOrNull { !isAllowedStepCommand(it.command) }
            if (disallowed != null) {
                throw CommandFailure(
                    "forbidden_command",
                    "command '${disallowed.command}' is not allowed in local quick actions",
                )
            }
            val saved = try {
                add(phrase, steps)
            } catch (e: IllegalArgumentException) {
                throw CommandFailure("invalid_params", e.message ?: "invalid quick action")
            } catch (e: IllegalStateException) {
                throw CommandFailure("limit_reached", e.message ?: "quick action limit reached")
            } catch (_: IOException) {
                throw CommandFailure("storage_error", "failed to save quick action")
            }
            JSONObject()
                .put("added", true)
                .put("phrase", saved.phrase)
                .put("steps_count", saved.steps.size)
        }
        "quick.list" -> {
            val arr = JSONArray()
            for (action in list()) {
                arr.put(actionToJson(action))
            }
            JSONObject().put("actions", arr)
        }
        "quick.remove" -> {
            val phrase = params.optString("phrase", "").trim()
            if (phrase.isEmpty()) {
                throw CommandFailure("invalid_params", "phrase is required")
            }
            val removed = try {
                remove(phrase)
            } catch (_: IOException) {
                throw CommandFailure("storage_error", "failed to update quick actions")
            }
            JSONObject()
                .put("removed", removed)
                .put("phrase", phrase)
        }
        else -> throw CommandFailure("unsupported", "unknown quick-action command: $name")
    }

    private fun matchVolume(norm: String): QuickActionMatch.Volume? {
        val small = hasSmallModifier(norm)
        val core = stripSmallModifiers(norm)
        return when {
            core in VOLUME_UP_PHRASES -> QuickActionMatch.Volume(up = true, small = small)
            core in VOLUME_DOWN_PHRASES -> QuickActionMatch.Volume(up = false, small = small)
            else -> null
        }
    }

    private fun matchBrightness(norm: String): QuickActionMatch.Brightness? {
        val small = hasSmallModifier(norm)
        val core = stripSmallModifiers(norm)
        return when {
            core in BRIGHTNESS_UP_PHRASES -> QuickActionMatch.Brightness(up = true, small = small)
            core in BRIGHTNESS_DOWN_PHRASES -> QuickActionMatch.Brightness(up = false, small = small)
            else -> null
        }
    }

    private fun matchMusic(norm: String, musicActive: Boolean): QuickActionMatch.Media? {
        val explicit = when (norm) {
            in MUSIC_PLAY_PHRASES -> QuickMediaAction.PLAY
            in MUSIC_PAUSE_EXPLICIT_PHRASES -> QuickMediaAction.PAUSE
            in MUSIC_NEXT_EXPLICIT_PHRASES -> QuickMediaAction.NEXT
            in MUSIC_PREV_EXPLICIT_PHRASES -> QuickMediaAction.PREVIOUS
            in MUSIC_RESTART_EXPLICIT_PHRASES -> QuickMediaAction.RESTART
            else -> null
        }
        if (explicit != null) return QuickActionMatch.Media(explicit)
        if (!musicActive) return null

        val activeOnly = when (norm) {
            in MUSIC_NEXT_ACTIVE_PHRASES -> QuickMediaAction.NEXT
            in MUSIC_PREV_ACTIVE_PHRASES -> QuickMediaAction.PREVIOUS
            in MUSIC_PAUSE_ACTIVE_PHRASES -> QuickMediaAction.PAUSE
            in MUSIC_RESTART_ACTIVE_PHRASES -> QuickMediaAction.RESTART
            else -> null
        }
        return activeOnly?.let { QuickActionMatch.Media(it) }
    }

    private fun loadFromDisk() {
        if (!file.isFile) return
        try {
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("actions") ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val phrase = obj.optString("phrase", "").trim()
                val steps = parseSteps(obj.optJSONArray("steps"))
                    .filter { isAllowedStepCommand(it.command) }
                val key = normalizePhrase(phrase)
                if (key.isNotEmpty() && steps.isNotEmpty()) {
                    entries[key] = CustomQuickAction(phrase, steps)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveToDisk() {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("failed to create directory ${parent.absolutePath}")
        }
        val arr = JSONArray()
        for (action in entries.values) {
            arr.put(actionToJson(action))
        }
        val payload = JSONObject().put("actions", arr).toString(2).toByteArray(Charsets.UTF_8)
        val tmp = File(parent, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(payload)
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun actionToJson(action: CustomQuickAction): JSONObject {
        val stepsArr = JSONArray()
        for (step in action.steps) {
            stepsArr.put(
                JSONObject()
                    .put("command", step.command)
                    .put("params", JSONObject(step.params.toString()))
            )
        }
        return JSONObject()
            .put("phrase", action.phrase)
            .put("steps", stepsArr)
    }

    private fun parseSteps(raw: Any?): List<QuickStep> {
        val arr = when (raw) {
            is JSONArray -> raw
            is String -> raw.trim().takeIf { it.startsWith("[") }?.let {
                runCatching { JSONArray(it) }.getOrNull()
            }
            else -> null
        } ?: return emptyList()

        val result = ArrayList<QuickStep>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val cmd = obj.optString("command", "").trim()
            if (cmd.isEmpty()) continue
            val paramsObj = when (val p = obj.opt("params")) {
                is JSONObject -> JSONObject(p.toString())
                is String -> p.trim().takeIf { it.startsWith("{") }?.let {
                    runCatching { JSONObject(it) }.getOrNull()
                } ?: JSONObject()
                else -> JSONObject()
            }
            result.add(QuickStep(cmd, paramsObj))
        }
        return result
    }

    companion object {
        const val FILE_NAME = "quick-actions.json"
        const val MAX_ACTIONS = 50
        const val MAX_STEPS_PER_ACTION = 5

        /**
         * Commands allowed in voice-triggered custom quick actions.
         * Sensitive commands (Home Assistant actions, automations, call requests, chat/quick management)
         * are excluded because anyone near the device can trigger a quick phrase without authentication.
         */
        val ALLOWED_STEP_COMMANDS: Set<String> = setOf(
            "audio.set_volume",
            "display.set_brightness",
            "display.card",
            "media.play",
            "media.pause",
            "media.next",
            "media.previous",
            "radio.play",
            "radio.stop",
            "focus.start",
            "focus.stop",
            "screen.show",
            "screen.clear",
            "alarm.stop",
            "timer.set",
        )

        fun isAllowedStepCommand(command: String): Boolean = command.trim() in ALLOWED_STEP_COMMANDS

        private val QUESTION_PREFIXES = listOf(
            "que",
            "cual",
            "cuales",
            "como",
            "cuando",
            "por que",
            "what",
            "whats",
            "how",
            "why",
            "tell me",
            "dime",
        )

        private val SMALL_MODIFIERS = listOf(
            "un poquito",
            "un poco",
            "poquito",
            "a little bit",
            "a little",
            "a bit",
            "slightly",
        )

        private val RADIO_STOP_PHRASES = setOf(
            "stop radio",
            "stop the radio",
            "turn off radio",
            "turn off the radio",
            "para la radio",
            "deten la radio",
            "apaga la radio",
            "quita la radio",
        )

        private val NIGHT_MODE_PHRASES = setOf(
            "night mode",
            "modo noche",
            "modo nocturno",
            "activar modo noche",
            "toggle night mode",
        )

        private val VOLUME_UP_PHRASES = setOf(
            "volume up",
            "turn up",
            "turn it up",
            "turn up volume",
            "turn up the volume",
            "turn the volume up",
            "louder",
            "sube volumen",
            "sube el volumen",
            "subir volumen",
            "subir el volumen",
            "mas volumen",
            "mas alto",
        )

        private val VOLUME_DOWN_PHRASES = setOf(
            "volume down",
            "turn down",
            "turn it down",
            "turn down volume",
            "turn down the volume",
            "turn the volume down",
            "quieter",
            "softer",
            "baja volumen",
            "baja el volumen",
            "bajar volumen",
            "bajar el volumen",
            "menos volumen",
            "mas bajo",
        )

        private val BRIGHTNESS_UP_PHRASES = setOf(
            "brightness up",
            "brighter",
            "increase brightness",
            "turn up brightness",
            "turn up the brightness",
            "sube brillo",
            "sube el brillo",
            "subir brillo",
            "subir el brillo",
            "mas brillo",
        )

        private val BRIGHTNESS_DOWN_PHRASES = setOf(
            "brightness down",
            "dimmer",
            "dim screen",
            "dim the screen",
            "decrease brightness",
            "turn down brightness",
            "turn down the brightness",
            "baja brillo",
            "baja el brillo",
            "bajar brillo",
            "bajar el brillo",
            "menos brillo",
        )

        private val MUSIC_PLAY_PHRASES = setOf(
            "play",
            "play music",
            "resume",
            "resume music",
            "pon musica",
            "pon la musica",
            "reproduce",
            "reproduce musica",
            "reanuda la musica",
        )

        private val MUSIC_PAUSE_EXPLICIT_PHRASES = setOf(
            "pause music",
            "pause the music",
            "stop music",
            "stop the music",
            "para la musica",
            "pausa la musica",
            "deten la musica",
        )

        private val MUSIC_PAUSE_ACTIVE_PHRASES = setOf(
            "pause",
            "pausa",
            "para",
            "stop",
        )

        private val MUSIC_NEXT_EXPLICIT_PHRASES = setOf(
            "next song",
            "next track",
            "skip song",
            "skip track",
            "siguiente cancion",
            "otra cancion",
            "pasa la cancion",
        )

        private val MUSIC_NEXT_ACTIVE_PHRASES = setOf(
            "next",
            "skip",
            "siguiente",
        )

        private val MUSIC_PREV_EXPLICIT_PHRASES = setOf(
            "previous song",
            "previous track",
            "cancion anterior",
            "la anterior",
        )

        private val MUSIC_PREV_ACTIVE_PHRASES = setOf(
            "previous",
            "anterior",
            "atras",
        )

        private val MUSIC_RESTART_EXPLICIT_PHRASES = setOf(
            "restart song",
            "restart track",
            "reinicia la cancion",
            "desde el principio",
        )

        private val MUSIC_RESTART_ACTIVE_PHRASES = setOf(
            "restart",
            "start over",
            "reinicia",
        )

        internal fun normalizePhrase(raw: String): String {
            if (raw.isBlank()) return ""
            val nfd = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            val sb = StringBuilder(nfd.length)
            var lastWasSpace = true
            for (ch in nfd) {
                if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
                when {
                    ch in 'a'..'z' || ch in '0'..'9' -> {
                        sb.append(ch)
                        lastWasSpace = false
                    }
                    ch == '\'' || ch == '\u2019' -> { /* drop apostrophe */ }
                    else -> {
                        if (!lastWasSpace) {
                            sb.append(' ')
                            lastWasSpace = true
                        }
                    }
                }
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }

        internal fun isQuestion(norm: String): Boolean {
            for (prefix in QUESTION_PREFIXES) {
                if (norm == prefix || norm.startsWith("$prefix ")) return true
            }
            return false
        }

        private fun hasSmallModifier(norm: String): Boolean {
            for (mod in SMALL_MODIFIERS) {
                if (containsPhrase(norm, mod)) return true
            }
            return false
        }

        private fun stripSmallModifiers(norm: String): String {
            var s = norm
            for (mod in SMALL_MODIFIERS) {
                if (containsPhrase(s, mod)) {
                    s = removePhrase(s, mod)
                }
            }
            return s
        }

        private fun containsPhrase(text: String, phrase: String): Boolean {
            val paddedText = " $text "
            val paddedPhrase = " $phrase "
            return paddedText.contains(paddedPhrase)
        }

        private fun removePhrase(text: String, phrase: String): String {
            val replaced = " $text ".replace(" $phrase ", " ")
            return normalizePhrase(replaced)
        }
    }
}
