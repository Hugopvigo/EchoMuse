package io.echomuse.app.ui.clocks

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Apple Watch / iOS StandBy-style live visual picker for ClockStyle faces and ClockSkin palettes.
 * Opened via Long-Press or Swipe Up on Standby. Tuned for Echo Show 5 (960x480 landscape).
 */
class FaceStudioOverlayView(context: Context) : FrameLayout(context) {
    var onSelectStyle: ((ClockStyle) -> Unit)? = null
    var onSelectSkin: ((ClockSkin) -> Unit)? = null
    var onToggleStyleEnabled: ((ClockStyle, Boolean) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * density

    private val isEs: Boolean = Locale.getDefault().language.equals("es", ignoreCase = true)

    private val rootContainer = LinearLayout(context)
    private val titleView = TextView(context)
    private val subtitleView = TextView(context)
    private val doneBtn = TextView(context)

    private val facesLabelView = TextView(context)
    private val facesScroll = HorizontalScrollView(context)
    private val facesRow = LinearLayout(context)

    private val skinsLabelView = TextView(context)
    private val skinsScroll = HorizontalScrollView(context)
    private val skinsRow = LinearLayout(context)

    private var selectedStyle: ClockStyle = ClockStyle.MUSE_HUB
    private var selectedSkin: ClockSkin = ClockSkin.OBSIDIAN
    private var enabledStyles: LinkedHashSet<ClockStyle> = LinkedHashSet(ClockStyle.values().toList())
    private var activePalette: ThemePalette = ClockThemeEngine.palette(selectedSkin)

    private class FaceCardHolder(
        val style: ClockStyle,
        val cardView: LinearLayout,
        val thumbView: FacePreviewThumbView,
        val nameView: TextView,
        val toggleChip: TextView,
    )

    private class SkinSwatchHolder(
        val skin: ClockSkin,
        val pillView: LinearLayout,
        val labelView: TextView,
    )

    private val faceHolders = ArrayList<FaceCardHolder>(ClockStyle.values().size)
    private val skinHolders = ArrayList<SkinSwatchHolder>(ClockSkin.values().size)

    init {
        visibility = View.GONE
        alpha = 0f
        setBackgroundColor(0xD9070B12.toInt())
        isClickable = true
        isFocusable = true

        rootContainer.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }

        // Header row
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleView.apply {
            text = if (isEs) "Esferas y Skins" else "Faces & Skins"
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        subtitleView.apply {
            textSize = 12f
        }
        titleCol.addView(titleView)
        titleCol.addView(subtitleView)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        doneBtn.apply {
            text = if (isEs) "Listo" else "Done"
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(8), dp(20), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                close()
                onClose?.invoke()
            }
        }
        header.addView(doneBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        rootContainer.addView(
            header,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            },
        )

        // Faces section label + HorizontalScrollView
        facesLabelView.apply {
            text = if (isEs) "Esferas  •  Toca para previsualizar, ✓ para rotación" else "Clock Faces  •  Tap to preview, ✓ for swipe rotation"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        rootContainer.addView(
            facesLabelView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        facesRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        for (style in ClockStyle.values()) {
            val holder = buildFaceCard(style)
            faceHolders.add(holder)
            facesRow.addView(
                holder.cardView,
                LinearLayout.LayoutParams(dp(138), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                },
            )
        }
        facesScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(facesRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        rootContainer.addView(
            facesScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = dp(10)
            },
        )

        // Skins section label + HorizontalScrollView
        skinsLabelView.apply {
            text = if (isEs) "Skins de color" else "Color Skins"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        rootContainer.addView(
            skinsLabelView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        skinsRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        for (skin in ClockSkin.values()) {
            val holder = buildSkinSwatch(skin)
            skinHolders.add(holder)
            skinsRow.addView(
                holder.pillView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                    marginEnd = dp(8)
                },
            )
        }
        skinsScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(skinsRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        rootContainer.addView(
            skinsScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )

        addView(rootContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        refreshVisuals()
    }

    fun open(
        currentStyle: ClockStyle,
        currentSkin: ClockSkin,
        enabledStyles: Set<ClockStyle>,
    ) {
        selectedStyle = currentStyle
        selectedSkin = currentSkin
        this.enabledStyles.clear()
        if (enabledStyles.isEmpty()) {
            this.enabledStyles.add(currentStyle)
        } else {
            this.enabledStyles.addAll(enabledStyles)
        }
        activePalette = ClockThemeEngine.palette(currentSkin)
        refreshVisuals()

        animate().cancel()
        visibility = View.VISIBLE
        alpha = 0f
        translationY = dpf(16f)
        animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(ANIM_MS)
            .start()

        post { scrollToSelection() }
    }

    fun close() {
        animate().cancel()
        visibility = View.GONE
        alpha = 0f
        translationY = 0f
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            animate().cancel()
        }
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }

    private fun buildFaceCard(style: ClockStyle): FaceCardHolder {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                selectedStyle = style
                refreshVisuals()
                onSelectStyle?.invoke(style)
            }
        }

        val thumb = FacePreviewThumbView(context, style)
        card.addView(
            thumb,
            LinearLayout.LayoutParams(dp(120), dp(84)).apply {
                bottomMargin = dp(6)
            },
        )

        val nameTv = TextView(context).apply {
            text = styleDisplayName(style)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(
            nameTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        val toggleChip = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val currentlyEnabled = enabledStyles.contains(style)
                if (currentlyEnabled) {
                    // Always keep at least 1 face enabled in swipe rotation
                    if (enabledStyles.size <= 1) return@setOnClickListener
                    enabledStyles.remove(style)
                    refreshVisuals()
                    onToggleStyleEnabled?.invoke(style, false)
                } else {
                    enabledStyles.add(style)
                    refreshVisuals()
                    onToggleStyleEnabled?.invoke(style, true)
                }
            }
        }
        card.addView(
            toggleChip,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(30)),
        )

        return FaceCardHolder(style, card, thumb, nameTv, toggleChip)
    }

    private fun buildSkinSwatch(skin: ClockSkin): SkinSwatchHolder {
        val skinPalette = ClockThemeEngine.palette(skin)
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(14), dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                selectedSkin = skin
                activePalette = ClockThemeEngine.palette(skin)
                refreshVisuals()
                onSelectSkin?.invoke(skin)
            }
        }

        val dot = SkinSwatchDotView(context, skinPalette)
        pill.addView(
            dot,
            LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginEnd = dp(8)
            },
        )

        val label = TextView(context).apply {
            text = skinDisplayName(skin)
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isSingleLine = true
        }
        pill.addView(label)

        return SkinSwatchHolder(skin, pill, label)
    }

    private fun refreshVisuals() {
        val p = activePalette
        setBackgroundColor(ClockThemeEngine.withAlpha(p.bgTop, 0xE6))

        titleView.setTextColor(p.primaryText)
        val count = enabledStyles.size
        subtitleView.text = if (isEs) {
            "$count esferas en rotación  •  Skin: ${skinDisplayName(selectedSkin)}"
        } else {
            "$count faces in rotation  •  Skin: ${skinDisplayName(selectedSkin)}"
        }
        subtitleView.setTextColor(p.secondaryText)

        doneBtn.setTextColor(p.bgTop)
        doneBtn.background = rippleRounded(
            fillColor = p.accent,
            strokeColor = p.accent,
            rippleColor = ClockThemeEngine.withAlpha(p.primaryText, 0x44),
            radiusDp = 20f,
        )

        facesLabelView.setTextColor(p.secondaryText)
        skinsLabelView.setTextColor(p.secondaryText)

        for (holder in faceHolders) {
            val isSelected = holder.style == selectedStyle
            val isEnabled = enabledStyles.contains(holder.style)
            val isLastEnabled = isEnabled && enabledStyles.size <= 1

            holder.thumbView.setPalette(p)
            holder.nameView.setTextColor(if (isSelected) p.accent else p.primaryText)

            holder.cardView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpf(16f)
                setColor(
                    if (isSelected) {
                        ClockThemeEngine.withAlpha(p.cardBg, 0xFF)
                    } else {
                        ClockThemeEngine.withAlpha(p.cardBg, 0xBB)
                    },
                )
                setStroke(
                    if (isSelected) dp(2) else dp(1),
                    if (isSelected) p.accent else ClockThemeEngine.withAlpha(p.divider, 0xAA),
                )
            }

            holder.toggleChip.text = when {
                isEnabled && isEs -> "✓ Activa"
                isEnabled -> "✓ Active"
                isEs -> "○ Oculta"
                else -> "○ Hidden"
            }
            holder.toggleChip.alpha = if (isLastEnabled) 0.72f else 1f
            holder.toggleChip.setTextColor(if (isEnabled) p.accent else p.secondaryText)
            holder.toggleChip.background = rippleRounded(
                fillColor = if (isEnabled) {
                    ClockThemeEngine.withAlpha(p.accent, 0x26)
                } else {
                    ClockThemeEngine.withAlpha(p.bgBottom, 0x99)
                },
                strokeColor = if (isEnabled) {
                    ClockThemeEngine.withAlpha(p.accent, 0x99)
                } else {
                    ClockThemeEngine.withAlpha(p.divider, 0x88)
                },
                rippleColor = ClockThemeEngine.withAlpha(p.accent, 0x40),
                radiusDp = 15f,
            )
        }

        for (holder in skinHolders) {
            val isSelected = holder.skin == selectedSkin
            val sp = ClockThemeEngine.palette(holder.skin)
            holder.labelView.setTextColor(if (isSelected) p.accent else p.primaryText)
            holder.pillView.background = rippleRounded(
                fillColor = if (isSelected) {
                    ClockThemeEngine.withAlpha(p.cardBg, 0xFF)
                } else {
                    ClockThemeEngine.withAlpha(p.cardBg, 0xA8)
                },
                strokeColor = if (isSelected) p.accent else ClockThemeEngine.withAlpha(sp.divider, 0xCC),
                rippleColor = ClockThemeEngine.withAlpha(sp.accent, 0x44),
                radiusDp = 24f,
                strokeWidthDp = if (isSelected) 2 else 1,
            )
        }
    }

    private fun scrollToSelection() {
        val faceHolder = faceHolders.firstOrNull { it.style == selectedStyle }
        if (faceHolder != null) {
            val targetX = (faceHolder.cardView.left - dp(24)).coerceAtLeast(0)
            facesScroll.smoothScrollTo(targetX, 0)
        }
        val skinHolder = skinHolders.firstOrNull { it.skin == selectedSkin }
        if (skinHolder != null) {
            val targetX = (skinHolder.pillView.left - dp(24)).coerceAtLeast(0)
            skinsScroll.smoothScrollTo(targetX, 0)
        }
    }

    private fun rippleRounded(
        fillColor: Int,
        strokeColor: Int,
        rippleColor: Int,
        radiusDp: Float,
        strokeWidthDp: Int = 1,
    ): Drawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(radiusDp)
            setColor(fillColor)
            setStroke(dp(strokeWidthDp), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
    }

    private fun styleDisplayName(style: ClockStyle): String = when (style) {
        ClockStyle.MUSE_HUB -> "Muse Hub"
        ClockStyle.MUSE_DOCK -> "Muse Dock"
        ClockStyle.DASHBOARD -> if (isEs) "Panel" else "Dashboard"
        ClockStyle.OVERLAP -> "Overlap"
        ClockStyle.FLIP -> "Flip"
        ClockStyle.ANALOG -> if (isEs) "Analógico" else "Analog"
        ClockStyle.LCARS_PRO -> "LCARS Pro"
        ClockStyle.NIGHT_RED -> if (isEs) "Noche Roja" else "Night Red"
        ClockStyle.USAGE_METERS -> if (isEs) "Medidores" else "Usage Meters"
        ClockStyle.VU_METER -> "VU Meter"
        ClockStyle.NIXIE -> "Nixie"
        ClockStyle.SPLIT_FLAP -> "Split-Flap"
        ClockStyle.SOLAR_HORIZON -> if (isEs) "Horizonte" else "Solar Horizon"
        ClockStyle.WORD_CLOCK -> if (isEs) "Palabras" else "Word Clock"
        ClockStyle.PIXEL_MATRIX -> if (isEs) "Matriz LED" else "Pixel Matrix"
        ClockStyle.EDITORIAL -> "Editorial"
        ClockStyle.PHOTO_FRAME -> if (isEs) "Marco Fotos" else "Photo Frame"
        ClockStyle.MUSE_STAGE -> "Muse Stage"
    }

    private fun skinDisplayName(skin: ClockSkin): String = when (skin) {
        ClockSkin.OBSIDIAN -> "Obsidian"
        ClockSkin.SYNTHWAVE -> "Synthwave"
        ClockSkin.LINEN -> "Linen"
        ClockSkin.PAPER -> "Paper"
        ClockSkin.PRAIRIE -> "Prairie"
        ClockSkin.LCARS -> "LCARS"
        ClockSkin.NIGHT_RED -> "Night Red"
        ClockSkin.BRAUN_DARK -> "Braun Dark"
        ClockSkin.BRAUN_LIGHT -> "Braun Light"
        ClockSkin.MCINTOSH -> "McIntosh"
        ClockSkin.NIXIE_AMBER -> "Nixie Amber"
        ClockSkin.VFD_TEAL -> "VFD Teal"
        ClockSkin.TERMINAL_CRT -> "CRT"
        ClockSkin.NORDIC -> "Nordic"
        ClockSkin.TOKYO_NIGHT -> "Tokyo Night"
    }

    /**
     * Two-tone circular skin swatch preview (bgTop + accent + accentAlt dot).
     */
    private class SkinSwatchDotView(
        context: Context,
        private val skinPalette: ThemePalette,
    ) : View(context) {
        private val density = context.resources.displayMetrics.density
        private fun dpf(v: Float): Float = v * density

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpf(2.2f)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = min(cx, cy) - dpf(2f)
            if (r <= 0f) return

            fillPaint.color = skinPalette.bgTop
            canvas.drawCircle(cx, cy, r, fillPaint)

            ringPaint.color = skinPalette.accent
            canvas.drawCircle(cx, cy, r, ringPaint)

            fillPaint.color = skinPalette.accent
            canvas.drawCircle(cx - r * 0.24f, cy, r * 0.34f, fillPaint)

            fillPaint.color = skinPalette.accentAlt
            canvas.drawCircle(cx + r * 0.28f, cy, r * 0.22f, fillPaint)
        }
    }

    /**
     * Lightweight zero-allocation miniature Canvas preview for each ClockStyle using live ThemePalette.
     */
    private class FacePreviewThumbView(
        context: Context,
        private val style: ClockStyle,
    ) : View(context) {
        private val density = context.resources.displayMetrics.density
        private fun dpf(v: Float): Float = v * density

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val smallTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        private val bounds = RectF()
        private val tmpRect = RectF()
        private val arcPath = Path()

        private var palette: ThemePalette = ClockThemeEngine.palette(ClockSkin.OBSIDIAN)

        fun setPalette(palette: ThemePalette) {
            this.palette = palette
            updateShader(width, height)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            bounds.set(0f, 0f, w.toFloat(), h.toFloat())
            updateShader(w, h)
        }

        private fun updateShader(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            val top = if (style == ClockStyle.NIGHT_RED) 0xFF000000.toInt() else palette.bgTop
            val bot = if (style == ClockStyle.NIGHT_RED) 0xFF000000.toInt() else palette.bgBottom
            bgPaint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bot, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val r = dpf(10f)
            canvas.drawRoundRect(bounds, r, r, bgPaint)

            val primary = if (style == ClockStyle.NIGHT_RED) 0xFFCC1100.toInt() else palette.primaryText
            val secondary = if (style == ClockStyle.NIGHT_RED) 0xFF7A0D05.toInt() else palette.secondaryText
            val accent = if (style == ClockStyle.NIGHT_RED) 0xFFCC1100.toInt() else palette.accent
            val accentAlt = palette.accentAlt

            when (style) {
                ClockStyle.MUSE_HUB -> {
                    shapePaint.color = ClockThemeEngine.withAlpha(accent, 0x33)
                    canvas.drawCircle(w * 0.24f, h * 0.5f, h * 0.24f, shapePaint)
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(1.6f)
                    canvas.drawCircle(w * 0.24f, h * 0.5f, h * 0.24f, strokePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.30f
                    canvas.drawText("10:42", w * 0.66f, h * 0.50f, textPaint)
                    shapePaint.color = ClockThemeEngine.withAlpha(palette.cardBg, 0xCC)
                    tmpRect.set(w * 0.44f, h * 0.60f, w * 0.90f, h * 0.80f)
                    canvas.drawRoundRect(tmpRect, dpf(4f), dpf(4f), shapePaint)
                }
                ClockStyle.MUSE_DOCK -> {
                    textPaint.color = primary
                    textPaint.textSize = h * 0.28f
                    canvas.drawText("10:42", w * 0.26f, h * 0.42f, textPaint)
                    shapePaint.color = 0xFF1DB954.toInt()
                    canvas.drawCircle(w * 0.26f, h * 0.66f, h * 0.08f, shapePaint)
                    shapePaint.color = ClockThemeEngine.withAlpha(accent, 0x99)
                    canvas.drawCircle(w * 0.14f, h * 0.66f, h * 0.08f, shapePaint)
                    canvas.drawCircle(w * 0.38f, h * 0.66f, h * 0.08f, shapePaint)
                    shapePaint.color = ClockThemeEngine.withAlpha(palette.cardBg, 0xDD)
                    tmpRect.set(w * 0.08f, h * 0.78f, w * 0.54f, h * 0.92f)
                    canvas.drawRoundRect(tmpRect, dpf(4f), dpf(4f), shapePaint)
                    shapePaint.color = ClockThemeEngine.withAlpha(accent, 0x33)
                    canvas.drawCircle(w * 0.78f, h * 0.52f, h * 0.26f, shapePaint)
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(1.6f)
                    canvas.drawCircle(w * 0.78f, h * 0.52f, h * 0.26f, strokePaint)
                }
                ClockStyle.DASHBOARD -> {
                    textPaint.color = primary
                    textPaint.textSize = h * 0.32f
                    canvas.drawText("10:42", w * 0.36f, h * 0.52f, textPaint)
                    shapePaint.color = ClockThemeEngine.withAlpha(palette.cardBg, 0xDD)
                    tmpRect.set(w * 0.64f, h * 0.16f, w * 0.90f, h * 0.46f)
                    canvas.drawRoundRect(tmpRect, dpf(5f), dpf(5f), shapePaint)
                    tmpRect.set(w * 0.64f, h * 0.54f, w * 0.90f, h * 0.84f)
                    canvas.drawRoundRect(tmpRect, dpf(5f), dpf(5f), shapePaint)
                }
                ClockStyle.OVERLAP -> {
                    textPaint.color = ClockThemeEngine.withAlpha(accent, 0x66)
                    textPaint.textSize = h * 0.58f
                    canvas.drawText("10", w * 0.36f, h * 0.72f, textPaint)
                    textPaint.color = primary
                    canvas.drawText("42", w * 0.64f, h * 0.72f, textPaint)
                }
                ClockStyle.FLIP, ClockStyle.SPLIT_FLAP -> {
                    shapePaint.color = palette.cardBg
                    tmpRect.set(w * 0.12f, h * 0.20f, w * 0.46f, h * 0.80f)
                    canvas.drawRoundRect(tmpRect, dpf(5f), dpf(5f), shapePaint)
                    tmpRect.set(w * 0.54f, h * 0.20f, w * 0.88f, h * 0.80f)
                    canvas.drawRoundRect(tmpRect, dpf(5f), dpf(5f), shapePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.34f
                    canvas.drawText("10", w * 0.29f, h * 0.62f, textPaint)
                    canvas.drawText("42", w * 0.71f, h * 0.62f, textPaint)
                    strokePaint.color = palette.bgTop
                    strokePaint.strokeWidth = dpf(1.2f)
                    canvas.drawLine(w * 0.12f, h * 0.50f, w * 0.88f, h * 0.50f, strokePaint)
                }
                ClockStyle.ANALOG -> {
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val cr = h * 0.34f
                    strokePaint.color = secondary
                    strokePaint.strokeWidth = dpf(1.6f)
                    canvas.drawCircle(cx, cy, cr, strokePaint)
                    strokePaint.color = primary
                    strokePaint.strokeWidth = dpf(2.2f)
                    canvas.drawLine(cx, cy, cx + cos(-2.1).toFloat() * cr * 0.55f, cy + sin(-2.1).toFloat() * cr * 0.55f, strokePaint)
                    strokePaint.strokeWidth = dpf(1.6f)
                    canvas.drawLine(cx, cy, cx + cos(-0.6).toFloat() * cr * 0.78f, cy + sin(-0.6).toFloat() * cr * 0.78f, strokePaint)
                    strokePaint.color = accent
                    canvas.drawLine(cx, cy, cx + cos(1.2).toFloat() * cr * 0.82f, cy + sin(1.2).toFloat() * cr * 0.82f, strokePaint)
                }
                ClockStyle.LCARS_PRO -> {
                    shapePaint.color = accent
                    tmpRect.set(w * 0.08f, h * 0.14f, w * 0.24f, h * 0.86f)
                    canvas.drawRoundRect(tmpRect, dpf(6f), dpf(6f), shapePaint)
                    shapePaint.color = accentAlt
                    tmpRect.set(w * 0.20f, h * 0.14f, w * 0.90f, h * 0.28f)
                    canvas.drawRoundRect(tmpRect, dpf(4f), dpf(4f), shapePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.30f
                    canvas.drawText("10:42", w * 0.58f, h * 0.68f, textPaint)
                }
                ClockStyle.NIGHT_RED -> {
                    textPaint.color = primary
                    textPaint.textSize = h * 0.40f
                    canvas.drawText("02:15", w * 0.5f, h * 0.64f, textPaint)
                }
                ClockStyle.USAGE_METERS -> {
                    strokePaint.strokeWidth = dpf(4f)
                    val cy = h * 0.56f
                    val rr = h * 0.20f
                    for (idx in 0..2) {
                        val cx = w * (0.24f + idx * 0.26f)
                        strokePaint.color = ClockThemeEngine.withAlpha(palette.divider, 0x99)
                        canvas.drawCircle(cx, cy, rr, strokePaint)
                        strokePaint.color = if (idx == 1) accentAlt else accent
                        tmpRect.set(cx - rr, cy - rr, cx + rr, cy + rr)
                        canvas.drawArc(tmpRect, -90f, 170f + idx * 45f, false, strokePaint)
                    }
                }
                ClockStyle.VU_METER -> {
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(2f)
                    tmpRect.set(w * 0.16f, h * 0.24f, w * 0.84f, h * 1.05f)
                    canvas.drawArc(tmpRect, 200f, 140f, false, strokePaint)
                    strokePaint.color = accentAlt
                    canvas.drawLine(w * 0.5f, h * 0.78f, w * 0.66f, h * 0.34f, strokePaint)
                }
                ClockStyle.NIXIE -> {
                    shapePaint.color = ClockThemeEngine.withAlpha(accent, 0x26)
                    for (i in 0..3) {
                        val x = w * (0.12f + i * 0.20f)
                        tmpRect.set(x, h * 0.18f, x + w * 0.16f, h * 0.82f)
                        canvas.drawRoundRect(tmpRect, dpf(6f), dpf(6f), shapePaint)
                    }
                    textPaint.color = accent
                    textPaint.textSize = h * 0.34f
                    canvas.drawText("10:42", w * 0.5f, h * 0.62f, textPaint)
                }
                ClockStyle.SOLAR_HORIZON -> {
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(1.8f)
                    arcPath.reset()
                    arcPath.moveTo(w * 0.10f, h * 0.70f)
                    arcPath.quadTo(w * 0.50f, h * 0.18f, w * 0.90f, h * 0.70f)
                    canvas.drawPath(arcPath, strokePaint)
                    shapePaint.color = accent
                    canvas.drawCircle(w * 0.62f, h * 0.44f, dpf(5f), shapePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.24f
                    canvas.drawText("10:42", w * 0.5f, h * 0.86f, textPaint)
                }
                ClockStyle.WORD_CLOCK -> {
                    smallTextPaint.color = secondary
                    smallTextPaint.textSize = h * 0.18f
                    canvas.drawText("IT IS", w * 0.5f, h * 0.34f, smallTextPaint)
                    textPaint.color = accent
                    textPaint.textSize = h * 0.22f
                    canvas.drawText("TEN FORTY", w * 0.5f, h * 0.60f, textPaint)
                    smallTextPaint.color = primary
                    canvas.drawText("TWO", w * 0.5f, h * 0.82f, smallTextPaint)
                }
                ClockStyle.PIXEL_MATRIX -> {
                    val cols = 9
                    val rows = 5
                    val dx = w * 0.76f / cols
                    val dy = h * 0.56f / rows
                    for (rIdx in 0 until rows) {
                        for (cIdx in 0 until cols) {
                            val lit = (cIdx == 1 || cIdx == 4 || cIdx == 7 || rIdx == 0 || rIdx == 4)
                            shapePaint.color = if (lit) accent else ClockThemeEngine.withAlpha(palette.divider, 0x66)
                            canvas.drawCircle(w * 0.15f + cIdx * dx, h * 0.25f + rIdx * dy, dpf(2f), shapePaint)
                        }
                    }
                }
                ClockStyle.EDITORIAL -> {
                    textPaint.color = primary
                    textPaint.textSize = h * 0.40f
                    canvas.drawText("10:42", w * 0.5f, h * 0.54f, textPaint)
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(1.4f)
                    canvas.drawLine(w * 0.26f, h * 0.66f, w * 0.74f, h * 0.66f, strokePaint)
                    smallTextPaint.color = secondary
                    smallTextPaint.textSize = h * 0.14f
                    canvas.drawText("SUNDAY • 14", w * 0.5f, h * 0.82f, smallTextPaint)
                }
                ClockStyle.PHOTO_FRAME -> {
                    shapePaint.color = ClockThemeEngine.withAlpha(accentAlt, 0x33)
                    tmpRect.set(w * 0.10f, h * 0.14f, w * 0.90f, h * 0.86f)
                    canvas.drawRoundRect(tmpRect, dpf(6f), dpf(6f), shapePaint)
                    shapePaint.color = accent
                    canvas.drawCircle(w * 0.28f, h * 0.34f, dpf(5f), shapePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.22f
                    canvas.drawText("10:42", w * 0.68f, h * 0.76f, textPaint)
                }
                ClockStyle.MUSE_STAGE -> {
                    shapePaint.color = ClockThemeEngine.withAlpha(accent, 0x33)
                    canvas.drawCircle(w * 0.5f, h * 0.44f, h * 0.24f, shapePaint)
                    strokePaint.color = accent
                    strokePaint.strokeWidth = dpf(1.8f)
                    canvas.drawCircle(w * 0.5f, h * 0.44f, h * 0.24f, strokePaint)
                    textPaint.color = primary
                    textPaint.textSize = h * 0.20f
                    canvas.drawText("10:42", w * 0.5f, h * 0.86f, textPaint)
                }
            }
        }
    }

    companion object {
        private const val ANIM_MS = 180L
    }
}
