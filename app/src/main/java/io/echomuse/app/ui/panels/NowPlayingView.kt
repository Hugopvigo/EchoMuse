package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette

data class NowPlayingUi(
    val active: Boolean = false,
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val source: String = "",
    val artwork: Bitmap? = null,
)

/**
 * Two-column landscape media panel optimized for Echo Show 5 (960x480).
 */
class NowPlayingView(context: Context) : LinearLayout(context) {
    var onAction: ((String) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val artworkView = ImageView(context)
    private val sourceBadge = TextView(context)
    private val titleView = TextView(context)
    private val artistView = TextView(context)
    private val prevButton = TextView(context)
    private val toggleButton = TextView(context)
    private val nextButton = TextView(context)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var lastRendered: NowPlayingUi? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(28), dp(20), dp(28), dp(20))

        // Left: rounded 220x220dp album art
        val artSize = dp(220)
        artworkView.scaleType = ImageView.ScaleType.CENTER_CROP
        artworkView.clipToOutline = true
        artworkView.outlineProvider = ViewOutlineProvider.BACKGROUND
        addView(artworkView, LayoutParams(artSize, artSize).apply {
            marginEnd = dp(28)
        })

        // Right: track metadata + big touch controls
        val infoColumn = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

        sourceBadge.apply {
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        infoColumn.addView(sourceBadge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        titleView.apply {
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        infoColumn.addView(titleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        artistView.apply {
            textSize = 18f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        infoColumn.addView(artistView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(20)
        })

        val controlsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        setupButton(prevButton, context.getString(R.string.media_prev)) { onAction?.invoke("previous") }
        setupButton(toggleButton, context.getString(R.string.media_play)) { onAction?.invoke("toggle") }
        setupButton(nextButton, context.getString(R.string.media_next)) { onAction?.invoke("next") }

        controlsRow.addView(prevButton, LayoutParams(dp(96), dp(56)).apply {
            marginEnd = dp(12)
        })
        controlsRow.addView(toggleButton, LayoutParams(dp(124), dp(56)).apply {
            marginEnd = dp(12)
        })
        controlsRow.addView(nextButton, LayoutParams(dp(96), dp(56)))

        infoColumn.addView(controlsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(infoColumn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        applyPalette(palette)
    }

    fun render(data: NowPlayingUi, palette: ThemePalette) {
        val paletteChanged = this.palette != palette
        if (!paletteChanged && lastRendered == data) return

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

        titleView.text = if (data.title.isNotEmpty()) data.title else context.getString(R.string.media_nothing_playing)
        val subtitle = buildString {
            if (data.artist.isNotEmpty()) append(data.artist)
            if (data.album.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(data.album)
            }
        }
        artistView.text = subtitle
        artistView.visibility = if (subtitle.isNotEmpty()) View.VISIBLE else View.GONE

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
    }

    private fun applyPalette(p: ThemePalette) {
        setBackgroundColor(p.bgTop)
        artworkView.background = rounded(p.cardBg, 18f, p.divider)
        sourceBadge.background = rounded(ClockThemeEngine.withAlpha(p.accent, 42), 14f, ClockThemeEngine.withAlpha(p.accent, 96))
        sourceBadge.setTextColor(p.accent)
        titleView.setTextColor(p.primaryText)
        artistView.setTextColor(p.secondaryText)

        prevButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        prevButton.setTextColor(p.primaryText)

        toggleButton.background = rippleRounded(p.accent, 16f, p.accent)
        toggleButton.setTextColor(contrastingText(p.accent))

        nextButton.background = rippleRounded(p.cardBg, 16f, p.divider)
        nextButton.setTextColor(p.primaryText)
    }

    private fun setupButton(view: TextView, label: String, onClick: () -> Unit) {
        view.text = label
        view.textSize = 16f
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        view.gravity = Gravity.CENTER
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener { onClick() }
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
}
