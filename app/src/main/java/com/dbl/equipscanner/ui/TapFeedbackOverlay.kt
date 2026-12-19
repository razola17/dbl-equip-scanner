package com.dbl.equipscanner.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Petit anneau lumineux temporaire (non tactile) affiché 380 ms à l'endroit exact du clic auto
 * pour montrer visuellement que l'application agit bien sur l'écran.
 */
object TapFeedbackOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun showTap(context: Context, x: Float, y: Float) {
        mainHandler.post {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val sizePx = 96
                val view = object : View(context) {
                    private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 6f
                        color = Color.argb(235, 0, 229, 255)
                    }
                    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = Color.argb(120, 255, 215, 64)
                    }
                    override fun onDraw(canvas: Canvas) {
                        val c = sizePx / 2f
                        canvas.drawCircle(c, c, c - 10f, outer)
                        canvas.drawCircle(c, c, 12f, inner)
                    }
                }
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                val lp = WindowManager.LayoutParams(
                    sizePx,
                    sizePx,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    this.x = (x - sizePx / 2f).toInt()
                    this.y = (y - sizePx / 2f).toInt()
                }
                wm.addView(view, lp)
                mainHandler.postDelayed({
                    try {
                        wm.removeView(view)
                    } catch (_: Exception) {
                    }
                }, 380L)
            } catch (_: Exception) {
            }
        }
    }
}
