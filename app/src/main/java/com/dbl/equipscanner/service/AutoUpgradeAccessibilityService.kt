package com.dbl.equipscanner.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import com.dbl.equipscanner.ui.TapFeedbackOverlay

/**
 * Service d'accessibilité Android exécutant uniquement les gestes validés par AutoUpgradePlanner.
 * Désactivable à tout moment depuis le HUD flottant ou les paramètres système.
 */
class AutoUpgradeAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Piloté par le pipeline visuel MediaProjection + ML Kit OCR
    }

    override fun onInterrupt() {
        // Arrêt immédiat demandé par le système
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun performTap(x: Float, y: Float, durationMs: Long = 90L): Boolean {
        TapFeedbackOverlay.showTap(this, x, y)
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 450L
    ): Boolean {
        TapFeedbackOverlay.showTap(this, startX, startY)
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    companion object {
        @Volatile
        var instance: AutoUpgradeAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
