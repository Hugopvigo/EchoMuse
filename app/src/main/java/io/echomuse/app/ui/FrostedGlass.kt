package io.echomuse.app.ui

import android.graphics.Bitmap
import android.graphics.Outline
import android.os.SystemClock
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * Ultra-lightweight frosted glass backdrop for 1 GB RAM Android 11 devices.
 *
 * Captures a tiny 96px-wide snapshot of the underlying scene, crops each registered card's
 * rectangle, downscales it 3x, and lets Android's hardware bilinear [ImageView.ScaleType.FIT_XY]
 * upscale it smoothly behind a translucent tint overlay (< 50 KB RAM, 0% idle CPU).
 */
class FrostedGlassController(
    private val sceneView: () -> View?,
    private val snapshotProvider: (width: Int, height: Int) -> Bitmap?,
    private val lookKeyProvider: () -> Any? = { null },
) {
    data class GlassBox(val left: Int, val top: Int, val width: Int, val height: Int)

    private data class Entry(
        val host: FrameLayout,
        val image: ImageView,
        var wasShown: Boolean = false,
        var lastKey: Any? = null,
    )

    private val entries = ArrayList<Entry>()
    private var lastRefreshMs = 0L

    fun attach(card: FrameLayout, radiusPx: Float, tintColor: Int): FrameLayout {
        card.clipToOutline = true
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        val image = ImageView(card.context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
        }
        val tint = View(card.context).apply {
            setBackgroundColor(tintColor)
        }
        card.addView(image, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        card.addView(tint, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        entries += Entry(card, image)
        return card
    }

    fun refresh(force: Boolean = false) {
        val scene = sceneView() ?: return
        if (scene.width <= 0 || scene.height <= 0 || !scene.isShown) return
        val now = SystemClock.uptimeMillis()
        val shown = entries.filter { it.host.isShown && it.host.width > 0 && it.host.height > 0 }
        val appeared = shown.filter { !it.wasShown }
        entries.forEach { it.wasShown = it in shown }
        appeared.forEach { it.lastKey = null }
        if (!force && appeared.isEmpty() && now - lastRefreshMs < REFRESH_MIN_INTERVAL_MS) return
        if (shown.isEmpty()) return
        lastRefreshMs = now

        val sw = SNAPSHOT_WIDTH
        val sh = (sw * scene.height / scene.width).coerceAtLeast(2)
        val look = lookKeyProvider()
        val origin = IntArray(2).also { scene.getLocationOnScreen(it) }
        val at = IntArray(2)
        var small: Bitmap? = null

        try {
            for (e in shown) {
                e.host.getLocationOnScreen(at)
                val box = computeGlassBox(
                    relX = (at[0] - origin[0]).toFloat(),
                    relY = (at[1] - origin[1]).toFloat(),
                    cardW = e.host.width.toFloat(),
                    cardH = e.host.height.toFloat(),
                    sceneW = scene.width,
                    sceneH = scene.height,
                    snapW = sw,
                    snapH = sh,
                ) ?: continue
                val key = look?.let { it to box }
                if (key != null && key == e.lastKey && e.image.drawable != null) continue
                val snap = small ?: snapshotProvider(sw, sh)?.also { small = it } ?: return
                val part = Bitmap.createBitmap(snap, box.left, box.top, box.width, box.height)
                val blurred = Bitmap.createScaledBitmap(
                    part,
                    (box.width / 3).coerceAtLeast(2),
                    (box.height / 3).coerceAtLeast(2),
                    true,
                )
                e.image.setImageBitmap(blurred)
                if (part !== snap) part.recycle()
                e.lastKey = key
            }
        } finally {
            small?.recycle()
        }
    }

    companion object {
        private const val SNAPSHOT_WIDTH = 96
        private const val REFRESH_MIN_INTERVAL_MS = 250L

        internal fun computeGlassBox(
            relX: Float,
            relY: Float,
            cardW: Float,
            cardH: Float,
            sceneW: Int,
            sceneH: Int,
            snapW: Int,
            snapH: Int,
        ): GlassBox? {
            if (sceneW <= 0 || sceneH <= 0 || snapW < 2 || snapH < 2 || cardW <= 0f || cardH <= 0f) return null
            val sx = snapW.toFloat() / sceneW.toFloat()
            val sy = snapH.toFloat() / sceneH.toFloat()
            val left = (relX * sx).toInt().coerceIn(0, snapW - 1)
            val top = (relY * sy).toInt().coerceIn(0, snapH - 1)
            val right = ((relX + cardW) * sx).toInt().coerceIn(left + 1, snapW)
            val bottom = ((relY + cardH) * sy).toInt().coerceIn(top + 1, snapH)
            return GlassBox(left, top, right - left, bottom - top)
        }
    }
}
