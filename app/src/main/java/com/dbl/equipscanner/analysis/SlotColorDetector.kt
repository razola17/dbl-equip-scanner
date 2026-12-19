package com.dbl.equipscanner.analysis

import android.graphics.Bitmap
import android.graphics.Color
import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.model.SlotColor
import kotlin.math.max
import kotlin.math.min

/**
 * Détection robuste des couleurs des 3 pastilles d'emplacement (Vert / Or / Rouge / Verrouillé)
 * et mesure de netteté (variance du Laplacien simplifiée) pour détecter les écrans flous.
 */
object SlotColorDetector {

    fun detectSlotColors(bitmap: Bitmap, roi: SlotRoiConfig): List<SlotColor> {
        val centersX = listOf(roi.slot1X, roi.slot2X, roi.slot3X)
        return centersX.map { cx ->
            sampleCircleColor(bitmap, cx, roi.slotsY, roi.radiusFraction)
        }
    }

    private fun sampleCircleColor(
        bitmap: Bitmap,
        centerXNorm: Float,
        centerYNorm: Float,
        radiusNorm: Float
    ): SlotColor {
        val w = bitmap.width
        val h = bitmap.height
        val cx = (centerXNorm * w).toInt().coerceIn(0, w - 1)
        val cy = (centerYNorm * h).toInt().coerceIn(0, h - 1)
        val r = (radiusNorm * min(w, h)).toInt().coerceAtLeast(4)

        var redVotes = 0
        var goldVotes = 0
        var greenVotes = 0
        var darkVotes = 0
        var total = 0

        val hsv = FloatArray(3)
        val step = max(1, r / 6)

        for (dy in -r..r step step) {
            val y = cy + dy
            if (y !in 0 until h) continue
            for (dx in -r..r step step) {
                if (dx * dx + dy * dy > r * r) continue
                val x = cx + dx
                if (x !in 0 until w) continue

                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val hue = hsv[0] // 0..360
                val sat = hsv[1] // 0..1
                val value = hsv[2] // 0..1

                total++
                when {
                    value < 0.22f || sat < 0.25f -> darkVotes++
                    (hue <= 18f || hue >= 342f) && sat >= 0.45f -> redVotes++
                    hue in 24f..65f && sat >= 0.45f -> goldVotes++
                    hue in 80f..165f && sat >= 0.35f -> greenVotes++
                }
            }
        }

        if (total == 0) return SlotColor.UNKNOWN

        val coloredMin = (total * 0.20f).toInt()
        val bestColor = maxOf(redVotes, goldVotes, greenVotes)

        return when {
            bestColor >= coloredMin && bestColor == redVotes -> SlotColor.RED
            bestColor >= coloredMin && bestColor == goldVotes -> SlotColor.GOLD
            bestColor >= coloredMin && bestColor == greenVotes -> SlotColor.GREEN
            darkVotes > total * 0.72f -> SlotColor.LOCKED
            else -> SlotColor.UNKNOWN
        }
    }

    /**
     * Variance du Laplacien sur un échantillon réduit (rapide sur CPU mobile).
     * Une image très floue ou une transition noire renvoie une valeur basse (< ~28).
     */
    fun computeSharpnessScore(bitmap: Bitmap): Double {
        val targetW = 160
        val scale = targetW.toFloat() / bitmap.width.coerceAtLeast(1)
        val targetH = (bitmap.height * scale).toInt().coerceAtLeast(90)
        val small = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)

        return try {
            val luma = DoubleArray(targetW * targetH)
            val pixels = IntArray(targetW * targetH)
            small.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                luma[i] = 0.299 * r + 0.587 * g + 0.114 * b
            }

            var sum = 0.0
            var sumSq = 0.0
            var count = 0

            for (y in 1 until targetH - 1) {
                val row = y * targetW
                for (x in 1 until targetW - 1) {
                    val idx = row + x
                    val lap = (
                        luma[idx - 1] + luma[idx + 1] +
                            luma[idx - targetW] + luma[idx + targetW] -
                            4.0 * luma[idx]
                        )
                    sum += lap
                    sumSq += lap * lap
                    count++
                }
            }

            if (count == 0) 0.0 else {
                val mean = sum / count
                (sumSq / count) - (mean * mean)
            }
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }
}
