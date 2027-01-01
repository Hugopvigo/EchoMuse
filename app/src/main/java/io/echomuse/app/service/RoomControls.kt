package io.echomuse.app.service

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import io.github.muserooms.muse.protocol.Command
import io.github.muserooms.muse.protocol.CommandFailure
import io.github.muserooms.muse.protocol.JsonType
import io.github.muserooms.muse.protocol.LinkSession
import io.github.muserooms.muse.protocol.NoiseHeader
import io.github.muserooms.muse.protocol.Parameter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.time.LocalTime

sealed class RoomCue {
    data class Act(val name: String, val file: File) : RoomCue()
}

enum class SceneKind { IMAGE, VIDEO }

data class RoomBackground(
    val file: File? = null,
    val kind: SceneKind = SceneKind.IMAGE,
    val stamp: Long = 0L,
) {
    val video: Boolean get() = kind == SceneKind.VIDEO
    val active: Boolean get() = file != null
}

/**
 * Manages Muse-generated animated room scenes (day/night looping videos or panoramas) and
 * one-shot / state-loop action clips (connect, listen, think, speak, sleep) stored locally
 * under `files/room/`.
 */
object RoomControls {
    private const val CHUNK = 64 * 1024
    private const val MAX_IMAGE = 8 * 1024 * 1024
    private const val MAX_VIDEO = 24 * 1024 * 1024
    private const val MAX_ACTIONS = 16
    private const val FREE_MARGIN = 32L * 1024 * 1024
    private const val STALE_INCOMING_MS = 60 * 60_000L
    private const val DAY = "background."
    private const val NIGHT = "background-night."

    private val VIDEO_EXT = setOf("mp4", "m4v", "webm", "3gp")
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp")
    private val ACTION_NAME = Regex("^[a-z0-9][a-z0-9_-]{0,31}$")
    private val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")

    internal val STATE_LOOPS = mapOf(
        "connect" to listOf("connecting", "waking"),
        "listen" to listOf("listening"),
        "think" to listOf("thinking", "working"),
        "speak" to listOf("speaking"),
        "sleep" to listOf("sleeping"),
    )

    private val _background = MutableStateFlow(RoomBackground())
    val background: StateFlow<RoomBackground> = _background

    private val _cues = MutableSharedFlow<RoomCue>(extraBufferCapacity = 16)
    val cues: SharedFlow<RoomCue> = _cues

    private val downloading = Mutex()
    @Volatile private var dir: File? = null
    @Volatile private var actionCache: Pair<Long, List<File>>? = null

    fun load(ctx: Context) {
        val d = File(ctx.filesDir, "room").also { it.mkdirs() }
        File(d, "actions").mkdirs()
        dir = d
        renameOldClips()
        _background.value = pick()
    }

    fun isNight(now: LocalTime = LocalTime.now()): Boolean = now.hour >= 18 || now.hour < 6

    fun refreshTime() {
        val next = pick()
        if (next.file != _background.value.file || next.stamp != _background.value.stamp) {
            _background.value = next
        }
    }

    fun actionFile(name: String): File? = actionFiles()?.let { pickAction(it, name, isNight()) }

    internal fun pickAction(files: List<File>, name: String, night: Boolean): File? {
        if (night) files.firstOrNull { it.nameWithoutExtension == "$name-night" }?.let { return it }
        return files.firstOrNull { it.nameWithoutExtension == name }
    }

    internal fun renames(names: List<String>): Map<String, String> {
        val old = STATE_LOOPS.flatMap { (now, before) -> before.map { it to now } }.toMap()
        return names.mapNotNull { n ->
            val night = n.endsWith("-night")
            val base = n.removeSuffix("-night")
            old[base]?.let { n to (if (night) "$it-night" else it) }
        }.filter { (_, to) -> to !in names }.distinctBy { it.second }.toMap()
    }

    internal fun checkPath(raw: String): String {
        val path = raw.trim().trimStart('/')
        if (path.isEmpty() || path.split('/').any { it == ".." }) {
            throw CommandFailure("bad_params", "Give a file path on this VM, e.g. workspace/room.mp4")
        }
        return path
    }

    internal fun checkActionName(raw: String): String {
        val name = raw.trim().lowercase()
        if (!ACTION_NAME.matches(name)) {
            throw CommandFailure("invalid_params", "Action name must be 1..32 lowercase letters, digits, - or _")
        }
        return name
    }

    fun commands(session: LinkSession, guard: () -> Unit): List<Command> = listOf(
        Command(
            name = "display.set_scene",
            description = "Show a looping room video or image you generated on this VM on the Echo Show 5 screen (960x480 panel; 1440x480 panoramas pan smoothly).",
            required = mapOf(
                "path" to Parameter(JsonType.STRING, "Path on this VM, e.g. workspace/room.mp4 (H.264 MP4 up to 24 MiB, or PNG/JPEG/WebP up to 8 MiB)."),
            ),
            optional = mapOf(
                "time" to Parameter(JsonType.STRING, "day (default) or night (shown 18:00-06:00)."),
            ),
            timeoutMs = 180_000L,
        ) { params ->
            guard()
            val time = params.optString("time", "day").trim().lowercase().ifEmpty { "day" }
            if (time != "day" && time != "night") throw CommandFailure("invalid_params", "time is day or night")
            setScene(session, params.optString("path", ""), time == "night", guard)
        },
        Command(
            name = "display.clear_scene",
            description = "Remove the Muse room scene from the Echo Show screen.",
            optional = mapOf("time" to Parameter(JsonType.STRING, "all (default), day or night.")),
        ) { params ->
            guard()
            val time = params.optString("time", "all").trim().lowercase().ifEmpty { "all" }
            if (time !in setOf("all", "day", "night")) throw CommandFailure("invalid_params", "time is all, day or night")
            dir?.listFiles()?.filter {
                (time != "night" && it.name.startsWith(DAY)) || (time != "day" && it.name.startsWith(NIGHT))
            }?.forEach { it.delete() }
            _background.value = pick()
            JSONObject().put("removed", time).put("scene", if (_background.value.file == null) "cleared" else "kept")
        },
        Command(
            name = "scene.add_action",
            description = "Save a short MP4 action or state-loop clip (connect, listen, think, speak, sleep, or custom one-shot) on the Echo Show.",
            required = mapOf(
                "name" to Parameter(JsonType.STRING, "Action name: lowercase letters, digits, - or _, up to 32 chars."),
                "path" to Parameter(JsonType.STRING, "H.264 MP4 on this VM, up to 24 MiB."),
            ),
            timeoutMs = 180_000L,
        ) { params ->
            guard()
            addAction(session, params.optString("name", ""), params.optString("path", ""), guard)
        },
        Command(
            name = "scene.action",
            description = "Play a saved one-shot action clip once, then return to the room loop.",
            required = mapOf("name" to Parameter(JsonType.STRING, "Action name.")),
        ) { params ->
            guard()
            val name = checkActionName(params.optString("name", ""))
            actionsDir()
            val file = actionFile(name)
                ?: throw CommandFailure("not_found", "No action named $name. Saved: ${actionNames().joinToString().ifEmpty { "none" }}")
            if (!_cues.tryEmit(RoomCue.Act(name, file))) {
                throw CommandFailure("busy", "room player busy")
            }
            JSONObject().put("playing", name).put("plays", "once")
        },
        Command(
            name = "scene.list",
            description = "Report current Echo Show room scene kind and saved action clip names.",
        ) {
            guard()
            val bg = _background.value
            JSONObject()
                .put("scene", if (bg.file == null) "none" else bg.kind.name.lowercase())
                .put("day", sceneFile(DAY) != null)
                .put("night", sceneFile(NIGHT) != null)
                .put("now", if (isNight()) "night" else "day")
                .put("actions", JSONArray(actionNames()))
        },
        Command(
            name = "scene.remove_action",
            description = "Delete a saved action clip from the Echo Show.",
            required = mapOf("name" to Parameter(JsonType.STRING, "Action name.")),
        ) { params ->
            guard()
            val name = checkActionName(params.optString("name", ""))
            val gone = actionsDir().listFiles()?.filter { it.nameWithoutExtension == name }?.map { it.delete() }?.any { it } == true
            JSONObject().put("removed", gone)
        },
        Command(
            name = "scene.brief",
            description = "Get size and format guidance for generating a Muse room scene for the Echo Show 5.",
        ) {
            JSONObject().put(
                "brief",
                "Echo Show 5 screen is 960x480. Generate seamless looping H.264 MP4 room videos (960x480 or 1440x480 panorama) " +
                    "with day and optional night versions, plus optional state loops named connect, listen, think, speak, sleep.",
            )
        },
    )

    private fun kindOf(ext: String): SceneKind? = when (ext.lowercase()) {
        in VIDEO_EXT -> SceneKind.VIDEO
        in IMAGE_EXT -> SceneKind.IMAGE
        else -> null
    }

    private fun sceneFile(prefix: String): File? =
        dir?.listFiles()?.filter { it.name.startsWith(prefix) }?.maxByOrNull { it.lastModified() }

    private fun pick(): RoomBackground {
        val day = sceneFile(DAY)
        val night = sceneFile(NIGHT)?.takeIf { day == null || it.lastModified() >= day.lastModified() }
        val file = (if (isNight()) night ?: day else day ?: night) ?: return RoomBackground()
        val kind = kindOf(file.extension) ?: return RoomBackground()
        return RoomBackground(file, kind, file.lastModified())
    }

    private fun renameOldClips() {
        val d = dir?.let { File(it, "actions") } ?: return
        val files = d.listFiles()?.filterNot { it.name.startsWith(".") } ?: return
        val byName = files.associateBy { it.nameWithoutExtension }
        renames(byName.keys.toList()).forEach { (from, to) ->
            val f = byName[from] ?: return@forEach
            f.renameTo(File(d, "$to.${f.extension}"))
        }
    }

    private fun actionFiles(): List<File>? {
        val d = dir?.let { File(it, "actions") } ?: return null
        val stamp = d.lastModified()
        actionCache?.let { (at, files) -> if (at == stamp && stamp != 0L) return files }
        val files = d.listFiles()?.filterNot { it.name.startsWith(".") } ?: return null
        actionCache = stamp to files
        return files
    }

    private fun actionsDir(): File =
        dir?.let { File(it, "actions") } ?: throw CommandFailure("unavailable", "Room storage not initialized")

    private fun actionNames(): List<String> =
        actionsDir().listFiles()?.filterNot { it.name.startsWith(".") }?.map { it.nameWithoutExtension }?.sorted() ?: emptyList()

    private suspend fun setScene(session: LinkSession, raw: String, night: Boolean, guard: () -> Unit): JSONObject {
        val prefix = if (night) NIGHT else DAY
        val path = checkPath(raw)
        val ext = path.substringAfterLast('.', "").lowercase()
        val kind = kindOf(ext) ?: throw CommandFailure("unsupported", "Use MP4 video or PNG/JPEG/WebP image")
        val d = dir ?: throw CommandFailure("unavailable", "Room storage not initialized")
        if (!downloading.tryLock()) throw CommandFailure("busy", "Another download is in progress")
        try {
            val max = if (kind == SceneKind.VIDEO) MAX_VIDEO else MAX_IMAGE
            val (tmp, bytes) = receive(session, path, max, d, ext)
            val info = withContext(Dispatchers.IO) {
                try { guard() } catch (e: Throwable) { tmp.delete(); throw e }
                val dims = when (kind) {
                    SceneKind.VIDEO -> checkVideo(tmp)
                    SceneKind.IMAGE -> checkImage(tmp)
                }
                d.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
                val dest = File(d, "$prefix$ext")
                if (!tmp.renameTo(dest)) {
                    tmp.delete()
                    throw CommandFailure("failed", "Could not save scene")
                }
                _background.value = pick()
                dims
            }
            return info
                .put("saved", if (night) "night" else "day")
                .put("kind", kind.name.lowercase())
                .put("bytes", bytes)
        } finally {
            downloading.unlock()
        }
    }

    private suspend fun addAction(session: LinkSession, rawName: String, rawPath: String, guard: () -> Unit): JSONObject {
        val name = checkActionName(rawName)
        val path = checkPath(rawPath)
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext !in VIDEO_EXT) throw CommandFailure("unsupported", "Actions must be H.264 MP4 video")
        val d = actionsDir()
        if (actionNames().size >= MAX_ACTIONS && name !in actionNames()) {
            throw CommandFailure("limit_reached", "At most $MAX_ACTIONS action clips can be saved")
        }
        if (!downloading.tryLock()) throw CommandFailure("busy", "Another download is in progress")
        try {
            val (tmp, bytes) = receive(session, path, MAX_VIDEO, d, ext)
            return withContext(Dispatchers.IO) {
                try { guard() } catch (e: Throwable) { tmp.delete(); throw e }
                val info = checkVideo(tmp)
                d.listFiles()?.filter { it.nameWithoutExtension == name }?.forEach { it.delete() }
                if (!tmp.renameTo(File(d, "$name.$ext"))) {
                    tmp.delete()
                    throw CommandFailure("failed", "Could not save action")
                }
                renameOldClips()
                info.put("saved", name).put("bytes", bytes)
            }
        } finally {
            downloading.unlock()
        }
    }

    private fun checkVideo(file: File): JSONObject {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            if (w == null || h == null) throw CommandFailure("not_video", "No playable video track")
            JSONObject().put("width", w).put("height", h)
        } catch (e: CommandFailure) {
            file.delete()
            throw e
        } catch (_: Exception) {
            file.delete()
            throw CommandFailure("not_video", "Could not read video")
        } finally {
            r.release()
        }
    }

    private fun checkImage(file: File): JSONObject {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            file.delete()
            throw CommandFailure("not_image", "Could not decode image")
        }
        return JSONObject().put("width", opts.outWidth).put("height", opts.outHeight)
    }

    private suspend fun receive(session: LinkSession, path: String, max: Int, d: File, ext: String): Pair<File, Long> =
        withContext(Dispatchers.IO) {
            val staleBefore = System.currentTimeMillis() - STALE_INCOMING_MS
            d.listFiles()?.filter { it.name.startsWith(".incoming") && it.lastModified() < staleBefore }
                ?.forEach { it.deleteRecursively() }
            val tmp = File(d, ".incoming-${System.nanoTime()}.$ext")
            try {
                val size = tmp.outputStream().buffered().use { out -> download(session, path, max, d, out) }
                tmp to size
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
        }

    private suspend fun download(session: LinkSession, path: String, max: Int, d: File, out: OutputStream): Long {
        var written = 0L
        var total = -1L
        val url = "/fs/raw/" + path.split('/').joinToString("/") { android.net.Uri.encode(it) }
        while (total < 0 || written < total) {
            val start = written
            val end = start + CHUNK - 1
            val more = session.streamHttp(
                method = "GET",
                path = url,
                headers = listOf(NoiseHeader("Range", "bytes=$start-$end")),
                maxBufferBytes = CHUNK * 2,
            ) { status, stream ->
                when {
                    status == 404 -> throw CommandFailure("not_found", "File not found on VM")
                    status == 416 && total == written -> return@streamHttp false
                    status != 200 && status != 206 -> throw CommandFailure("download_failed", "HTTP $status")
                }
                if (status == 206) {
                    val range = stream.responseHeaders.firstOrNull { it.key.equals("Content-Range", true) }?.value
                    val m = range?.let { CONTENT_RANGE.matchEntire(it.trim()) }
                        ?: throw CommandFailure("download_failed", "Unexpected Content-Range")
                    if (m.groupValues[1].toLong() != start) throw CommandFailure("changed", "File changed mid-download")
                    val size = m.groupValues[3].toLong()
                    if (total >= 0 && size != total) throw CommandFailure("changed", "File changed mid-download")
                    if (total < 0 && d.usableSpace < size + FREE_MARGIN) throw CommandFailure("no_space", "Low storage")
                    total = size
                } else if (start != 0L) {
                    throw CommandFailure("download_failed", "VM does not support partial downloads")
                }
                if (total > max) throw CommandFailure("too_large", "File exceeds ${max / (1024 * 1024)} MiB")
                var got = 0
                while (true) {
                    val chunk = stream.readChunk() ?: break
                    got += chunk.size
                    if (written + chunk.size > max) throw CommandFailure("too_large", "File too large")
                    if (status == 200 && d.usableSpace < chunk.size + FREE_MARGIN) throw CommandFailure("no_space", "Low storage")
                    out.write(chunk)
                    written += chunk.size
                }
                if (status == 200) total = written
                got > 0
            }
            if (!more) break
        }
        if (written == 0L) throw CommandFailure("empty", "File is empty")
        return written
    }
}
