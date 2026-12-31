package io.echomuse.app.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.echomuse.app.R
import io.echomuse.app.ui.clocks.ClockSkin
import io.echomuse.app.ui.clocks.ClockThemeEngine
import io.echomuse.app.ui.clocks.ThemePalette

/**
 * Lightweight glassmorphic overlay for Standby mode:
 * - Top bar (right of left column): 3x-wide translucent red glass MUTE pill + Night + Settings
 * - Mid-bottom left: 5 circular quick-access dock buttons (Weather, HA, Spotify, Radio, Skins)
 *   spaced cleanly above the inline mini-player
 * - Bottom left: compact inline Now Playing mini-player (artwork + title/artist + prev/play/next)
 *
 * Root container does NOT consume touch events so clock swipes and avatar taps pass straight through.
 */
class StandbyQuickDockOverlay(context: Context) : FrameLayout(context) {
    var onMuteToggle: (() -> Unit)? = null
    var onNightToggle: (() -> Unit)? = null
    var onSettingsClick: (() -> Unit)? = null
    var onWeatherClick: (() -> Unit)? = null
    var onHomeClick: (() -> Unit)? = null
    var onSpotifyClick: (() -> Unit)? = null
    var onSpotifyLongClick: (() -> Unit)? = null
    var onRadioClick: (() -> Unit)? = null
    var onStudioClick: (() -> Unit)? = null
    var onOpenNowPlaying: (() -> Unit)? = null
    var onMediaAction: ((String) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * density

    private val topHeaderSlot = FrameLayout(context)
    private val topControlsRow = LinearLayout(context)
    private val muteBtn = TextView(context)
    private val nightBtn = TextView(context)
    private val settingsBtn = TextView(context)

    private val bottomLeftCol = LinearLayout(context)
    private val dockRow = LinearLayout(context)
    private val miniPlayerBar = LinearLayout(context)
    private val miniArt = ImageView(context)
    private val miniTitle = TextView(context)
    private val miniSubtitle = TextView(context)
    private val miniPrevBtn = ImageView(context)
    private val miniPlayBtn = ImageView(context)
    private val miniNextBtn = ImageView(context)

    private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)
    private var muted: Boolean = false
    private var nightActive: Boolean = false
    private var dockVisible: Boolean = false
    private var miniPlayerEnabled: Boolean = true
    private var mediaActive: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false

        // 1. Top-right controls (aligned near top-center/left-column end so they stay clear of the right avatar)
        topControlsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        // 3x-wide translucent red glass MUTE button
        muteBtn.apply {
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            minWidth = dp(112)
            setPadding(dp(16), 0, dp(16), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { onMuteToggle?.invoke() }
        }
        nightBtn.apply {
            text = "🌙"
            textSize = 15f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onNightToggle?.invoke() }
        }
        settingsBtn.apply {
            text = "⚙"
            textSize = 16f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onSettingsClick?.invoke() }
        }

        topControlsRow.addView(
            muteBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply {
                marginEnd = dp(8)
            },
        )
        topControlsRow.addView(
            nightBtn,
            LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(8)
            },
        )
        topControlsRow.addView(
            settingsBtn,
            LinearLayout.LayoutParams(dp(38), dp(38)),
        )

        // Top controls right-aligned inside the left 55% column (sized dynamically in onSizeChanged)
        topHeaderSlot.apply {
            isClickable = false
            isFocusable = false
        }
        topHeaderSlot.addView(
            topControlsRow,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END),
        )
        addView(
            topHeaderSlot,
            LayoutParams(dp(420), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                topMargin = dp(10)
            },
        )

        // 2. Bottom-left dedicated zone for MUSE_DOCK:
        // Circular Quick Dock positioned cleanly ABOVE the Inline Mini-Player (zero overlap with 7-day strip or avatar).
        bottomLeftCol.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.START
            isClickable = false
            isFocusable = false
        }

        dockRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val dockBg = 0x1AFFFFFF
        val dockStroke = 0x33FFFFFF
        dockRow.addView(
            createDockIconCircle(
                iconRes = R.drawable.ic_dock_weather,
                iconTint = 0xFF38BDF8.toInt(),
                fillColor = dockBg,
                strokeColor = dockStroke,
                onClick = { onWeatherClick?.invoke() },
            ),
        )
        dockRow.addView(
            createDockIconCircle(
                iconRes = R.drawable.ic_dock_home,
                iconTint = 0xFFFBBF24.toInt(),
                fillColor = dockBg,
                strokeColor = dockStroke,
                onClick = { onHomeClick?.invoke() },
            ),
        )
        dockRow.addView(
            createDockIconCircle(
                iconRes = R.drawable.ic_spotify_waves,
                iconTint = 0xFF1DB954.toInt(),
                fillColor = dockBg,
                strokeColor = dockStroke,
                onClick = { onSpotifyClick?.invoke() },
                onLongClick = { onSpotifyLongClick?.invoke() },
            ),
        )
        dockRow.addView(
            createDockIconCircle(
                iconRes = R.drawable.ic_dock_radio,
                iconTint = 0xFFFB7185.toInt(),
                fillColor = dockBg,
                strokeColor = dockStroke,
                onClick = { onRadioClick?.invoke() },
            ),
        )
        dockRow.addView(
            createDockIconCircle(
                iconRes = R.drawable.ic_dock_studio,
                iconTint = 0xFFC084FC.toInt(),
                fillColor = dockBg,
                strokeColor = dockStroke,
                last = true,
                onClick = { onStudioClick?.invoke() },
            ),
        )

        bottomLeftCol.addView(
            dockRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            },
        )

        // 3. Legible, finger-friendly Inline Mini-Player bar (width sized dynamically in onSizeChanged)
        miniPlayerBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener { onOpenNowPlaying?.invoke() }
        }

        miniArt.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(10f))
                }
            }
            setOnClickListener { onOpenNowPlaying?.invoke() }
        }
        miniPlayerBar.addView(
            miniArt,
            LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) },
        )

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { onOpenNowPlaying?.invoke() }
        }
        miniTitle.apply {
            textSize = 15.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        miniSubtitle.apply {
            textSize = 12.5f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(miniTitle)
        textCol.addView(miniSubtitle)
        miniPlayerBar.addView(
            textCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            },
        )

        setupTransportBtn(miniPrevBtn, R.drawable.ic_media_prev) { onMediaAction?.invoke("previous") }
        setupTransportBtn(miniPlayBtn, R.drawable.ic_media_play) { onMediaAction?.invoke("toggle") }
        setupTransportBtn(miniNextBtn, R.drawable.ic_media_next) { onMediaAction?.invoke("next") }

        miniPlayerBar.addView(miniPrevBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(5) })
        miniPlayerBar.addView(miniPlayBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(5) })
        miniPlayerBar.addView(miniNextBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        bottomLeftCol.addView(
            miniPlayerBar,
            LinearLayout.LayoutParams(dp(380), LinearLayout.LayoutParams.WRAP_CONTENT),
        )

        addView(
            bottomLeftCol,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                marginStart = dp(20)
                bottomMargin = dp(14)
            },
        )

        applyPalette(palette)
        refreshMuteVisual()
        refreshNightVisual()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        val leftHeaderW = (w * 0.545f).toInt().coerceAtLeast(dp(260))
        val headerLp = topHeaderSlot.layoutParams
        if (headerLp != null && headerLp.width != leftHeaderW) {
            headerLp.width = leftHeaderW
            topHeaderSlot.layoutParams = headerLp
        }
        val miniW = (w * 0.525f).toInt().coerceAtLeast(dp(260))
        val miniLp = miniPlayerBar.layoutParams
        if (miniLp != null && miniLp.width != miniW) {
            miniLp.width = miniW
            miniPlayerBar.layoutParams = miniLp
        }
    }

    fun applyPalette(palette: ThemePalette) {
        this.palette = palette
        val glassBg = ClockThemeEngine.withAlpha(palette.cardBg, 0xA8)
        val glassStroke = ClockThemeEngine.withAlpha(palette.divider, 0xAA)
        val ripple = ClockThemeEngine.withAlpha(palette.accent, 0x44)

        nightBtn.setTextColor(palette.primaryText)
        nightBtn.background = glassPill(glassBg, glassStroke, ripple, 999f)
        settingsBtn.setTextColor(palette.primaryText)
        settingsBtn.background = glassPill(glassBg, glassStroke, ripple, 999f)

        miniPlayerBar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(18f)
            setColor(ClockThemeEngine.withAlpha(palette.cardBg, 0xBE))
            setStroke(dp(1), ClockThemeEngine.withAlpha(palette.divider, 0xAA))
        }
        miniTitle.setTextColor(palette.primaryText)
        miniSubtitle.setTextColor(palette.secondaryText)
        miniPrevBtn.setColorFilter(0xFFE2E8F0.toInt())
        miniPrevBtn.background = glassPill(0x1AFFFFFF, 0x2EFFFFFF, ripple, 999f)
        miniPlayBtn.setColorFilter(0xFF0F172A.toInt())
        miniPlayBtn.background = glassPill(0xFFF8FAFC.toInt(), 0xFFFFFFFF.toInt(), 0x330F172A, 999f)
        miniNextBtn.setColorFilter(0xFFE2E8F0.toInt())
        miniNextBtn.background = glassPill(0x1AFFFFFF, 0x2EFFFFFF, ripple, 999f)
    }

    fun updateState(
        showDock: Boolean,
        showMiniPlayer: Boolean,
        isMuted: Boolean,
        isNight: Boolean,
        nowPlaying: NowPlayingUi,
        suppressAll: Boolean = false,
    ) {
        dockVisible = showDock && !suppressAll
        miniPlayerEnabled = showMiniPlayer && !suppressAll
        mediaActive = nowPlaying.active

        topControlsRow.visibility = if (dockVisible) View.VISIBLE else View.GONE
        dockRow.visibility = if (dockVisible) View.VISIBLE else View.GONE

        val showMini = miniPlayerEnabled && mediaActive
        miniPlayerBar.visibility = if (showMini) View.VISIBLE else View.GONE
        if (showMini) {
            miniTitle.text = nowPlaying.title.ifBlank { nowPlaying.source.ifBlank { "Now Playing" } }
            val sub = listOf(nowPlaying.artist, nowPlaying.source).filter { it.isNotBlank() }.joinToString(" · ")
            miniSubtitle.text = sub
            miniSubtitle.visibility = if (sub.isNotBlank()) View.VISIBLE else View.GONE
            miniPlayBtn.setImageResource(
                if (nowPlaying.playing) R.drawable.ic_media_pause else R.drawable.ic_media_play,
            )
            if (nowPlaying.artwork != null && !nowPlaying.artwork.isRecycled) {
                miniArt.clearColorFilter()
                miniArt.setImageBitmap(nowPlaying.artwork)
                miniArt.setBackgroundColor(Color.TRANSPARENT)
            } else {
                miniArt.setImageResource(R.drawable.ic_wave)
                miniArt.setColorFilter(palette.accent)
                miniArt.setBackgroundColor(ClockThemeEngine.withAlpha(palette.accent, 0x26))
            }
        }

        if (muted != isMuted) {
            muted = isMuted
            refreshMuteVisual()
        }
        if (nightActive != isNight) {
            nightActive = isNight
            refreshNightVisual()
        }
        visibility = if (dockVisible || showMini) View.VISIBLE else View.GONE
    }

    private fun refreshMuteVisual() {
        val ripple = 0x44FCA5A5
        if (muted) {
            muteBtn.text = "🔇 ${context.getString(R.string.standby_muted)}"
            muteBtn.setTextColor(0xFFFFFFFF.toInt())
            // Translucent frosted red glass — clearly muted without looking like a heavy opaque block
            muteBtn.background = glassPill(0x66DC2626, 0xCCF87171.toInt(), ripple, 999f)
        } else {
            muteBtn.text = "🎙 ${context.getString(R.string.standby_mute)}"
            muteBtn.setTextColor(0xF2FFFFFF.toInt())
            // Subtle crystal red tint
            muteBtn.background = glassPill(0x36EF4444, 0x80F87171.toInt(), ripple, 999f)
        }
    }

    private fun refreshNightVisual() {
        nightBtn.text = if (nightActive) "☀" else "🌙"
    }

    private fun createDockIconCircle(
        iconRes: Int,
        iconTint: Int,
        fillColor: Int,
        strokeColor: Int,
        last: Boolean = false,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null,
    ): ImageView {
        val size = dp(52)
        val pad = dp(13)
        return ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(iconTint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(pad, pad, pad, pad)
            background = glassPill(fillColor, strokeColor, 0x44FFFFFF, 999f)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            if (onLongClick != null) {
                isLongClickable = true
                setOnLongClickListener {
                    onLongClick()
                    true
                }
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (!last) marginEnd = dp(12)
            }
        }
    }

    private fun setupTransportBtn(btn: ImageView, iconRes: Int, onClick: () -> Unit) {
        val pad = dp(10)
        btn.apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(pad, pad, pad, pad)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun glassPill(fillColor: Int, strokeColor: Int, rippleColor: Int, radiusDp: Float): Drawable {
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (radiusDp >= 500f) dpf(999f) else dpf(radiusDp)
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null)
    }
}
