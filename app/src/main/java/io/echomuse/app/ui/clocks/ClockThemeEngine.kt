package io.echomuse.app.ui.clocks

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class ClockSkin {
    OBSIDIAN,
    SYNTHWAVE,
    LINEN,
    PAPER,
    PRAIRIE,
    LCARS,
    NIGHT_RED,
    BRAUN_DARK,
    BRAUN_LIGHT,
    MCINTOSH,
    NIXIE_AMBER,
    VFD_TEAL,
    TERMINAL_CRT,
    NORDIC,
    TOKYO_NIGHT,
}

enum class ClockStyle {
    MUSE_HUB,
    MUSE_DOCK,
    DASHBOARD,
    OVERLAP,
    FLIP,
    ANALOG,
    LCARS_PRO,
    NIGHT_RED,
    USAGE_METERS,
    VU_METER,
    NIXIE,
    SPLIT_FLAP,
    SOLAR_HORIZON,
    WORD_CLOCK,
    PIXEL_MATRIX,
    EDITORIAL,
    PHOTO_FRAME,
    MUSE_STAGE,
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

    private val braunDark = ThemePalette(
        bgTop = 0xFF16171A.toInt(),
        bgBottom = 0xFF1E2024.toInt(),
        primaryText = 0xFFF4F4F0.toInt(),
        secondaryText = 0xFFA6A8AE.toInt(),
        accent = 0xFFFFD000.toInt(),
        accentAlt = 0xFFFF5500.toInt(),
        cardBg = 0xFF23252A.toInt(),
        divider = 0xFF383B42.toInt(),
    )

    private val braunLight = ThemePalette(
        bgTop = 0xFFF4F3EE.toInt(),
        bgBottom = 0xFFE7E5DC.toInt(),
        primaryText = 0xFF161616.toInt(),
        secondaryText = 0xFF5C5B55.toInt(),
        accent = 0xFFFF5500.toInt(),
        accentAlt = 0xFFD9A400.toInt(),
        cardBg = 0xFFEAE8DF.toInt(),
        divider = 0xFFCFCBC0.toInt(),
    )

    private val mcintosh = ThemePalette(
        bgTop = 0xFF040608.toInt(),
        bgBottom = 0xFF0A1017.toInt(),
        primaryText = 0xFFE8F7FF.toInt(),
        secondaryText = 0xFF84B3CC.toInt(),
        accent = 0xFF00C2FF.toInt(),
        accentAlt = 0xFF2CE69B.toInt(),
        cardBg = 0xFF0F1822.toInt(),
        divider = 0xFF1E3245.toInt(),
    )

    private val nixieAmber = ThemePalette(
        bgTop = 0xFF0B0502.toInt(),
        bgBottom = 0xFF170B05.toInt(),
        primaryText = 0xFFFFE3C2.toInt(),
        secondaryText = 0xFFC98C5B.toInt(),
        accent = 0xFFFF6A00.toInt(),
        accentAlt = 0xFFA838FF.toInt(),
        cardBg = 0xFF1E0F07.toInt(),
        divider = 0xFF402110.toInt(),
    )

    private val vfdTeal = ThemePalette(
        bgTop = 0xFF040A0B.toInt(),
        bgBottom = 0xFF091517.toInt(),
        primaryText = 0xFFE2FFF9.toInt(),
        secondaryText = 0xFF77C4B7.toInt(),
        accent = 0xFF28F7C8.toInt(),
        accentAlt = 0xFFFF8C42.toInt(),
        cardBg = 0xFF0D1E21.toInt(),
        divider = 0xFF1A3B40.toInt(),
    )

    private val terminalCrt = ThemePalette(
        bgTop = 0xFF030804.toInt(),
        bgBottom = 0xFF071209.toInt(),
        primaryText = 0xFF33FF66.toInt(),
        secondaryText = 0xFF1FA844.toInt(),
        accent = 0xFF33FF66.toInt(),
        accentAlt = 0xFF19993B.toInt(),
        cardBg = 0xFF0A1A0D.toInt(),
        divider = 0xFF174020.toInt(),
    )

    private val nordic = ThemePalette(
        bgTop = 0xFF242933.toInt(),
        bgBottom = 0xFF2E3440.toInt(),
        primaryText = 0xFFECEFF4.toInt(),
        secondaryText = 0xFFB8C3D4.toInt(),
        accent = 0xFF88C0D0.toInt(),
        accentAlt = 0xFFA3BE8C.toInt(),
        cardBg = 0xFF333A47.toInt(),
        divider = 0xFF4C566A.toInt(),
    )

    private val tokyoNight = ThemePalette(
        bgTop = 0xFF13141C.toInt(),
        bgBottom = 0xFF1A1B26.toInt(),
        primaryText = 0xFFC0CAF5.toInt(),
        secondaryText = 0xFF8893BD.toInt(),
        accent = 0xFFBB9AF7.toInt(),
        accentAlt = 0xFF7DCFFF.toInt(),
        cardBg = 0xFF222436.toInt(),
        divider = 0xFF3B4261.toInt(),
    )

    private val styles = ClockStyle.values()

    private const val NIGHT_BLACK = 0xFF000000.toInt()
    private const val DEEP_RED = 0xFF3B0A0A.toInt()
    private const val WARM_ORANGE = 0xFFC84B11.toInt()
    private const val PALE_GOLD = 0xFFF6C15C.toInt()

    private const val SOLAR_NIGHT_TOP = 0xFF050814.toInt()
    private const val SOLAR_NIGHT_MID = 0xFF0B1328.toInt()
    private const val SOLAR_NIGHT_BOT = 0xFF131F3A.toInt()

    private const val SOLAR_TWILIGHT_TOP = 0xFF131738.toInt()
    private const val SOLAR_TWILIGHT_MID = 0xFF3B2858.toInt()
    private const val SOLAR_TWILIGHT_BOT = 0xFF7A3E5E.toInt()

    private const val SOLAR_GOLDEN_TOP = 0xFF1F3568.toInt()
    private const val SOLAR_GOLDEN_MID = 0xFFC85C5C.toInt()
    private const val SOLAR_GOLDEN_BOT = 0xFFF6B05A.toInt()

    private const val SOLAR_DAY_TOP = 0xFF16529A.toInt()
    private const val SOLAR_DAY_MID = 0xFF3F88C5.toInt()
    private const val SOLAR_DAY_BOT = 0xFF8DC6E8.toInt()

    private const val SOLAR_NOON_TOP = 0xFF0F4C94.toInt()
    private const val SOLAR_NOON_MID = 0xFF2E7AC6.toInt()
    private const val SOLAR_NOON_BOT = 0xFF76BCE8.toInt()

    fun palette(skin: ClockSkin): ThemePalette = when (skin) {
        ClockSkin.OBSIDIAN -> obsidian
        ClockSkin.SYNTHWAVE -> synthwave
        ClockSkin.LINEN -> linen
        ClockSkin.PAPER -> paper
        ClockSkin.PRAIRIE -> prairie
        ClockSkin.LCARS -> lcars
        ClockSkin.NIGHT_RED -> nightRed
        ClockSkin.BRAUN_DARK -> braunDark
        ClockSkin.BRAUN_LIGHT -> braunLight
        ClockSkin.MCINTOSH -> mcintosh
        ClockSkin.NIXIE_AMBER -> nixieAmber
        ClockSkin.VFD_TEAL -> vfdTeal
        ClockSkin.TERMINAL_CRT -> terminalCrt
        ClockSkin.NORDIC -> nordic
        ClockSkin.TOKYO_NIGHT -> tokyoNight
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

    fun nextStyle(current: ClockStyle, delta: Int, enabled: List<ClockStyle>): ClockStyle {
        if (enabled.isEmpty()) return nextStyle(current, delta)
        val list = enabled.distinct()
        val count = list.size
        val idx = list.indexOf(current)
        if (idx >= 0) {
            val nextIdx = ((idx + delta) % count + count) % count
            return list[nextIdx]
        }
        if (delta == 0) return list.first()
        return if (delta > 0) {
            list.firstOrNull { it.ordinal > current.ordinal } ?: list.first()
        } else {
            list.lastOrNull { it.ordinal < current.ordinal } ?: list.last()
        }
    }

    fun needsSecondTicks(style: ClockStyle): Boolean = when (style) {
        ClockStyle.NIGHT_RED,
        ClockStyle.WORD_CLOCK,
        ClockStyle.EDITORIAL,
        ClockStyle.PHOTO_FRAME,
        ClockStyle.SOLAR_HORIZON,
        ClockStyle.USAGE_METERS,
        -> false
        else -> true
    }

    /**
     * Smooth, non-repeating normalized position in [-1f, 1f] x [-1f, 1f] for anti-burn-in
     * roaming of the NIGHT_RED clock across the screen. Uses coprime periods (137s X / 89s Y)
     * so the clock glides gently over the whole safe area without dwelling on the same pixels.
     */
    fun nightRedWanderPosition(elapsedMs: Long): Pair<Float, Float> {
        val tSec = elapsedMs.coerceAtLeast(0L) / 1000.0
        val x = sin(2.0 * PI * tSec / 137.0).toFloat().coerceIn(-1f, 1f)
        val y = sin(2.0 * PI * tSec / 89.0).toFloat().coerceIn(-1f, 1f)
        return x to y
    }

    /**
     * Pure-math 24h solar elevation approximation returning sin(altitude) in [-1f, 1f].
     * Positive values indicate daytime (above horizon), negative values indicate night.
     */
    fun solarElevation(hourOfDay: Int, minuteOfHour: Int, dayOfYear: Int, latDeg: Double): Float {
        val hour = hourOfDay.coerceIn(0, 23)
        val minute = minuteOfHour.coerceIn(0, 59)
        val day = dayOfYear.coerceIn(1, 366)
        val lat = latDeg.coerceIn(-90.0, 90.0)
        val declRad = Math.toRadians(23.44) * sin(2.0 * PI * (284 + day) / 365.0)
        val solarHours = hour + minute / 60.0
        val hourAngleRad = Math.toRadians((solarHours - 12.0) * 15.0)
        val latRad = Math.toRadians(lat)
        val sinElev = sin(latRad) * sin(declRad) + cos(latRad) * cos(declRad) * cos(hourAngleRad)
        return sinElev.toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Returns (topColor, midColor, bottomColor) opaque ARGB sky gradient for a solar elevation in [-1f, 1f].
     */
    fun solarSkyGradient(elevation: Float): Triple<Int, Int, Int> {
        val e = elevation.coerceIn(-1f, 1f)
        return when {
            e <= -0.35f -> Triple(SOLAR_NIGHT_TOP, SOLAR_NIGHT_MID, SOLAR_NIGHT_BOT)
            e <= -0.08f -> lerpTriple(
                SOLAR_NIGHT_TOP, SOLAR_NIGHT_MID, SOLAR_NIGHT_BOT,
                SOLAR_TWILIGHT_TOP, SOLAR_TWILIGHT_MID, SOLAR_TWILIGHT_BOT,
                (e + 0.35f) / 0.27f,
            )
            e <= 0.12f -> lerpTriple(
                SOLAR_TWILIGHT_TOP, SOLAR_TWILIGHT_MID, SOLAR_TWILIGHT_BOT,
                SOLAR_GOLDEN_TOP, SOLAR_GOLDEN_MID, SOLAR_GOLDEN_BOT,
                (e + 0.08f) / 0.20f,
            )
            e <= 0.45f -> lerpTriple(
                SOLAR_GOLDEN_TOP, SOLAR_GOLDEN_MID, SOLAR_GOLDEN_BOT,
                SOLAR_DAY_TOP, SOLAR_DAY_MID, SOLAR_DAY_BOT,
                (e - 0.12f) / 0.33f,
            )
            else -> lerpTriple(
                SOLAR_DAY_TOP, SOLAR_DAY_MID, SOLAR_DAY_BOT,
                SOLAR_NOON_TOP, SOLAR_NOON_MID, SOLAR_NOON_BOT,
                (e - 0.45f) / 0.55f,
            )
        }
    }

    private fun lerpTriple(
        top0: Int,
        mid0: Int,
        bot0: Int,
        top1: Int,
        mid1: Int,
        bot1: Int,
        fraction: Float,
    ): Triple<Int, Int, Int> = Triple(
        lerpColor(top0, top1, fraction),
        lerpColor(mid0, mid1, fraction),
        lerpColor(bot0, bot1, fraction),
    )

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

    /**
     * Dynamic ambient background gradient (topColor to bottomColor) driven by local hour and weather.
     * High contrast dark/rich tones so light clock typography stays crisp across all hours.
     */
    fun dynamicBackground(hour24: Int, iconKind: String): Pair<Int, Int> {
        val kind = iconKind.uppercase()
        val isStorm = kind.contains("STORM") || kind.contains("THUNDER")
        val isRain = !isStorm && (kind.contains("RAIN") || kind.contains("DRIZZLE") || kind.contains("SHOWER"))
        val isSnow = kind.contains("SNOW") || kind.contains("SLEET")
        val isCloudy = kind.contains("CLOUD") || kind.contains("FOG") || kind.contains("OVERCAST")

        return when (hour24) {
            in 6..8 -> when { // Dawn
                isStorm -> 0xFF0D1321.toInt() to 0xFF3E1F47.toInt()
                isRain -> 0xFF1B263B.toInt() to 0xFF4A5568.toInt()
                isSnow -> 0xFF28384D.toInt() to 0xFF5A6B7C.toInt()
                isCloudy -> 0xFF2B2D42.toInt() to 0xFF8D5B7A.toInt()
                else -> 0xFF2D1B4E.toInt() to 0xFFC05621.toInt()
            }
            in 9..17 -> when { // Day
                isStorm -> 0xFF0F172A.toInt() to 0xFF312E81.toInt()
                isRain -> 0xFF16222A.toInt() to 0xFF2C4257.toInt()
                isSnow -> 0xFF1E3A5F.toInt() to 0xFF4A6FA5.toInt()
                isCloudy -> 0xFF1E3A5F.toInt() to 0xFF335C81.toInt()
                else -> 0xFF0369A1.toInt() to 0xFF0C4A6E.toInt()
            }
            in 18..20 -> when { // Sunset
                isStorm -> 0xFF090D16.toInt() to 0xFF3B1D36.toInt()
                isRain -> 0xFF141E30.toInt() to 0xFF3D344C.toInt()
                isSnow -> 0xFF23304A.toInt() to 0xFF5A5270.toInt()
                isCloudy -> 0xFF281C36.toInt() to 0xFF8B475D.toInt()
                else -> 0xFF3C1642.toInt() to 0xFFB84A14.toInt()
            }
            else -> when { // Night (21..5)
                isStorm -> 0xFF03050A.toInt() to 0xFF241335.toInt()
                isRain -> 0xFF04070D.toInt() to 0xFF162436.toInt()
                isSnow -> 0xFF0F1B2D.toInt() to 0xFF2A3F5F.toInt()
                isCloudy -> 0xFF070B14.toInt() to 0xFF1C2536.toInt()
                else -> 0xFF050816.toInt() to 0xFF17183B.toInt()
            }
        }
    }
}
