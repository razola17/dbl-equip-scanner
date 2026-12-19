package com.dbl.equipscanner.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.dbl.equipscanner.R
import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.engine.GridScanConfig
import com.dbl.equipscanner.model.EvaluationResult
import com.dbl.equipscanner.model.ScanStep
import com.dbl.equipscanner.ui.CalibrationGuideView
import kotlin.math.abs

/**
 * Contrôleur de la bulle / panneau HUD flottant au-dessus de Dragon Ball Legends.
 * Affiche l'état en direct, le bouton d'arrêt d'urgence AUTO et la mire de calibration.
 */
class OverlayHudController(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onToggleAuto: () -> Unit,
    private val onScanNow: () -> Unit,
    private val onStopService: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: View? = null
    private var guideView: CalibrationGuideView? = null
    private var params: WindowManager.LayoutParams? = null
    private var isCollapsed = false
    private var isGuideVisible = false

    private var tvStep: TextView? = null
    private var tvEquip: TextView? = null
    private var tvSlots: TextView? = null
    private var tvResources: TextView? = null
    private var tvAlert: TextView? = null
    private var tvAction: TextView? = null
    private var tvAutoStats: TextView? = null
    private var btnAuto: Button? = null
    private var btnPause: Button? = null
    private var btnGuide: Button? = null
    private var bodyContainer: LinearLayout? = null
    private var headerBar: View? = null

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    fun show() {
        if (rootView != null) return

        val view = LayoutInflater.from(context).inflate(R.layout.overlay_hud, null)
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        tvStep = view.findViewById(R.id.tvHudStep)
        tvEquip = view.findViewById(R.id.tvHudEquip)
        tvSlots = view.findViewById(R.id.tvHudSlots)
        tvResources = view.findViewById(R.id.tvHudResources)
        tvAlert = view.findViewById(R.id.tvHudAlert)
        tvAction = view.findViewById(R.id.tvHudAction)
        tvAutoStats = view.findViewById(R.id.tvHudAutoStats)
        btnAuto = view.findViewById(R.id.btnHudAuto)
        btnPause = view.findViewById(R.id.btnHudPause)
        btnGuide = view.findViewById(R.id.btnHudGuide)
        bodyContainer = view.findViewById(R.id.hudBodyContainer)
        headerBar = view.findViewById(R.id.hudHeaderBar)

        view.findViewById<Button>(R.id.btnHudScanNow).setOnClickListener { onScanNow() }
        btnAuto?.setOnClickListener { onToggleAuto() }
        btnPause?.setOnClickListener { onTogglePause() }
        view.findViewById<Button>(R.id.btnHudClose).setOnClickListener { onStopService() }
        btnGuide?.setOnClickListener { toggleGuide() }

        view.findViewById<Button>(R.id.btnHudCollapse).setOnClickListener { btn ->
            isCollapsed = !isCollapsed
            bodyContainer?.visibility = if (isCollapsed) View.GONE else View.VISIBLE
            (btn as? Button)?.text = if (isCollapsed) "+" else "−"
        }

        // Glisser-déposer fluide par la barre de titre
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        headerBar?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 4 || abs(dy) > 4) moved = true
                    lp.x = initialX + dx
                    lp.y = initialY + dy
                    try {
                        windowManager.updateViewLayout(view, lp)
                    } catch (_: IllegalArgumentException) {
                        // Vue déjà retirée pendant le glissement
                    }
                    true
                }
                MotionEvent.ACTION_UP -> !moved
                else -> false
            }
        }

        windowManager.addView(view, lp)
        rootView = view
        params = lp
    }

    fun update(
        result: EvaluationResult,
        isPaused: Boolean,
        isAutoActive: Boolean = false,
        autoStats: String = ""
    ) {
        val badgeColor = when {
            isPaused -> Color.parseColor("#B0BEC5")
            result.step == ScanStep.PAUSE || result.step == ScanStep.STOP_UNCERTAIN ->
                Color.parseColor("#FF5252")
            result.needsConfirmation -> Color.parseColor("#FFD740")
            result.isSafeToProceed -> Color.parseColor("#69F0AE")
            else -> Color.parseColor("#80D8FF")
        }

        val stepText = when {
            isPaused -> "EN PAUSE"
            isAutoActive -> "AUTO · ${result.step.labelFr.uppercase()}"
            else -> result.step.labelFr.uppercase()
        }
        tvStep?.text = "● $stepText"
        tvStep?.setTextColor(badgeColor)

        tvEquip?.text = result.characterAndEquipSummary
        tvSlots?.text = result.slotsSummary
        tvResources?.text = result.resourcesSummary

        if (result.alertReason.isNullOrBlank()) {
            tvAlert?.visibility = View.GONE
        } else {
            tvAlert?.visibility = View.VISIBLE
            val confirmPrefix = if (result.needsConfirmation) "CONFIRMATION : " else ""
            tvAlert?.text = "$confirmPrefix${result.alertReason}"
        }

        tvAction?.text = "→ ${result.recommendedAction}"
        tvAutoStats?.text = if (isAutoActive) {
            "Auto : ACTIF${if (autoStats.isNotBlank()) " · $autoStats" else ""}"
        } else {
            "Auto : OFF${if (autoStats.isNotBlank()) " · $autoStats" else ""}"
        }
        btnAuto?.text = if (isAutoActive) "STOP AUTO" else "Lancer AUTO"
        btnAuto?.setBackgroundColor(
            if (isAutoActive) Color.parseColor("#DC2626") else Color.parseColor("#16A34A")
        )
        btnPause?.text = if (isPaused) "Reprendre" else "Pause"
    }

    fun updateGuideConfig(roi: SlotRoiConfig, grid: GridScanConfig) {
        guideView?.roiConfig = roi
        guideView?.gridConfig = grid
    }

    private fun toggleGuide() {
        if (isGuideVisible) {
            hideGuide()
        } else {
            showGuide()
        }
    }

    private fun showGuide() {
        if (guideView != null) return
        val gv = CalibrationGuideView(context)
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(gv, lp)
        guideView = gv
        isGuideVisible = true
        btnGuide?.text = "Mire OFF"
    }

    private fun hideGuide() {
        guideView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
            }
        }
        guideView = null
        isGuideVisible = false
        btnGuide?.text = "Mire"
    }

    fun dismiss() {
        hideGuide()
        rootView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
            }
        }
        rootView = null
        params = null
    }
}
