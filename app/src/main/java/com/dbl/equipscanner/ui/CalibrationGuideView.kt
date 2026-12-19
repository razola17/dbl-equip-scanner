package com.dbl.equipscanner.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.dbl.equipscanner.data.SlotRoiConfig
import kotlin.math.min

/**
 * Repère visuel transparent (non tactile) affichant les 3 cercles d'échantillonnage S1/S2/S3
 * pour aligner facilement l'app sur la résolution du téléphone.
 */
class CalibrationGuideView(context: Context) : View(context) {

    var roiConfig: SlotRoiConfig = SlotRoiConfig()
        set(value) {
            field = value
            invalidate()
        }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(230, 0, 229, 255)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
        textAlign = Paint.Align.CENTER
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = roiConfig.radiusFraction * min(w, h)
        val y = roiConfig.slotsY * h

        val xs = listOf(roiConfig.slot1X, roiConfig.slot2X, roiConfig.slot3X)
        xs.forEachIndexed { idx, xNorm ->
            val x = xNorm * w
            canvas.drawCircle(x, y, r, ringPaint)
            canvas.drawText("S${idx + 1}", x, y - r - 10f, textPaint)
        }
    }
}
