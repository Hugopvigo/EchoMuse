package io.echomuse.app.ui.clocks

enum class ClockSkin {
    OBSIDIAN,
    SYNTHWAVE,
    LINEN,
    PAPER,
    PRAIRIE,
    LCARS,
    NIGHT_RED,
}

enum class ClockStyle {
    MUSE_HUB,
    DASHBOARD,
    OVERLAP,
    FLIP,
    ANALOG,
    LCARS_PRO,
    NIGHT_RED,
    USAGE_METERS,
}

data class ThemePalette(
    val bgTop: Int,
    val bgBottom: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val accentAlt: Int,
    val cardBg: Int,
    val divider: Int,
)

object ClockThemeEngine {
    private val obsidian = ThemePalette(
        bgTop = 0xFF0A0D12.toInt(),
        bgBottom = 0xFF141A24.toInt(),
        primaryText = 0xFFF3F6FA.toInt(),
        secondaryText = 0xFF9AA8BC.toInt(),
        accent = 0xFF58E4D3.toInt(),
        accentAlt = 0xFF7B9CFF.toInt(),
        cardBg = 0xFF1B2330.toInt(),
        divider = 0xFF2B3648.toInt(),
    )

    private val synthwave = ThemePalette(
        bgTop = 0xFF120726.toInt(),
        bgBottom = 0xFF2A0E45.toInt(),
        primaryText = 0xFFFFF2FC.toInt(),
        secondaryText = 0xFFD5A8E8.toInt(),
        accent = 0xFFFF3CAC.toInt(),
        accentAlt = 0xFF2AFADF.toInt(),
        cardBg = 0xFF24103B.toInt(),
        divider = 0xFF47216B.toInt(),
    )

    private val linen = ThemePalette(
        bgTop = 0xFF26211B.toInt(),
        bgBottom = 0xFF3A3229.toInt(),
        primaryText = 0xFFF6EFE4.toInt(),
        secondaryText = 0xFFC7B9A5.toInt(),
        accent = 0xFFD8A46C.toInt(),
        accentAlt = 0xFFA6B99B.toInt(),
        cardBg = 0xFF312A22.toInt(),
        divider = 0xFF4E4337.toInt(),
    )

    private val paper = ThemePalette(
        bgTop = 0xFFF5F1E8.toInt(),
        bgBottom = 0xFFE8E1D3.toInt(),
        primaryText = 0xFF1E1D1A.toInt(),
        secondaryText = 0xFF5E584D.toInt(),
        accent = 0xFFC4452B.toInt(),
        accentAlt = 0xFF2E5E7E.toInt(),
        cardBg = 0xFFECE6D9.toInt(),
        divider = 0xFFCFC6B5.toInt(),
    )

    private val prairie = ThemePalette(
        bgTop = 0xFF18241C.toInt(),
        bgBottom = 0xFF263829.toInt(),
        primaryText = 0xFFF2F5E9.toInt(),
        secondaryText = 0xFFACC0A6.toInt(),
        accent = 0xFFD9B24C.toInt(),
        accentAlt = 0xFF7FB884.toInt(),
        cardBg = 0xFF203024.toInt(),
        divider = 0xFF39503E.toInt(),
    )

    private val lcars = ThemePalette(
        bgTop = 0xFF000000.toInt(),
        bgBottom = 0xFF0B0A10.toInt(),
        primaryText = 0xFFFFE6B8.toInt(),
        secondaryText = 0xFFD1A4FF.toInt(),
        accent = 0xFFFF9933.toInt(),
        accentAlt = 0xFF9999FF.toInt(),
        cardBg = 0xFF15121F.toInt(),
        divider = 0xFF553B75.toInt(),
    )

    private val nightRed = ThemePalette(
        bgTop = 0xFF000000.toInt(),
        bgBottom = 0xFF000000.toInt(),
        primaryText = 0xFFCC1100.toInt(),
        secondaryText = 0xFF7A0D05.toInt(),
        accent = 0xFFCC1100.toInt(),
        accentAlt = 0xFF881100.toInt(),
        cardBg = 0xFF0A0202.toInt(),
        divider = 0xFF330604.toInt(),
    )

    private val styles = ClockStyle.values()

    private const val NIGHT_BLACK = 0xFF000000.toInt()
    private const val DEEP_RED = 0xFF3B0A0A.toInt()
    private const val WARM_ORANGE = 0xFFC84B11.toInt()
    private const val PALE_GOLD = 0xFFF6C15C.toInt()

    fun palette(skin: ClockSkin): ThemePalette = when (skin) {
        ClockSkin.OBSIDIAN -> obsidian
        ClockSkin.SYNTHWAVE -> synthwave
        ClockSkin.LINEN -> linen
        ClockSkin.PAPER -> paper
        ClockSkin.PRAIRIE -> prairie
        ClockSkin.LCARS -> lcars
        ClockSkin.NIGHT_RED -> nightRed
    }

    /**
     * Interpolates sunrise sky gradient across 0f..1f:
     * pure night black -> deep red #3B0A0A -> warm orange #C84B11 -> pale gold #F6C15C.
     * Uses pure integer ARGB math so JVM unit tests run identically without Android stubs.
     */
    fun sunriseBackground(progress: Float): Pair<Int, Int> {
        val p = progress.coerceIn(0f, 1f)
        val topProgress = (p * 0.85f).coerceIn(0f, 1f)
        val bottom = sampleSunriseStop(p)
        val top = sampleSunriseStop(topProgress)
        return top to bottom
    }

    fun nextStyle(current: ClockStyle, delta: Int): ClockStyle {
        val count = styles.size
        val index = ((current.ordinal + delta) % count + count) % count
        return styles[index]
    }

    private fun sampleSunriseStop(t: Float): Int = when {
        t <= 1f / 3f -> lerpColor(NIGHT_BLACK, DEEP_RED, t * 3f)
        t <= 2f / 3f -> lerpColor(DEEP_RED, WARM_ORANGE, (t - 1f / 3f) * 3f)
        else -> lerpColor(WARM_ORANGE, PALE_GOLD, (t - 2f / 3f) * 3f)
    }

    fun lerpColor(start: Int, end: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a0 = (start ushr 24) and 0xFF
        val r0 = (start ushr 16) and 0xFF
        val g0 = (start ushr 8) and 0xFF
        val b0 = start and 0xFF
        val a1 = (end ushr 24) and 0xFF
        val r1 = (end ushr 16) and 0xFF
        val g1 = (end ushr 8) and 0xFF
        val b1 = end and 0xFF
        val a = (a0 + (a1 - a0) * t + 0.5f).toInt().coerceIn(0, 255)
        val r = (r0 + (r1 - r0) * t + 0.5f).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t + 0.5f).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun withAlpha(color: Int, alpha: Int): Int {
        val clamped = alpha.coerceIn(0, 255)
        return (clamped shl 24) or (color and 0x00FFFFFF)
    }
}
