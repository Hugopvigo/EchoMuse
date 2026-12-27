package io.echomuse.app.ui.clocks

import io.echomuse.app.ui.panels.CardButton
import io.echomuse.app.ui.panels.DisplayCard
import io.echomuse.app.ui.panels.LastCardStore
import org.junit.After
import org.junit.Assert.assertEquals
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
        ClockSkin.values().forEach { skin ->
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
    fun nextStyleWrapsForwardAndBackwardAcrossAllEightStyles() {
        val all = ClockStyle.values()
        assertEquals(8, all.size)
        assertEquals(
            listOf(
                ClockStyle.MUSE_HUB,
                ClockStyle.DASHBOARD,
                ClockStyle.OVERLAP,
                ClockStyle.FLIP,
                ClockStyle.ANALOG,
                ClockStyle.LCARS_PRO,
                ClockStyle.NIGHT_RED,
                ClockStyle.USAGE_METERS,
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

        assertEquals(ClockStyle.USAGE_METERS, ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, -1))
        assertEquals(ClockStyle.MUSE_HUB, ClockThemeEngine.nextStyle(ClockStyle.USAGE_METERS, 1))
        assertEquals(ClockStyle.NIGHT_RED, ClockThemeEngine.nextStyle(ClockStyle.MUSE_HUB, -(all.size + 2)))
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
