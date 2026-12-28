package io.echomuse.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import java.util.Locale

enum class AvatarEmotion {
    NEUTRAL,
    HAPPY,
    LAUGH,
    SHY,
    SURPRISED,
    SAD,
    ANGRY,
    THINKING,
    TROUBLED,
    SLEEPY,
    ;

    val assetBaseName: String
        get() = name.lowercase(Locale.ROOT)

    companion object {
        fun fromName(raw: String?): AvatarEmotion? {
            val key = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
            if (key.isEmpty()) return null
            return entries.firstOrNull { it.name == key }
        }
    }
}

/**
 * Tiny 2-entry (`current` + `previous`) RGB_565 expression bitmap cache (< 300 KB RAM)
 * supporting optional user-supplied `.webp` / `.png` files under `<filesDir>/expressions/`.
 */
class AvatarExpressionCache(
    private val expressionsDir: File,
) {
    constructor(context: Context) : this(File(context.filesDir, "expressions"))

    companion object {
        const val MAX_DIMENSION_PX = 256
    }

    private var currentEmotion: AvatarEmotion? = null
    private var currentBmp: Bitmap? = null
    private var previousEmotion: AvatarEmotion? = null
    private var previousBmp: Bitmap? = null

    fun currentEmotion(): AvatarEmotion? = currentEmotion

    fun currentBitmap(): Bitmap? = currentBmp?.takeIf { !it.isRecycled }

    fun previousBitmap(): Bitmap? = previousBmp?.takeIf { !it.isRecycled }

    fun resolveAssetFile(emotion: AvatarEmotion): File? {
        val base = emotion.assetBaseName
        val webp = File(expressionsDir, "$base.webp")
        if (webp.isFile) return webp
        val png = File(expressionsDir, "$base.png")
        if (png.isFile) return png
        return null
    }

    fun hasCustomAsset(emotion: AvatarEmotion): Boolean = resolveAssetFile(emotion) != null

    /**
     * Switches active expression, rotating `current` -> `previous` for crossfading and
     * deterministically recycling any evicted bitmap.
     */
    fun setEmotion(emotion: AvatarEmotion): Bitmap? {
        if (emotion == currentEmotion && currentBmp != null && !currentBmp!!.isRecycled) {
            return currentBmp
        }
        if (emotion == previousEmotion && previousBmp != null && !previousBmp!!.isRecycled) {
            val swapEmotion = currentEmotion
            val swapBmp = currentBmp
            currentEmotion = previousEmotion
            currentBmp = previousBmp
            previousEmotion = swapEmotion
            previousBmp = swapBmp
            return currentBmp
        }

        val loaded = decodeExpressionBitmap(emotion)
        val evicted = previousBmp
        previousEmotion = currentEmotion
        previousBmp = currentBmp
        currentEmotion = emotion
        currentBmp = loaded

        if (evicted != null && evicted !== currentBmp && evicted !== previousBmp && !evicted.isRecycled) {
            evicted.recycle()
        }
        return currentBmp
    }

    fun clear() {
        val cur = currentBmp
        val prev = previousBmp
        currentEmotion = null
        currentBmp = null
        previousEmotion = null
        previousBmp = null
        if (cur != null && !cur.isRecycled) cur.recycle()
        if (prev != null && prev !== cur && !prev.isRecycled) prev.recycle()
    }

    private fun decodeExpressionBitmap(emotion: AvatarEmotion): Bitmap? {
        val file = resolveAssetFile(emotion) ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sample = 1
            while ((srcW / sample) > MAX_DIMENSION_PX * 2 || (srcH / sample) > MAX_DIMENSION_PX * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            if (decoded.width <= MAX_DIMENSION_PX &&
                decoded.height <= MAX_DIMENSION_PX &&
                decoded.config == Bitmap.Config.RGB_565
            ) {
                return decoded
            }

            val scale = minOf(
                MAX_DIMENSION_PX.toFloat() / decoded.width.toFloat(),
                MAX_DIMENSION_PX.toFloat() / decoded.height.toFloat(),
                1f,
            )
            val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.RGB_565)
            Canvas(scaled).drawBitmap(decoded, null, Rect(0, 0, dstW, dstH), null)
            if (!decoded.isRecycled) decoded.recycle()
            scaled
        }.getOrNull()
    }
}

/**
 * Lightweight ES + EN keyword/punctuation emotion inference used when Muse has not sent
 * an explicit `avatar.emotion` command.
 */
fun inferEmotionFromContext(
    isNightOrAsleep: Boolean,
    callPhaseName: String,
    transcriptSnippet: String,
): AvatarEmotion {
    if (isNightOrAsleep) return AvatarEmotion.SLEEPY

    val text = transcriptSnippet.trim().lowercase(Locale.ROOT)
    val phase = callPhaseName.trim().lowercase(Locale.ROOT)

    if (text.isNotEmpty()) {
        if (containsAny(text, LAUGH_MARKERS)) return AvatarEmotion.LAUGH
        if (containsAny(text, SURPRISED_MARKERS)) return AvatarEmotion.SURPRISED
        if (containsAny(text, ANGRY_MARKERS)) return AvatarEmotion.ANGRY
        if (containsAny(text, SAD_MARKERS)) return AvatarEmotion.SAD
        if (containsAny(text, TROUBLED_MARKERS)) return AvatarEmotion.TROUBLED
        if (containsAny(text, SLEEPY_MARKERS)) return AvatarEmotion.SLEEPY
        if (containsAny(text, SHY_MARKERS)) return AvatarEmotion.SHY
        if (containsAny(text, HAPPY_MARKERS)) return AvatarEmotion.HAPPY
        if (containsAny(text, THINKING_MARKERS) || text.endsWith("?")) return AvatarEmotion.THINKING
        if (text.contains("!")) return AvatarEmotion.HAPPY
    }

    if (phase.isNotEmpty()) {
        if (containsAny(phase, PHASE_SLEEP_MARKERS)) return AvatarEmotion.SLEEPY
        if (containsAny(phase, PHASE_ERROR_MARKERS)) return AvatarEmotion.TROUBLED
        if (containsAny(phase, PHASE_THINKING_MARKERS)) return AvatarEmotion.THINKING
    }

    return AvatarEmotion.NEUTRAL
}

private val LAUGH_MARKERS = arrayOf(
    "haha", "jaja", "jeje", "jiji", "lol", "lmao", "rofl",
    "qué risa", "que risa", "me parto", "hilarious", "😂", "🤣",
)

private val SURPRISED_MARKERS = arrayOf(
    "?!", "!?", "wow", "whoa", "guau", "vaya", "increíble", "increible",
    "en serio", "no way", "unbelievable", "omg", "qué fuerte", "que fuerte",
    "sorpresa", "surprising", "😮", "😲",
)

private val ANGRY_MARKERS = arrayOf(
    "enfadad", "furios", "rabia", "odio", "maldit", "horrible",
    "angry", "furious", "annoyed", "hate", "terrible", "😠", "😡",
)

private val SAD_MARKERS = arrayOf(
    "triste", "lo siento", "qué pena", "que pena", "llorar", "extraño",
    "sorry", "sad", "unfortunately", "miss you", "heartbreak", "😢", "😭", "😔",
)

private val TROUBLED_MARKERS = arrayOf(
    "error", "fallo", "problema", "preocup", "complicado", "no puedo",
    "difícil", "dificil", "worried", "trouble", "failed", "cannot", "can't", "😟", "😰",
)

private val SLEEPY_MARKERS = arrayOf(
    "buenas noches", "descansa", "sueño", "dormir", "bostezo",
    "good night", "goodnight", "sleepy", "tired", "bedtime", "😴",
)

private val SHY_MARKERS = arrayOf(
    "gracias", "halag", "sonroj", "qué amable", "que amable",
    "thank you", "thanks", "blush", "flatter", "so sweet", "😊", "☺️",
)

private val HAPPY_MARKERS = arrayOf(
    "genial", "perfecto", "estupendo", "fantástico", "fantastico", "feliz",
    "encanta", "buenos días", "buenos dias", "alegra",
    "great", "awesome", "wonderful", "happy", "glad", "love", "fantastic", "yay", "😄", "😁",
)

private val THINKING_MARKERS = arrayOf(
    "hmm", "mmm", "veamos", "déjame", "dejame", "pensando", "buscando",
    "let me", "thinking", "checking", "wondering", "🤔",
)

private val PHASE_SLEEP_MARKERS = arrayOf("sleep", "night", "dim", "asleep")
private val PHASE_ERROR_MARKERS = arrayOf("error", "fail", "trouble")
private val PHASE_THINKING_MARKERS = arrayOf("think", "process", "connect", "dial", "ring", "search")

private fun containsAny(text: String, markers: Array<String>): Boolean {
    for (m in markers) {
        if (text.contains(m)) return true
    }
    return false
}

private class FaceScratch {
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val rect = RectF()
    val path = Path()
}

private val faceScratch = ThreadLocal.withInitial { FaceScratch() }

/**
 * Pure Canvas procedural fallback renderer for Muse's expressive character face.
 * Allocates nothing per frame and stays well under the 400 KB memory budget.
 */
fun drawExpressiveFace(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    radius: Float,
    emotion: AvatarEmotion,
    voiceLevel: Float,
    accentColor: Int,
    fgColor: Int,
    bgColor: Int,
) {
    if (radius <= 0f) return
    val scratch = faceScratch.get() ?: FaceScratch()
    val fill = scratch.fillPaint
    val stroke = scratch.strokePaint
    val rect = scratch.rect
    val path = scratch.path

    val voice = voiceLevel.coerceIn(0f, 1f)
    val strokeWidth = (radius * 0.065f).coerceAtLeast(2f)

    // Base face disc
    fill.color = bgColor
    canvas.drawCircle(cx, cy, radius, fill)

    // Voice-reactive accent rim
    stroke.color = withAlpha(accentColor, (140 + (voice * 115f).toInt()).coerceIn(0, 255))
    stroke.strokeWidth = strokeWidth * (0.9f + voice * 0.6f)
    canvas.drawCircle(cx, cy, radius - stroke.strokeWidth * 0.5f, stroke)

    val eyeOffsetX = radius * 0.34f
    val eyeY = cy - radius * 0.12f
    val eyeR = radius * 0.12f
    val leftEyeX = cx - eyeOffsetX
    val rightEyeX = cx + eyeOffsetX

    // Cheeks (blush for warm/expressive emotions)
    if (emotion == AvatarEmotion.SHY || emotion == AvatarEmotion.HAPPY || emotion == AvatarEmotion.LAUGH) {
        val blushAlpha = if (emotion == AvatarEmotion.SHY) 110 else 65
        fill.color = withAlpha(accentColor, blushAlpha)
        val cheekY = cy + radius * 0.10f
        val cheekRx = radius * 0.16f
        val cheekRy = radius * 0.085f
        rect.set(leftEyeX - cheekRx, cheekY - cheekRy, leftEyeX + cheekRx, cheekY + cheekRy)
        canvas.drawOval(rect, fill)
        rect.set(rightEyeX - cheekRx, cheekY - cheekRy, rightEyeX + cheekRx, cheekY + cheekRy)
        canvas.drawOval(rect, fill)
    }

    // Eyes
    fill.color = fgColor
    stroke.color = fgColor
    stroke.strokeWidth = strokeWidth
    when (emotion) {
        AvatarEmotion.HAPPY, AvatarEmotion.LAUGH -> {
            drawEyeArc(canvas, leftEyeX, eyeY, eyeR * 1.15f, upward = true, stroke = stroke, rect = rect)
            drawEyeArc(canvas, rightEyeX, eyeY, eyeR * 1.15f, upward = true, stroke = stroke, rect = rect)
        }
        AvatarEmotion.SLEEPY -> {
            drawEyeArc(canvas, leftEyeX, eyeY + eyeR * 0.15f, eyeR * 1.1f, upward = false, stroke = stroke, rect = rect)
            drawEyeArc(canvas, rightEyeX, eyeY + eyeR * 0.15f, eyeR * 1.1f, upward = false, stroke = stroke, rect = rect)
        }
        AvatarEmotion.SHY -> {
            drawEyeArc(canvas, leftEyeX, eyeY, eyeR * 0.95f, upward = true, stroke = stroke, rect = rect)
            drawEyeArc(canvas, rightEyeX, eyeY, eyeR * 0.95f, upward = true, stroke = stroke, rect = rect)
        }
        AvatarEmotion.SURPRISED -> {
            val bigR = eyeR * 1.28f
            canvas.drawCircle(leftEyeX, eyeY, bigR, fill)
            canvas.drawCircle(rightEyeX, eyeY, bigR, fill)
            fill.color = bgColor
            canvas.drawCircle(leftEyeX - bigR * 0.3f, eyeY - bigR * 0.3f, bigR * 0.28f, fill)
            canvas.drawCircle(rightEyeX - bigR * 0.3f, eyeY - bigR * 0.3f, bigR * 0.28f, fill)
        }
        AvatarEmotion.THINKING -> {
            // Left eye slightly narrowed, right eye open with pupil glance up-right
            rect.set(leftEyeX - eyeR, eyeY - eyeR * 0.65f, leftEyeX + eyeR, eyeY + eyeR * 0.65f)
            canvas.drawOval(rect, fill)
            canvas.drawCircle(rightEyeX, eyeY, eyeR * 1.05f, fill)
            fill.color = bgColor
            canvas.drawCircle(leftEyeX + eyeR * 0.25f, eyeY - eyeR * 0.2f, eyeR * 0.24f, fill)
            canvas.drawCircle(rightEyeX + eyeR * 0.28f, eyeY - eyeR * 0.28f, eyeR * 0.28f, fill)
        }
        AvatarEmotion.ANGRY -> {
            canvas.drawCircle(leftEyeX, eyeY + eyeR * 0.1f, eyeR * 0.9f, fill)
            canvas.drawCircle(rightEyeX, eyeY + eyeR * 0.1f, eyeR * 0.9f, fill)
        }
        AvatarEmotion.SAD, AvatarEmotion.TROUBLED -> {
            rect.set(leftEyeX - eyeR * 0.95f, eyeY - eyeR * 0.85f, leftEyeX + eyeR * 0.95f, eyeY + eyeR * 0.95f)
            canvas.drawOval(rect, fill)
            rect.set(rightEyeX - eyeR * 0.95f, eyeY - eyeR * 0.85f, rightEyeX + eyeR * 0.95f, eyeY + eyeR * 0.95f)
            canvas.drawOval(rect, fill)
            fill.color = bgColor
            canvas.drawCircle(leftEyeX - eyeR * 0.25f, eyeY - eyeR * 0.25f, eyeR * 0.24f, fill)
            canvas.drawCircle(rightEyeX - eyeR * 0.25f, eyeY - eyeR * 0.25f, eyeR * 0.24f, fill)
        }
        AvatarEmotion.NEUTRAL -> {
            rect.set(leftEyeX - eyeR * 0.9f, eyeY - eyeR * 1.08f, leftEyeX + eyeR * 0.9f, eyeY + eyeR * 1.08f)
            canvas.drawOval(rect, fill)
            rect.set(rightEyeX - eyeR * 0.9f, eyeY - eyeR * 1.08f, rightEyeX + eyeR * 0.9f, eyeY + eyeR * 1.08f)
            canvas.drawOval(rect, fill)
            fill.color = bgColor
            canvas.drawCircle(leftEyeX - eyeR * 0.26f, eyeY - eyeR * 0.34f, eyeR * 0.26f, fill)
            canvas.drawCircle(rightEyeX - eyeR * 0.26f, eyeY - eyeR * 0.34f, eyeR * 0.26f, fill)
        }
    }

    // Eyebrows
    stroke.color = fgColor
    stroke.strokeWidth = strokeWidth * 0.82f
    val browY = eyeY - eyeR * 1.75f
    val browHalf = eyeR * 1.15f
    when (emotion) {
        AvatarEmotion.ANGRY -> {
            canvas.drawLine(leftEyeX - browHalf, browY - eyeR * 0.25f, leftEyeX + browHalf, browY + eyeR * 0.55f, stroke)
            canvas.drawLine(rightEyeX - browHalf, browY + eyeR * 0.55f, rightEyeX + browHalf, browY - eyeR * 0.25f, stroke)
        }
        AvatarEmotion.SAD, AvatarEmotion.TROUBLED -> {
            canvas.drawLine(leftEyeX - browHalf, browY + eyeR * 0.45f, leftEyeX + browHalf, browY - eyeR * 0.25f, stroke)
            canvas.drawLine(rightEyeX - browHalf, browY - eyeR * 0.25f, rightEyeX + browHalf, browY + eyeR * 0.45f, stroke)
        }
        AvatarEmotion.SURPRISED -> {
            drawEyeArc(canvas, leftEyeX, browY - eyeR * 0.2f, browHalf, upward = true, stroke = stroke, rect = rect)
            drawEyeArc(canvas, rightEyeX, browY - eyeR * 0.2f, browHalf, upward = true, stroke = stroke, rect = rect)
        }
        AvatarEmotion.THINKING -> {
            canvas.drawLine(leftEyeX - browHalf, browY + eyeR * 0.2f, leftEyeX + browHalf, browY + eyeR * 0.2f, stroke)
            drawEyeArc(canvas, rightEyeX, browY - eyeR * 0.25f, browHalf, upward = true, stroke = stroke, rect = rect)
        }
        else -> Unit
    }

    // Voice-reactive mouth
    val mouthY = cy + radius * 0.32f
    val mouthW = radius * 0.30f
    stroke.color = fgColor
    stroke.strokeWidth = strokeWidth * 0.9f
    fill.color = accentColor

    if (voice > 0.08f) {
        val openH = radius * (0.08f + voice * 0.22f)
        val openW = when (emotion) {
            AvatarEmotion.SURPRISED -> mouthW * 0.65f
            AvatarEmotion.LAUGH, AvatarEmotion.HAPPY -> mouthW * 1.15f
            else -> mouthW * (0.85f + voice * 0.2f)
        }
        rect.set(cx - openW, mouthY - openH * 0.7f, cx + openW, mouthY + openH)
        canvas.drawOval(rect, fill)
        canvas.drawOval(rect, stroke)
    } else {
        when (emotion) {
            AvatarEmotion.HAPPY -> {
                rect.set(cx - mouthW, mouthY - mouthW * 0.55f, cx + mouthW, mouthY + mouthW * 0.55f)
                canvas.drawArc(rect, 15f, 150f, false, stroke)
            }
            AvatarEmotion.LAUGH -> {
                rect.set(cx - mouthW * 1.1f, mouthY - mouthW * 0.45f, cx + mouthW * 1.1f, mouthY + mouthW * 0.85f)
                canvas.drawArc(rect, 0f, 180f, true, fill)
                canvas.drawArc(rect, 0f, 180f, true, stroke)
            }
            AvatarEmotion.SHY -> {
                rect.set(cx - mouthW * 0.55f, mouthY - mouthW * 0.3f, cx + mouthW * 0.55f, mouthY + mouthW * 0.35f)
                canvas.drawArc(rect, 20f, 140f, false, stroke)
            }
            AvatarEmotion.SURPRISED -> {
                val oRadius = radius * 0.10f
                canvas.drawCircle(cx, mouthY + oRadius * 0.2f, oRadius, stroke)
            }
            AvatarEmotion.SAD, AvatarEmotion.ANGRY -> {
                rect.set(cx - mouthW * 0.85f, mouthY, cx + mouthW * 0.85f, mouthY + mouthW * 0.8f)
                canvas.drawArc(rect, 200f, 140f, false, stroke)
            }
            AvatarEmotion.TROUBLED -> {
                path.reset()
                path.moveTo(cx - mouthW * 0.85f, mouthY + radius * 0.04f)
                path.quadTo(cx - mouthW * 0.4f, mouthY - radius * 0.06f, cx, mouthY + radius * 0.04f)
                path.quadTo(cx + mouthW * 0.4f, mouthY + radius * 0.14f, cx + mouthW * 0.85f, mouthY + radius * 0.04f)
                canvas.drawPath(path, stroke)
            }
            AvatarEmotion.THINKING -> {
                canvas.drawLine(cx - mouthW * 0.55f, mouthY + radius * 0.04f, cx + mouthW * 0.65f, mouthY - radius * 0.03f, stroke)
            }
            AvatarEmotion.SLEEPY -> {
                canvas.drawLine(cx - mouthW * 0.4f, mouthY + radius * 0.03f, cx + mouthW * 0.4f, mouthY + radius * 0.03f, stroke)
            }
            AvatarEmotion.NEUTRAL -> {
                rect.set(cx - mouthW * 0.75f, mouthY - mouthW * 0.4f, cx + mouthW * 0.75f, mouthY + mouthW * 0.35f)
                canvas.drawArc(rect, 20f, 140f, false, stroke)
            }
        }
    }
}

private fun drawEyeArc(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    radius: Float,
    upward: Boolean,
    stroke: Paint,
    rect: RectF,
) {
    rect.set(cx - radius, cy - radius * 0.75f, cx + radius, cy + radius * 0.75f)
    if (upward) {
        canvas.drawArc(rect, 200f, 140f, false, stroke)
    } else {
        canvas.drawArc(rect, 20f, 140f, false, stroke)
    }
}

private fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
