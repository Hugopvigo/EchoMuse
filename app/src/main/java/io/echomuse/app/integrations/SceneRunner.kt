package io.echomuse.app.integrations

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

data class LocalScene(
    val id: String,
    val actions: List<Pair<String, JSONObject>>,
    val triggerEvent: String? = null,
    val triggerTime: String? = null,
    val days: Set<String> = emptySet(),
    val cooldownSec: Int = 0,
)

class SceneRunner(
    private val executor: suspend (command: String, params: JSONObject) -> JSONObject,
) {
    companion object {
        const val MAX_SCENES = 100
        const val MAX_ACTIONS_PER_SCENE = 10
        private val SCENE_ID_REGEX = Regex("^[a-zA-Z0-9._:-]{1,80}$")
    }

    private val lock = Any()
    private val scenes = LinkedHashMap<String, LocalScene>()
    private val lastRunMs = HashMap<String, Long>()
    @Volatile internal var clockMs: () -> Long = { System.currentTimeMillis() }

    fun put(scene: LocalScene) = synchronized(lock) {
        val cleanId = scene.id.trim()
        if (!SCENE_ID_REGEX.matches(cleanId)) {
            throw IllegalArgumentException("Invalid scene id")
        }
        if (scene.actions.isEmpty() || scene.actions.size > MAX_ACTIONS_PER_SCENE) {
            throw IllegalArgumentException("Scene must have between 1 and $MAX_ACTIONS_PER_SCENE actions")
        }
        if (scene.cooldownSec < 0) {
            throw IllegalArgumentException("Scene cooldownSec must be >= 0")
        }
        if (cleanId !in scenes && scenes.size >= MAX_SCENES) {
            throw IllegalStateException("Maximum of $MAX_SCENES scenes reached")
        }
        val cleanActions = scene.actions.map { (command, params) ->
            val cleanCommand = command.trim()
            if (cleanCommand.isEmpty()) throw IllegalArgumentException("Scene action command cannot be empty")
            cleanCommand to JSONObject(params.toString())
        }
        scenes[cleanId] = scene.copy(
            id = cleanId,
            actions = cleanActions,
            triggerEvent = scene.triggerEvent?.trim()?.ifEmpty { null },
            triggerTime = scene.triggerTime?.trim()?.ifEmpty { null },
            days = scene.days.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
        )
    }

    fun list(): List<LocalScene> = synchronized(lock) {
        scenes.values.map { scene ->
            scene.copy(actions = scene.actions.map { (cmd, params) -> cmd to JSONObject(params.toString()) })
        }
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val cleanId = id.trim()
        lastRunMs.remove(cleanId)
        scenes.remove(cleanId) != null
    }

    fun clear() = synchronized(lock) {
        scenes.clear()
        lastRunMs.clear()
    }

    suspend fun run(id: String): JSONObject {
        val scene = synchronized(lock) {
            val found = scenes[id.trim()] ?: throw NoSuchElementException("Scene not found: $id")
            lastRunMs[found.id] = clockMs()
            found.copy(actions = found.actions.map { (cmd, params) -> cmd to JSONObject(params.toString()) })
        }
        val results = JSONArray()
        var allOk = true
        for ((command, params) in scene.actions) {
            val entry = JSONObject().put("command", command)
            try {
                val res = executor(command, params)
                entry.put("ok", true).put("result", res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                allOk = false
                entry.put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
            }
            results.put(entry)
        }
        return JSONObject()
            .put("id", scene.id)
            .put("ok", allOk)
            .put("results", results)
    }

    suspend fun onEvent(type: String, payload: JSONObject): List<JSONObject> {
        val cleanType = type.trim()
        if (cleanType.isEmpty()) return emptyList()
        val now = clockMs()
        val matchedIds = synchronized(lock) {
            scenes.values.filter { scene ->
                if (scene.triggerEvent != cleanType) return@filter false
                val last = lastRunMs[scene.id]
                scene.cooldownSec <= 0 || last == null || (now - last) >= scene.cooldownSec * 1000L
            }.map { it.id }
        }
        val outputs = ArrayList<JSONObject>(matchedIds.size)
        for (sceneId in matchedIds) {
            outputs.add(run(sceneId))
        }
        return outputs
    }
}
