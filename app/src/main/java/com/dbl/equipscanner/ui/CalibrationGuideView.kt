package com.dbl.equipscanner.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.engine.GridScanConfig
import kotlin.math.min

/**
 * Repère visuel transparent (non tactile) affichant :
 * - En cyan : les 3 pastilles S1/S2/S3 (lecture couleur)
 * - En ambre : la grille de la boîte d'équipements (points d'ouverture Auto)
 */
class CalibrationGuideView(context: Context) : View(context) {

    var roiConfig: SlotRoiConfig = SlotRoiConfig()
        set(value) {
            field = value
            invalidate()
        }

    var gridConfig: GridScanConfig = GridScanConfig()
        set(value) {
            field = value
            invalidate()
        }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(230, 0, 229, 255)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = Color.argb(175, 255, 215, 64)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        textAlign = Paint.Align.CENTER
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Grille des équipements (ambre)
        var idx = 1
        for (r in 0 until gridConfig.rows) {
            val yNorm = if (gridConfig.rows > 1) {
                gridConfig.startYNorm + (gridConfig.endYNorm - gridConfig.startYNorm) * (r.toFloat() / (gridConfig.rows - 1))
            } else {
                (gridConfig.startYNorm + gridConfig.endYNorm) / 2f
            }
            for (c in 0 until gridConfig.cols) {
                val xNorm = if (gridConfig.cols > 1) {
                    gridConfig.startXNorm + (gridConfig.endXNorm - gridConfig.startXNorm) * (c.toFloat() / (gridConfig.cols - 1))
                } else {
                    (gridConfig.startXNorm + gridConfig.endXNorm) / 2f
                }
                canvas.drawCircle(xNorm * w, yNorm * h, 18f, gridPaint)
                canvas.drawText(idx.toString(), xNorm * w, yNorm * h + 8f, textPaint)
                idx++
            }
        }

        // Cercles S1 / S2 / S3 (cyan)
        val radius = roiConfig.radiusFraction * min(w, h)
        val y = roiConfig.slotsY * h
        val xs = listOf(roiConfig.slot1X, roiConfig.slot2X, roiConfig.slot3X)
        xs.forEachIndexed { slotIdx, xNorm ->
            val x = xNorm * w
            canvas.drawCircle(x, y, radius, ringPaint)
            canvas.drawText("S${slotIdx + 1}", x, y - radius - 10f, textPaint)
        }
    }
}
