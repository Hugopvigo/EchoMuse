package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.ui.TextScroller
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette
import java.util.Locale

data class NowPlayingUi(
    val active: Boolean = false,
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val source: String = "",
    val artwork: Bitmap? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val positionUpdatedAtElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val volumePercent: Int? = null,
)

/**
 * Two-column landscape media panel optimized for Echo Show 5 (960x480).
 */
class NowPlayingView(context: Context) : LinearLayout(context) {
    var onAction: ((String) -> Unit)? = null
    var onVolumeStep: ((up: Boolean) -> Unit)? = null
    var onBackClick: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val artworkView = ImageView(context)
    private val backButton = TextView(context)
    private val sourceBadge = TextView(context)
    private val volumeBadge = TextView(context)
    private val titleView = TextView(context)
    private val artistView = TextView(context)
    private val titleScroller: TextScroller
    private val artistScroller: TextScroller
    private val progressContainer = LinearLayout(context)
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val elapsedText = TextView(context)
    private val durationText = TextView(context)
    private val prevButton = TextView(context)
    private val toggleButton = TextView(context)
    private val nextButton = TextView(context)
    private val volDownButton = TextView(context)
    private val volUpButton = TextView(context)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var lastRendered: NowPlayingUi? = null
    private var lastTitleText: String = ""
    private var lastArtistText: String = ""
    private var progressTickerRunning = false

    private val progressTicker = object : Runnable {
        override fun run() {
            val data = lastRendered
            if (data == null || !shouldRunProgressTicker(data)) {
                progressTickerRunning = false
                return
            }
            updateProgressViews(data)
            postDelayed(this, PROGRESS_TICK_MS)
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        setPadding(dp(28), dp(20), dp(28), dp(20))

        // Left: rounded 220x220dp album art
        val artSize = dp(220)
        artworkView.scaleType = ImageView.ScaleType.CENTER_CROP
        artworkView.clipToOutline = true
        artworkView.outlineProvider = ViewOutlineProvider.BACKGROUND
        addView(artworkView, LayoutParams(artSize, artSize).apply {
            marginEnd = dp(28)
        })

        // Right: track metadata + progress bar + big touch controls
        val infoColumn = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Top row: source badge + optional volume pill + right-aligned crisp X close button
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        sourceBadge.apply {
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topRow.addView(sourceBadge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(10)
        })

        volumeBadge.apply {
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxLines = 1
            visibility = View.GONE
        }
        topRow.addView(volumeBadge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        topRow.addView(View(context), LayoutParams(0, 1, 1f))

        backButton.apply {
            text = "✕"
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            includeFontPadding = false
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.cd_back_to_standby)
            isClickable = true
            isFocusable = true
            setOnClickListener { onBackClick?.invoke() }
        }
        topRow.addView(backButton, LayoutParams(dp(42), dp(42)))

        infoColumn.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        titleView.apply {
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        titleScroller = TextScroller.attach(titleView)
        infoColumn.addView(titleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        artistView.apply {
            textSize = 18f
        }
        artistScroller = TextScroller.attach(artistView)
        infoColumn.addView(artistView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Horizontal progress bar + elapsed / duration row
        progressContainer.apply {
            orientation = VERTICAL
            visibility = View.GONE
        }
        progressBar.apply {
            max = PROGRESS_MAX
            progress = 0
        }
        progressContainer.addView(progressBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(6)).apply {
            bottomMargin = dp(6)
        })

        val timeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        elapsedText.apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.START
        }
        durationText.apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
        }
        timeRow.addView(elapsedText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(durationText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        progressContainer.addView(timeRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        infoColumn.addView(progressContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        })

        val controlsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        setupButton(prevButton, context.getString(R.string.media_prev)) { onAction?.invoke("previous") }
        setupButton(toggleButton, context.getString(R.string.media_play)) { onAction?.invoke("toggle") }
        setupButton(nextButton, context.getString(R.string.media_next)) { onAction?.invoke("next") }
        setupButton(volDownButton, "Vol −") { onVolumeStep?.invoke(false) }
        setupButton(volUpButton, "Vol +") { onVolumeStep?.invoke(true) }

        controlsRow.addView(prevButton, LayoutParams(0, dp(52), 1f).apply {
            marginEnd = dp(8)
        })
        controlsRow.addView(toggleButton, LayoutParams(0, dp(52), 1.35f).apply {
            marginEnd = dp(8)
        })
        controlsRow.addView(nextButton, LayoutParams(0, dp(52), 1f).apply {
            marginEnd = dp(12)
        })
        controlsRow.addView(volDownButton, LayoutParams(0, dp(52), 1f).apply {
            marginEnd = dp(8)
        })
        controlsRow.addView(volUpButton, LayoutParams(0, dp(52), 1f))

        infoColumn.addView(controlsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(infoColumn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        applyPalette(palette)
    }

    fun render(data: NowPlayingUi, palette: ThemePalette) {
        val paletteChanged = this.palette != palette
        if (!paletteChanged && lastRendered == data) {
            syncProgressTicker()
            return
        }

        this.palette = palette
        this.lastRendered = data
        if (paletteChanged) {
            applyPalette(palette)
        }

        if (data.artwork != null && !data.artwork.isRecycled) {
            artworkView.setImageBitmap(data.artwork)
        } else {
            artworkView.setImageDrawable(null)
        }

        if (data.source.isNotEmpty()) {
            sourceBadge.text = data.source
            sourceBadge.visibility = View.VISIBLE
        } else {
            sourceBadge.visibility = View.GONE
        }

        val vol = data.volumePercent?.coerceIn(0, 100)
        if (vol != null) {
            volumeBadge.text = "🔊 $vol%"
            volumeBadge.visibility = View.VISIBLE
        } else {
            volumeBadge.visibility = View.GONE
        }

        val nextTitle = if (data.title.isNotEmpty()) data.title else context.getString(R.string.media_nothing_playing)
        if (nextTitle != lastTitleText || titleView.text?.toString() != nextTitle) {
            lastTitleText = nextTitle
            titleScroller.setText(nextTitle)
        }

        val subtitle = buildString {
            if (data.artist.isNotEmpty()) append(data.artist)
            if (data.album.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(data.album)
            }
        }
        if (subtitle.isNotEmpty()) {
            artistView.visibility = View.VISIBLE
            if (subtitle != lastArtistText || artistView.text?.toString() != subtitle) {
                lastArtistText = subtitle
                artistScroller.setText(subtitle)
            }
        } else {
            lastArtistText = ""
            artistScroller.stop()
            artistView.text = ""
            artistView.visibility = View.GONE
        }

        if (data.durationMs > 0L) {
            progressContainer.visibility = View.VISIBLE
            updateProgressViews(data)
        } else {
            progressContainer.visibility = View.GONE
            progressBar.progress = 0
        }

        toggleButton.text = if (data.playing) {
            context.getString(R.string.media_pause)
        } else {
            context.getString(R.string.media_play)
        }
        val enabled = data.active
        prevButton.isEnabled = enabled
        toggleButton.isEnabled = enabled
        nextButton.isEnabled = enabled
        val btnAlpha = if (enabled) 1f else 0.45f
        prevButton.alpha = btnAlpha
        toggleButton.alpha = btnAlpha
        nextButton.alpha = btnAlpha

        syncProgressTicker()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == View.VISIBLE && isShown) {
            titleScroller.restart()
            if (artistView.visibility == View.VISIBLE) artistScroller.restart()
        }
        syncProgressTicker()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE && isShown && isAttachedToWindow) {
            titleScroller.restart()
            if (artistView.visibility == View.VISIBLE) artistScroller.restart()
            lastRendered?.let { if (it.durationMs > 0L) updateProgressViews(it) }
            syncProgressTicker()
        } else {
            stopProgressTicker()
            titleScroller.stop()
            artistScroller.stop()
        }
    }

    override fun onDetachedFromWindow() {
        stopProgressTicker()
        titleScroller.stop()
        artistScroller.stop()
        super.onDetachedFromWindow()
    }

    private fun shouldRunProgressTicker(data: NowPlayingUi): Boolean =
        data.playing && data.durationMs > 0L && visibility == View.VISIBLE && isShown && isAttachedToWindow

    private fun syncProgressTicker() {
        val data = lastRendered
        if (data != null && shouldRunProgressTicker(data)) {
            if (!progressTickerRunning) {
                progressTickerRunning = true
                removeCallbacks(progressTicker)
                postDelayed(progressTicker, PROGRESS_TICK_MS)
            }
        } else {
            stopProgressTicker()
        }
    }

    private fun stopProgressTicker() {
        progressTickerRunning = false
        removeCallbacks(progressTicker)
    }

    private fun updateProgressViews(data: NowPlayingUi) {
        val duration = data.durationMs.coerceAtLeast(0L)
        if (duration <= 0L) return
        val pos = computePositionMs(data)
        val fraction = (pos.toDouble() / duration.toDouble()).coerceIn(0.0, 1.0)
        progressBar.progress = (fraction * PROGRESS_MAX + 0.5).toInt().coerceIn(0, PROGRESS_MAX)
        elapsedText.text = formatTimeMs(pos)
        durationText.text = formatTimeMs(duration)
    }

    private fun computePositionMs(data: NowPlayingUi): Long {
        val base = data.positionMs.coerceAtLeast(0L)
        val raw = if (data.playing && data.positionUpdatedAtElapsedMs > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - data.positionUpdatedAtElapsedMs).coerceAtLeast(0L)
            val speed = data.playbackSpeed.takeIf { it > 0f } ?: 1f
            base + (elapsed * speed).toLong()
        } else {
            base
        }
        return if (data.durationMs > 0L) raw.coerceIn(0L, data.durationMs) else raw
    }

    private fun applyPalette(p: ThemePalette) {
        setBackgroundColor(p.bgTop)
        artworkView.background = rounded(p.cardBg, 18f, p.divider)

        backButton.background = rippleRounded(p.cardBg, 12f, p.divider)
        backButton.setTextColor(p.primaryText)

        sourceBadge.background = rounded(ClockThemeEngine.withAlpha(p.accent, 42), 14f, ClockThemeEngine.withAlpha(p.accent, 96))
        sourceBadge.setTextColor(p.accent)

        volumeBadge.background = rounded(p.cardBg, 14f, p.divider)
        volumeBadge.setTextColor(p.secondaryText)

        titleView.setTextColor(p.primaryText)
        artistView.setTextColor(p.secondaryText)

        progressBar.progressDrawable = buildProgressDrawable(p)
        elapsedText.setTextColor(p.secondaryText)
        durationText.setTextColor(p.secondaryText)

        prevButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        prevButton.setTextColor(p.primaryText)

        toggleButton.background = rippleRounded(p.accent, 16f, p.accent)
        toggleButton.setTextColor(contrastingText(p.accent))

        nextButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        nextButton.setTextColor(p.primaryText)

        volDownButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        volDownButton.setTextColor(p.primaryText)

        volUpButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        volUpButton.setTextColor(p.primaryText)
    }

    private fun buildProgressDrawable(p: ThemePalette): Drawable {
        val radius = dp(3).toFloat()
        val track = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(ClockThemeEngine.withAlpha(p.divider, 210))
        }
        val fill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(p.accent)
        }
        val clip = ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(track, clip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun setupButton(view: TextView, label: String, onClick: () -> Unit) {
        view.text = label
        view.textSize = 15f
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        view.gravity = Gravity.CENTER
        view.maxLines = 1
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener { onClick() }
    }

    private fun formatTimeMs(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1_000L
        val hours = totalSec / 3_600L
        val minutes = (totalSec % 3_600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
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

    private fun contrastingText(bg: Int): Int {
        val r = (bg ushr 16) and 0xFF
        val g = (bg ushr 8) and 0xFF
        val b = bg and 0xFF
        val luminance = r * 0.299 + g * 0.587 + b * 0.114
        return if (luminance > 150) 0xFF101318.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private companion object {
        const val PROGRESS_MAX = 1000
        const val PROGRESS_TICK_MS = 1_000L
    }
}
