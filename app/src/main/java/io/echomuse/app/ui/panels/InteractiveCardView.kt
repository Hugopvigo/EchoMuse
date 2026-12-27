package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.echomuse.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class CardButton(
    val id: String,
    val label: String,
)

data class DisplayCard(
    val id: String,
    val title: String,
    val text: String,
    val imageUrl: String? = null,
    val buttons: List<CardButton> = emptyList(),
    val expiresAtElapsedMs: Long,
)

/**
 * In-memory last-card store with max 12-hour TTL.
 */
object LastCardStore {
    const val MAX_TTL_MS: Long = 12L * 60L * 60L * 1000L

    @Volatile
    private var storedCard: DisplayCard? = null

    fun keep(card: DisplayCard) {
        val now = SystemClock.elapsedRealtime()
        val cappedExpiry = if (now > 0L) {
            minOf(card.expiresAtElapsedMs, now + MAX_TTL_MS)
        } else {
            card.expiresAtElapsedMs
        }
        storedCard = if (cappedExpiry == card.expiresAtElapsedMs) {
            card
        } else {
            card.copy(expiresAtElapsedMs = cappedExpiry)
        }
    }

    fun clear() {
        storedCard = null
    }

    fun current(nowElapsedMs: Long = SystemClock.elapsedRealtime()): DisplayCard? {
        val card = storedCard ?: return null
        if (nowElapsedMs >= card.expiresAtElapsedMs) {
            storedCard = null
            return null
        }
        return card
    }
}

/**
 * Full-width interactive card overlay for Muse responses with optional downsampled image
 * (max 480x320 RGB_565) and row of big touch buttons.
 */
class InteractiveCardView(context: Context) : FrameLayout(context) {
    var onButtonClick: ((cardId: String, buttonId: String) -> Unit)? = null
    var onDismiss: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val titleView = TextView(context)
    private val bodyView = TextView(context)
    private val imageView = ImageView(context)
    private val buttonsRow = LinearLayout(context)
    private val closeButton = TextView(context)

    private var scope: CoroutineScope? = null
    private var imageJob: Job? = null
    private var currentBitmap: Bitmap? = null
    private var currentImageUrl: String? = null

    init {
        setBackgroundColor(0xE60B0F16.toInt())
        setPadding(dp(20), dp(16), dp(20), dp(16))
        isClickable = true
        isFocusable = true

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFF171E2A.toInt(), 20f, 0xFF2D394D.toInt())
            setPadding(dp(22), dp(18), dp(22), dp(18))
            isClickable = true
            isFocusable = true
        }

        // Top header row: title + close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleView.apply {
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF4F7FC.toInt())
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(12)
        })

        closeButton.apply {
            text = context.getString(R.string.card_close)
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFF4F7FC.toInt())
            gravity = Gravity.CENTER
            background = rippleRounded(0xFF263143.toInt(), 14f, 0xFF3E4E68.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onDismiss?.invoke() }
        }
        header.addView(closeButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))
        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })

        // Middle content row: scrollable text + optional downsampled image
        val contentRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        bodyView.apply {
            textSize = 18f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(0xFFCFD8E6.toInt())
        }
        scrollView.addView(bodyView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        contentRow.addView(scrollView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            marginEnd = dp(16)
        })

        imageView.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            background = rounded(0xFF0E131B.toInt(), 14f, 0xFF2B3648.toInt())
            visibility = View.GONE
        }
        contentRow.addView(imageView, LinearLayout.LayoutParams(dp(260), dp(180)))

        card.addView(contentRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            bottomMargin = dp(14)
        })

        // Bottom horizontal row of action buttons
        buttonsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        card.addView(buttonsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun show(card: DisplayCard) {
        titleView.text = card.title
        bodyView.text = card.text

        buttonsRow.removeAllViews()
        if (card.buttons.isEmpty()) {
            buttonsRow.visibility = View.GONE
        } else {
            buttonsRow.visibility = View.VISIBLE
            card.buttons.forEachIndexed { index, button ->
                val btn = TextView(context).apply {
                    text = button.label
                    textSize = 16f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (index == 0) 0xFF0D1419.toInt() else 0xFFF2F5FA.toInt())
                    background = if (index == 0) {
                        rippleRounded(0xFF58E4D3.toInt(), 14f, 0xFF58E4D3.toInt())
                    } else {
                        rippleRounded(0xFF273245.toInt(), 14f, 0xFF3E4E68.toInt())
                    }
                    setPadding(dp(22), dp(12), dp(22), dp(12))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onButtonClick?.invoke(card.id, button.id) }
                }
                buttonsRow.addView(btn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(52),
                ).apply {
                    if (index > 0) marginStart = dp(12)
                })
            }
        }

        val url = card.imageUrl?.takeIf { it.isNotBlank() }
        if (url != currentImageUrl) {
            cancelImageLoad()
            releaseBitmap()
            currentImageUrl = url
            if (url != null) {
                imageView.visibility = View.INVISIBLE
                startImageLoad(url)
            } else {
                imageView.visibility = View.GONE
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureScope()
        val pendingUrl = currentImageUrl
        if (pendingUrl != null && currentBitmap == null && imageJob == null) {
            startImageLoad(pendingUrl)
        }
    }

    override fun onDetachedFromWindow() {
        cancelImageLoad()
        scope?.cancel()
        scope = null
        releaseBitmap()
        super.onDetachedFromWindow()
    }

    private fun ensureScope(): CoroutineScope {
        return scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
    }

    private fun startImageLoad(url: String) {
        val activeScope = ensureScope()
        imageJob = activeScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                fetchDownsampledBitmap(url, MAX_IMAGE_WIDTH, MAX_IMAGE_HEIGHT)
            }
            if (!isActive || currentImageUrl != url) {
                bitmap?.recycle()
                return@launch
            }
            if (bitmap != null) {
                releaseBitmap()
                currentBitmap = bitmap
                imageView.setImageBitmap(bitmap)
                imageView.visibility = View.VISIBLE
            } else {
                imageView.visibility = View.GONE
            }
            imageJob = null
        }
    }

    private fun cancelImageLoad() {
        imageJob?.cancel()
        imageJob = null
    }

    private fun releaseBitmap() {
        imageView.setImageDrawable(null)
        val old = currentBitmap
        currentBitmap = null
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
    }

    private fun fetchDownsampledBitmap(urlString: String, maxW: Int, maxH: Int): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
                instanceFollowRedirects = false
            }
            connection = conn
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxW * 2 || bounds.outHeight / sample > maxH * 2) {
                sample *= 2
            }
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) ?: return null
            if (decoded.width <= maxW && decoded.height <= maxH) {
                decoded
            } else {
                val scale = minOf(maxW.toFloat() / decoded.width, maxH.toFloat() / decoded.height)
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            }
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun rippleRounded(fill: Int, radiusDp: Float, stroke: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), rounded(fill, radiusDp, stroke), null)

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    companion object {
        private const val MAX_IMAGE_WIDTH = 480
        private const val MAX_IMAGE_HEIGHT = 320
        private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    }
}
