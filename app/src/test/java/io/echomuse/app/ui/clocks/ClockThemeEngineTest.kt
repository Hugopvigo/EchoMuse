package io.echomuse.app.ui.clocks

import io.echomuse.app.ui.panels.CardButton
import io.echomuse.app.ui.panels.DisplayCard
import io.echomuse.app.ui.panels.LastCardStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockThemeEngineTest {

    @After
    fun tearDown() {
        LastCardStore.clear()
    }

    @Test
    fun allSkinsHaveOpaqueReadablePalettes() {
        val skins = ClockSkin.values()
        assertEquals(15, skins.size)
        assertEquals(
            listOf(
                ClockSkin.OBSIDIAN,
                ClockSkin.SYNTHWAVE,
                ClockSkin.LINEN,
                ClockSkin.PAPER,
                ClockSkin.PRAIRIE,
                ClockSkin.LCARS,
                ClockSkin.NIGHT_RED,
                ClockSkin.BRAUN_DARK,
                ClockSkin.BRAUN_LIGHT,
                ClockSkin.MCINTOSH,
                ClockSkin.NIXIE_AMBER,
                ClockSkin.VFD_TEAL,
                ClockSkin.TERMINAL_CRT,
                ClockSkin.NORDIC,
                ClockSkin.TOKYO_NIGHT,
            ),
            skins.toList(),
        )
        skins.forEach { skin ->
            val p = ClockThemeEngine.palette(skin)
            assertEquals("bgTop opaque for $skin", 0xFF, (p.bgTop ushr 24) and 0xFF)
            assertEquals("bgBottom opaque for $skin", 0xFF, (p.bgBottom ushr 24) and 0xFF)
            assertEquals("primaryText opaque for $skin", 0xFF, (p.primaryText ushr 24) and 0xFF)
            assertNotEquals("primaryText differs from bgTop for $skin", p.bgTop, p.primaryText)

            val contrast = contrastRatio(p.primaryText, p.bgTop)
            assertTrue("readable contrast ($contrast) for $skin", contrast >= 2.0)
        }

        val night = ClockThemeEngine.palette(ClockSkin.NIGHT_RED)
        assertEquals(0xFF000000.toInt(), night.bgTop)
        assertEquals(0xFF000000.toInt(), night.bgBottom)
        assertEquals(0xFFCC1100.toInt(), night.primaryText)
    }

    @Test
    fun sunriseBackgroundInterpolatesBoundaries() {
        val (top0, bottom0) = ClockThemeEngine.sunriseBackground(0f)
        assertEquals(0xFF000000.toInt(), top0)
        assertEquals(0xFF000000.toInt(), bottom0)

        val (topMid, bottomMid) = ClockThemeEngine.sunriseBackground(0.5f)
        assertNotEquals(top0, topMid)
        assertNotEquals(bottom0, bottomMid)
        val midRed = (bottomMid ushr 16) and 0xFF
        val midGreen = (bottomMid ushr 8) and 0xFF
        assertTrue("mid sunrise has strong red ($midRed)", midRed > 100)
        assertTrue("mid sunrise warmer than pure black ($midGreen)", midGreen > 20)

        val (top1, bottom1) = ClockThemeEngine.sunriseBackground(1f)
        assertEquals(0xFFF6C15C.toInt(), bottom1)
        assertTrue("top reaches warm gold tone at 1f", ((top1 ushr 16) and 0xFF) > 200)

        // Clamping outside 0f..1f
        assertEquals(ClockThemeEngine.sunriseBackground(0f), ClockThemeEngine.sunriseBackground(-2f))
        assertEquals(ClockThemeEngine.sunriseBackground(1f), ClockThemeEngine.sunriseBackground(5f))
    }

    @Test
    fun nextStyleWrapsForwardAndBackwardAcrossAllEighteenStyles() {
        val all = ClockStyle.values()
        assertEquals(18, all.size)
        assertEquals(
            listOf(
                ClockStyle.MUSE_HUB,
                ClockStyle.MUSE_DOCK,
                ClockStyle.DASHBOARD,
                ClockStyle.OVERLAP,
                ClockStyle.FLIP,
                ClockStyle.ANALOG,
                ClockStyle.LCARS_PRO,
                ClockStyle.NIGHT_RED,
                ClockStyle.USAGE_METERS,
                ClockStyle.VU_METER,
                ClockStyle.NIXIE,
                ClockStyle.SPLIT_FLAP,
                ClockStyle.SOLAR_HORIZON,
                ClockStyle.WORD_CLOCK,
                ClockStyle.PIXEL_MATRIX,
                ClockStyle.EDITORIAL,
                ClockStyle.PHOTO_FRAME,
                ClockStyle.MUSE_STAGE,
            ),
            all.toList(),
        )

        // Stepping forward wraps cleanly from every entry
        for (i in all.indices) {
            val expectedNext = all[(i + 1) % all.size]
            val expectedPrev = all[(i - 1 + all.size) % all.size]
            assertEquals("next after ${all[i]}", expectedNext, ClockThemeEngine.nextStyle(all[i], 1))
            assertEquals("prev before ${all[i]}", expectedPrev, ClockThemeEngine.nextStyle(all[i], -1))
            assertEquals("full forward cycle for ${all[i]}", all[i], ClockThemeEngine.nextStyle(all[i], all.size))
            assertEquals("full backward cycle for ${all[i]}", all[i], ClockThemeEngine.nextStyle(all[i], -all.size))
        }

        assertEquals(ClockStyle.MUSE_STAGE, ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, -1))
        assertEquals(ClockStyle.MUSE_HUB, ClockThemeEngine.nextStyle(ClockStyle.MUSE_STAGE, 1))
        assertEquals(ClockStyle.PHOTO_FRAME, ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, -(all.size + 2)))
    }

    @Test
    fun nextStyleWithEnabledFilterStepsAndFallsBack() {
        // Empty enabled list falls back to all styles
        assertEquals(
            ClockStyle.MUSE_DOCK,
            ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, 1, emptyList()),
        )
        assertEquals(
            ClockStyle.MUSE_STAGE,
            ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, -1, emptyList()),
        )

        val subset = listOf(ClockStyle.DASHBOARD, ClockStyle.NIXIE, ClockStyle.EDITORIAL)
        assertEquals(ClockStyle.NIXIE, ClockThemeEngine.nextStyle(ClockStyle.DASHBOARD, 1, subset))
        assertEquals(ClockStyle.EDITORIAL, ClockThemeEngine.nextStyle(ClockStyle.DASHBOARD, -1, subset))
        assertEquals(ClockStyle.DASHBOARD, ClockThemeEngine.nextStyle(ClockStyle.EDITORIAL, 1, subset))
        // Current style not in enabled list moves cleanly into the enabled subset
        assertEquals(ClockStyle.NIXIE, ClockThemeEngine.nextStyle(ClockStyle.ANALOG, 1, subset))
        assertEquals(ClockStyle.DASHBOARD, ClockThemeEngine.nextStyle(ClockStyle.ANALOG, -1, subset))
    }

    @Test
    fun needsSecondTicksDistinguishesMinuteOnlyStyles() {
        val minuteOnly = setOf(
            ClockStyle.NIGHT_RED,
            ClockStyle.WORD_CLOCK,
            ClockStyle.EDITORIAL,
            ClockStyle.PHOTO_FRAME,
            ClockStyle.SOLAR_HORIZON,
            ClockStyle.USAGE_METERS,
        )
        ClockStyle.values().forEach { style ->
            if (style in minuteOnly) {
                assertFalse("expected no second ticks for $style", ClockThemeEngine.needsSecondTicks(style))
            } else {
                assertTrue("expected second ticks for $style", ClockThemeEngine.needsSecondTicks(style))
            }
        }
    }

    @Test
    fun solarElevationAndSkyGradientProducePlausibleDayNightCycle() {
        val noonEquinox = ClockThemeEngine.solarElevation(12, 0, dayOfYear = 80, latDeg = 0.0)
        val midnightEquinox = ClockThemeEngine.solarElevation(0, 0, dayOfYear = 80, latDeg = 0.0)
        val dawnEquinox = ClockThemeEngine.solarElevation(6, 0, dayOfYear = 80, latDeg = 0.0)
        assertTrue("noon elevation high ($noonEquinox)", noonEquinox > 0.9f)
        assertTrue("midnight elevation low ($midnightEquinox)", midnightEquinox < -0.9f)
        assertTrue("dawn near horizon ($dawnEquinox)", dawnEquinox in -0.1f..0.1f)

        val vigoSummerNoon = ClockThemeEngine.solarElevation(12, 0, dayOfYear = 172, latDeg = 42.24)
        val vigoWinterNoon = ClockThemeEngine.solarElevation(12, 0, dayOfYear = 355, latDeg = 42.24)
        assertTrue("summer noon higher than winter noon", vigoSummerNoon > vigoWinterNoon)

        val nightGrad = ClockThemeEngine.solarSkyGradient(-0.8f)
        val goldenGrad = ClockThemeEngine.solarSkyGradient(0.05f)
        val noonGrad = ClockThemeEngine.solarSkyGradient(0.9f)
        for (grad in listOf(nightGrad, goldenGrad, noonGrad)) {
            assertEquals(0xFF, (grad.first ushr 24) and 0xFF)
            assertEquals(0xFF, (grad.second ushr 24) and 0xFF)
            assertEquals(0xFF, (grad.third ushr 24) and 0xFF)
        }
        assertNotEquals(nightGrad, goldenGrad)
        assertNotEquals(goldenGrad, noonGrad)
        // Clamping outside -1f..1f
        assertEquals(ClockThemeEngine.solarSkyGradient(-1f), ClockThemeEngine.solarSkyGradient(-5f))
        assertEquals(ClockThemeEngine.solarSkyGradient(1f), ClockThemeEngine.solarSkyGradient(5f))
    }

    @Test
    fun nightRedWanderPositionRoamsAcrossAllQuadrantsWithinBounds() {
        var sawPosPos = false
        var sawPosNeg = false
        var sawNegPos = false
        var sawNegNeg = false
        for (sec in 0..300 step 5) {
            val (x, y) = ClockThemeEngine.nightRedWanderPosition(sec * 1_000L)
            assertTrue("x in [-1, 1] at ${sec}s: $x", x in -1f..1f)
            assertTrue("y in [-1, 1] at ${sec}s: $y", y in -1f..1f)
            if (x > 0.25f && y > 0.25f) sawPosPos = true
            if (x > 0.25f && y < -0.25f) sawPosNeg = true
            if (x < -0.25f && y > 0.25f) sawNegPos = true
            if (x < -0.25f && y < -0.25f) sawNegNeg = true
        }
        assertTrue("reaches (+,+) quadrant", sawPosPos)
        assertTrue("reaches (+,-) quadrant", sawPosNeg)
        assertTrue("reaches (-,+) quadrant", sawNegPos)
        assertTrue("reaches (-,-) quadrant", sawNegNeg)
        assertEquals(0f to 0f, ClockThemeEngine.nightRedWanderPosition(-1_000L))
    }

    @Test
    fun forecastDayAndStandbyClockDataDefaultsAreBackwardCompatible() {
        val day = ForecastDayUi(
            label = "lun",
            iconKind = "RAIN",
            maxTemp = 14,
            minTemp = 7,
            precipProb = 60,
        )
        assertEquals("lun", day.label)
        assertEquals("RAIN", day.iconKind)
        assertEquals(14, day.maxTemp)
        assertEquals(7, day.minTemp)
        assertEquals(60, day.precipProb)

        val legacy = StandbyClockData(timeText = "09:41", secondsText = "12", dateText = "dom, 27 dic")
        assertNull(legacy.currentTempInt)
        assertEquals("PARTLY_CLOUDY", legacy.currentIconKind)
        assertEquals("", legacy.todayMaxMin)
        assertTrue(legacy.forecastDays.isEmpty())
        assertNull(legacy.avatarBitmap)
        assertEquals("", legacy.nowPlayingLine)
        assertEquals(false, legacy.nowPlayingActive)
    }

    @Test
    fun lastCardStoreRespectsTtlAndClear() {
        assertNull(LastCardStore.current(nowElapsedMs = 1_000L))

        val card = DisplayCard(
            id = "c1",
            title = "Resumen",
            text = "Todo listo",
            buttons = listOf(CardButton("ok", "OK")),
            expiresAtElapsedMs = 10_000L,
        )
        LastCardStore.keep(card)

        val active = LastCardStore.current(nowElapsedMs = 9_999L)
        assertNotNull(active)
        assertEquals("c1", active?.id)

        // Expired at boundary
        assertNull(LastCardStore.current(nowElapsedMs = 10_000L))
        // Once expired it stays cleared
        assertNull(LastCardStore.current(nowElapsedMs = 1_000L))

        // Manual clear
        LastCardStore.keep(card.copy(id = "c2", expiresAtElapsedMs = 50_000L))
        assertEquals("c2", LastCardStore.current(nowElapsedMs = 1_000L)?.id)
        LastCardStore.clear()
        assertNull(LastCardStore.current(nowElapsedMs = 1_000L))
    }

    @Test
    fun dynamicBackgroundCoversAllDayPartsAndWeatherKinds() {
        val hours = listOf(7, 13, 19, 23)
        val kinds = listOf("CLEAR", "CLOUDY", "RAIN", "SNOW", "STORM")
        for (h in hours) {
            val clear = ClockThemeEngine.dynamicBackground(h, "CLEAR")
            for (k in kinds) {
                val pair = ClockThemeEngine.dynamicBackground(h, k)
                assertEquals(0xFF, (pair.first ushr 24) and 0xFF)
                assertEquals(0xFF, (pair.second ushr 24) and 0xFF)
                assertNotEquals("top/bottom gradient for h=$h k=$k", pair.first, pair.second)
                if (k != "CLEAR") {
                    assertNotEquals("weather $k differs from clear at h=$h", clear, pair)
                }
            }
        }
    }

    private fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val light = maxOf(l1, l2)
        val dark = minOf(l1, l2)
        return (light + 0.05) / (dark + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = channel((color ushr 16) and 0xFF)
        val g = channel((color ushr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
