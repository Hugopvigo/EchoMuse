package io.echomuse.app.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs

/**
 * Generates crisp, zero-network branded square cover art (256x256 RGB_565, 1-entry cache)
 * for internet radio stations so both NowPlayingView and the inline mini-player display
 * legible station covers from across the room.
 */
object RadioStationArtwork {
    private const val SIZE_PX = 256

    private var cachedKey: String = ""
    private var cachedBitmap: Bitmap? = null

    private data class BrandStyle(val topColor: Int, val bottomColor: Int, val monogram: String)

    @Synchronized
    fun forStation(stationName: String): Bitmap {
        val clean = stationName.trim().ifEmpty { "Radio" }
        val key = clean.lowercase(Locale.ROOT)
        val existing = cachedBitmap
        if (key == cachedKey && existing != null && !existing.isRecycled) {
            return existing
        }
        val style = resolveBrand(clean)
        val bmp = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                SIZE_PX.toFloat(),
                SIZE_PX.toFloat(),
                style.topColor,
                style.bottomColor,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, SIZE_PX.toFloat(), SIZE_PX.toFloat(), bgPaint)

        // Subtle decorative radio waves
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = 0x26FFFFFF
            strokeWidth = 4f
        }
        canvas.drawCircle(SIZE_PX * 0.85f, SIZE_PX * 0.18f, SIZE_PX * 0.22f, ringPaint)
        canvas.drawCircle(SIZE_PX * 0.85f, SIZE_PX * 0.18f, SIZE_PX * 0.36f, ringPaint)

        // Big legible monogram centered
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = when {
                style.monogram.length <= 3 -> 78f
                style.monogram.length <= 5 -> 58f
                else -> 44f
            }
        }
        val monoY = SIZE_PX * 0.50f - (monoPaint.ascent() + monoPaint.descent()) * 0.5f
        canvas.drawText(style.monogram, SIZE_PX * 0.5f, monoY, monoPaint)

        // Station subtitle / LIVE FM kicker
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = 20f
            letterSpacing = 0.08f
        }
        canvas.drawText("● LIVE RADIO", SIZE_PX * 0.5f, SIZE_PX * 0.82f, subPaint)

        cachedKey = key
        cachedBitmap = bmp
        return bmp
    }

    private fun resolveBrand(name: String): BrandStyle {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            "radio 3" in lower -> BrandStyle(0xFFBE185D.toInt(), 0xFF4C1D95.toInt(), "RNE 3")
            "clásica" in lower || "clasica" in lower -> BrandStyle(0xFF1E3A8A.toInt(), 0xFF312E81.toInt(), "RNE C")
            "rne" in lower -> BrandStyle(0xFFDC2626.toInt(), 0xFF7F1D1D.toInt(), "RNE")
            "ser" in lower -> BrandStyle(0xFF1D4ED8.toInt(), 0xFF0F172A.toInt(), "SER")
            "cope" in lower -> BrandStyle(0xFF0284C7.toInt(), 0xFF0C4A6E.toInt(), "COPE")
            "onda cero" in lower -> BrandStyle(0xFF15803D.toInt(), 0xFF064E3B.toInt(), "OC")
            "rac1" in lower -> BrandStyle(0xFFEA580C.toInt(), 0xFF7C2D12.toInt(), "RAC1")
            "marca" in lower -> BrandStyle(0xFFDC2626.toInt(), 0xFF111827.toInt(), "MARCA")
            "los40 classic" in lower -> BrandStyle(0xFFD97706.toInt(), 0xFF78350F.toInt(), "40 CL")
            "los40 urban" in lower -> BrandStyle(0xFF7C3AED.toInt(), 0xFF1E1B4B.toInt(), "40 UR")
            "los40 dance" in lower -> BrandStyle(0xFF0891B2.toInt(), 0xFF164E63.toInt(), "40 DN")
            "los40" in lower -> BrandStyle(0xFFE11D48.toInt(), 0xFF7C3AED.toInt(), "LOS40")
            "cadena 100" in lower -> BrandStyle(0xFF0369A1.toInt(), 0xFF1E3A8A.toInt(), "C100")
            "dial" in lower -> BrandStyle(0xFF0D9488.toInt(), 0xFF134E4A.toInt(), "DIAL")
            "europa" in lower -> BrandStyle(0xFF2563EB.toInt(), 0xFF1E1B4B.toInt(), "EU FM")
            "rock fm" in lower -> BrandStyle(0xFFB91C1C.toInt(), 0xFF18181B.toInt(), "ROCK")
            "kiss" in lower -> BrandStyle(0xFFDB2777.toInt(), 0xFF500724.toInt(), "KISS")
            "megastar" in lower -> BrandStyle(0xFF9333EA.toInt(), 0xFF3B0764.toInt(), "MEGA")
            "somafm" in lower -> BrandStyle(0xFF0F766E.toInt(), 0xFF111827.toInt(), "SOMA")
            "lofi" in lower -> BrandStyle(0xFF6D28D9.toInt(), 0xFF1E1B4B.toInt(), "LOFI")
            "jazz" in lower -> BrandStyle(0xFFB45309.toInt(), 0xFF292524.toInt(), "JAZZ")
            "fip" in lower -> BrandStyle(0xFFEC4899.toInt(), 0xFF831843.toInt(), "FIP")
            "classic fm" in lower -> BrandStyle(0xFF4338CA.toInt(), 0xFF1E1B4B.toInt(), "CL FM")
            else -> {
                val palettes = arrayOf(
                    0xFF0F766E.toInt() to 0xFF134E4A.toInt(),
                    0xFF1D4ED8.toInt() to 0xFF1E3A8A.toInt(),
                    0xFF7C3AED.toInt() to 0xFF4C1D95.toInt(),
                    0xFFBE123C.toInt() to 0xFF881337.toInt(),
                    0xFFB45309.toInt() to 0xFF78350F.toInt(),
                )
                val (c1, c2) = palettes[abs(lower.hashCode()) % palettes.size]
                val words = name.split(' ').filter { it.isNotBlank() }
                val mono = when {
                    words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase(Locale.ROOT)
                    else -> name.take(4).uppercase(Locale.ROOT)
                }
                BrandStyle(c1, c2, mono)
            }
        }
    }
}
