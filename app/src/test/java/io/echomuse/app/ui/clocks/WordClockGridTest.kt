package io.echomuse.app.ui.clocks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordClockGridTest {

    @Test
    fun matricesHaveExact11x10Dimensions() {
        assertEquals(WordClockGrid.ROWS, WordClockGrid.SPANISH_ROWS.size)
        assertEquals(WordClockGrid.ROWS, WordClockGrid.ENGLISH_ROWS.size)
        for (r in 0 until WordClockGrid.ROWS) {
            assertEquals("ES row $r length", WordClockGrid.COLS, WordClockGrid.SPANISH_ROWS[r].length)
            assertEquals("EN row $r length", WordClockGrid.COLS, WordClockGrid.ENGLISH_ROWS[r].length)
        }
        val es = WordClockGrid.compute(12, 0, isSpanish = true)
        val en = WordClockGrid.compute(12, 0, isSpanish = false)
        assertEquals(110, es.litMask.size)
        assertEquals(110, en.litMask.size)
    }

    @Test
    fun spanishSingularAndPluralHoursAndAllTwelveBuckets() {
        // Singular "ES LA UNA"
        assertEquals("ES LA UNA EN PUNTO", litPhrase(WordClockGrid.compute(1, 0, isSpanish = true)))
        assertEquals("ES LA UNA EN PUNTO", litPhrase(WordClockGrid.compute(13, 0, isSpanish = true)))

        // Plural "SON LAS ..."
        assertEquals("SON LAS DOS EN PUNTO", litPhrase(WordClockGrid.compute(2, 0, isSpanish = true)))
        assertEquals("SON LAS DOCE EN PUNTO", litPhrase(WordClockGrid.compute(0, 0, isSpanish = true)))
        assertEquals("SON LAS DOCE EN PUNTO", litPhrase(WordClockGrid.compute(12, 0, isSpanish = true)))

        // All 12 5-minute buckets around 3:xx -> 4:xx
        assertEquals("SON LAS TRES EN PUNTO", litPhrase(WordClockGrid.compute(3, 0, isSpanish = true)))
        assertEquals("SON LAS TRES Y CINCO", litPhrase(WordClockGrid.compute(3, 5, isSpanish = true)))
        assertEquals("SON LAS TRES Y DIEZ", litPhrase(WordClockGrid.compute(3, 10, isSpanish = true)))
        assertEquals("SON LAS TRES Y CUARTO", litPhrase(WordClockGrid.compute(3, 15, isSpanish = true)))
        assertEquals("SON LAS TRES Y VEINTE", litPhrase(WordClockGrid.compute(3, 20, isSpanish = true)))
        assertEquals("SON LAS TRES Y VEINTICINCO", litPhrase(WordClockGrid.compute(3, 25, isSpanish = true)))
        assertEquals("SON LAS TRES Y MEDIA", litPhrase(WordClockGrid.compute(3, 30, isSpanish = true)))
        assertEquals("SON LAS CUATRO MENOS VEINTICINCO", litPhrase(WordClockGrid.compute(3, 35, isSpanish = true)))
        assertEquals("SON LAS CUATRO MENOS VEINTE", litPhrase(WordClockGrid.compute(3, 40, isSpanish = true)))
        assertEquals("SON LAS CUATRO MENOS CUARTO", litPhrase(WordClockGrid.compute(3, 45, isSpanish = true)))
        assertEquals("SON LAS CUATRO MENOS DIEZ", litPhrase(WordClockGrid.compute(3, 50, isSpanish = true)))
        assertEquals("SON LAS CUATRO MENOS CINCO", litPhrase(WordClockGrid.compute(3, 55, isSpanish = true)))

        // Advancing into 1 o'clock must switch to singular "ES LA UNA"
        assertEquals("ES LA UNA MENOS VEINTICINCO", litPhrase(WordClockGrid.compute(0, 35, isSpanish = true)))
        assertEquals("ES LA UNA MENOS VEINTE", litPhrase(WordClockGrid.compute(12, 40, isSpanish = true)))
        assertEquals("ES LA UNA MENOS CINCO", litPhrase(WordClockGrid.compute(12, 55, isSpanish = true)))

        // Midnight wrap 23:45 -> SON LAS DOCE MENOS CUARTO
        assertEquals("SON LAS DOCE MENOS CUARTO", litPhrase(WordClockGrid.compute(23, 45, isSpanish = true)))
    }

    @Test
    fun spanishAllTwelveHoursRenderedCleanly() {
        val expectedHours = mapOf(
            1 to "ES LA UNA EN PUNTO",
            2 to "SON LAS DOS EN PUNTO",
            3 to "SON LAS TRES EN PUNTO",
            4 to "SON LAS CUATRO EN PUNTO",
            5 to "SON LAS CINCO EN PUNTO",
            6 to "SON LAS SEIS EN PUNTO",
            7 to "SON LAS SIETE EN PUNTO",
            8 to "SON LAS OCHO EN PUNTO",
            9 to "SON LAS NUEVE EN PUNTO",
            10 to "SON LAS DIEZ EN PUNTO",
            11 to "SON LAS ONCE EN PUNTO",
            12 to "SON LAS DOCE EN PUNTO",
        )
        for ((hour, expected) in expectedHours) {
            assertEquals("ES hour $hour", expected, litPhrase(WordClockGrid.compute(hour, 0, isSpanish = true)))
        }
    }

    @Test
    fun englishAllTwelveBucketsAndHours() {
        assertEquals("IT IS ONE OCLOCK", litPhrase(WordClockGrid.compute(1, 0, isSpanish = false)))
        assertEquals("IT IS ONE OCLOCK", litPhrase(WordClockGrid.compute(13, 0, isSpanish = false)))
        assertEquals("IT IS TWELVE OCLOCK", litPhrase(WordClockGrid.compute(0, 0, isSpanish = false)))
        assertEquals("IT IS FIVE PAST THREE", litPhrase(WordClockGrid.compute(3, 5, isSpanish = false)))
        assertEquals("IT IS TEN PAST THREE", litPhrase(WordClockGrid.compute(3, 10, isSpanish = false)))
        assertEquals("IT IS QUARTER PAST THREE", litPhrase(WordClockGrid.compute(3, 15, isSpanish = false)))
        assertEquals("IT IS TWENTY PAST THREE", litPhrase(WordClockGrid.compute(3, 20, isSpanish = false)))
        assertEquals("IT IS TWENTY FIVE PAST THREE", litPhrase(WordClockGrid.compute(3, 25, isSpanish = false)))
        assertEquals("IT IS HALF PAST THREE", litPhrase(WordClockGrid.compute(3, 30, isSpanish = false)))
        assertEquals("IT IS TWENTY FIVE TO FOUR", litPhrase(WordClockGrid.compute(3, 35, isSpanish = false)))
        assertEquals("IT IS TWENTY TO FOUR", litPhrase(WordClockGrid.compute(3, 40, isSpanish = false)))
        assertEquals("IT IS QUARTER TO FOUR", litPhrase(WordClockGrid.compute(3, 45, isSpanish = false)))
        assertEquals("IT IS TEN TO FOUR", litPhrase(WordClockGrid.compute(3, 50, isSpanish = false)))
        assertEquals("IT IS FIVE TO FOUR", litPhrase(WordClockGrid.compute(3, 55, isSpanish = false)))
        assertEquals("IT IS QUARTER TO TWELVE", litPhrase(WordClockGrid.compute(23, 45, isSpanish = false)))
        assertEquals("IT IS TWENTY TO ONE", litPhrase(WordClockGrid.compute(12, 40, isSpanish = false)))
    }

    @Test
    fun cornerDotsCycleZeroThroughFourForBothLanguages() {
        for (m in 0 until 60) {
            val es = WordClockGrid.compute(9, m, isSpanish = true)
            val en = WordClockGrid.compute(9, m, isSpanish = false)
            assertEquals("ES cornerDots for min=$m", m % 5, es.cornerDots)
            assertEquals("EN cornerDots for min=$m", m % 5, en.cornerDots)
            assertTrue(es.cornerDots in 0..4)
            assertTrue(en.cornerDots in 0..4)
        }
    }

    /**
     * Reconstructs the space-separated lit words in reading order (row-by-row, left-to-right).
     * Adjacent lit words on the same row without an unlit gap (e.g., MENOS+CUARTO or TWENTY+FIVE)
     * are separated only when there is an unlit cell or row break; for tests we normalize known
     * adjacent pairs cleanly or assert exact lit substrings.
     */
    private fun litPhrase(result: WordClockGrid.WordClockResult): String {
        val sb = StringBuilder()
        var inWord = false
        for (r in 0 until WordClockGrid.ROWS) {
            val row = result.rows[r]
            if (inWord) {
                sb.append(' ')
                inWord = false
            }
            for (c in 0 until WordClockGrid.COLS) {
                if (result.litMask[r * WordClockGrid.COLS + c]) {
                    sb.append(row[c])
                    inWord = true
                } else if (inWord) {
                    sb.append(' ')
                    inWord = false
                }
            }
        }
        return sb.toString()
            .trim()
            .replace("MENOSCUARTO", "MENOS CUARTO")
            .replace("ENPUNTO", "EN PUNTO")
            .replace("TWENTYFIVE", "TWENTY FIVE")
    }
}
