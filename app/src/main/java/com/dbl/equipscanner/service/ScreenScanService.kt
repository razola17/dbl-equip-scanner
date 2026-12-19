package com.dbl.equipscanner.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.dbl.equipscanner.R
import com.dbl.equipscanner.analysis.DblOcrParser
import com.dbl.equipscanner.analysis.ScreenAnalyzer
import com.dbl.equipscanner.data.ScannerPreferences
import com.dbl.equipscanner.engine.AutoAction
import com.dbl.equipscanner.engine.AutoUpgradePlanner
import com.dbl.equipscanner.engine.DblRuleEngine
import com.dbl.equipscanner.model.ScanStep
import com.dbl.equipscanner.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground Service de capture d'écran en direct via MediaProjection (lecture seule).
 * Conforme Android 14/15 (type foregroundServiceType="mediaProjection" + callback obligatoire).
 */
class ScreenScanService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var prefs: ScannerPreferences
    private val analyzer = ScreenAnalyzer()
    private val ruleEngine = DblRuleEngine()
    private val autoPlanner = AutoUpgradePlanner()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var overlayHud: OverlayHudController? = null

    private var scanLoopJob: Job? = null
    private var roiPreviewJob: Job? = null
    private var resetCounterJob: Job? = null
    private var isPaused = false
    private var isAutoActive = false
    private var isAnalyzing = false
    private var attemptCount = 0
    private var lastObservedErasers: Int? = null
    private var lastRestAlertAtAttempt = 0

    private var screenWidth = 1080
    private var screenHeight = 2400
    private var screenDensity = 420

    override fun onCreate() {
        super.onCreate()
        prefs = ScannerPreferences(this)
        updateDisplayMetrics()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_AUTO -> {
                toggleAuto()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startAsForeground()
                setupProjection(resultCode, resultData)
                setupOverlay()
                observeRoiPreview()
                observeResetCounter()
                ScanStateBus.setRunning(true)
                ScanStateBus.setPaused(false)
                ScanStateBus.setAttemptCount(attemptCount)
                startScanLoop()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, ScreenScanService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_scanner)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Scan d'écran en direct actif (lecture seule)")
            .setContentIntent(openPending)
            .addAction(0, "Arrêter", stopPending)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data) ?: run {
            stopSelf()
            return
        }

        // Obligatoire sur Android 14+ avant createVirtualDisplay
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post { stopSelf() }
            }
        }, mainHandler)

        val captureW = (screenWidth / DOWNSCALE_FACTOR).coerceAtLeast(360)
        val captureH = (screenHeight / DOWNSCALE_FACTOR).coerceAtLeast(640)

        val reader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2)
        val display = projection.createVirtualDisplay(
            "DblEquipScannerDisplay",
            captureW,
            captureH,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
    }

    private fun setupOverlay() {
        mainHandler.post {
            val controller = OverlayHudController(
                context = this,
                onTogglePause = { togglePause() },
                onToggleAuto = { toggleAuto() },
                onScanNow = { triggerSingleScan() },
                onStopService = { stopSelf() }
            )
            controller.show()
            controller.updateGuideConfig(prefs.loadSlotRoi(), prefs.loadGridConfig())
            overlayHud = controller
        }
    }

    private fun observeRoiPreview() {
        roiPreviewJob?.cancel()
        roiPreviewJob = serviceScope.launch {
            ScanStateBus.roiPreview.collectLatest { roi ->
                if (roi != null) {
                    withContext(Dispatchers.Main) {
                        overlayHud?.updateGuideConfig(roi, prefs.loadGridConfig())
                    }
                }
            }
        }
    }

    private fun observeResetCounter() {
        resetCounterJob?.cancel()
        var lastNonce = ScanStateBus.resetAttemptsNonce.value
        resetCounterJob = serviceScope.launch {
            ScanStateBus.resetAttemptsNonce.collectLatest { nonce ->
                if (nonce != lastNonce) {
                    lastNonce = nonce
                    attemptCount = 0
                    lastRestAlertAtAttempt = 0
                    lastObservedErasers = null
                }
            }
        }
    }

    private fun togglePause() {
        isPaused = !isPaused
        ScanStateBus.setPaused(isPaused)
        if (!isPaused) {
            ruleEngine.resetTimers()
        }
        val last = ScanStateBus.lastResult.value
        if (last != null) {
            mainHandler.post {
                overlayHud?.update(last, isPaused, isAutoActive, autoPlanner.statsLabel())
            }
        }
    }

    private fun toggleAuto() {
        if (isAutoActive) {
            isAutoActive = false
            ScanStateBus.setAutoActive(false)
            ScanStateBus.setAutoStatusText("Auto arrêté manuellement.")
            val last = ScanStateBus.lastResult.value
            if (last != null) {
                mainHandler.post {
                    overlayHud?.update(last, isPaused, false, autoPlanner.statsLabel())
                }
            }
            return
        }

        if (!prefs.isAutoRiskAccepted() || !AutoUpgradeAccessibilityService.isEnabled()) {
            val msg = if (!AutoUpgradeAccessibilityService.isEnabled()) {
                "Active d'abord l'étape 2 (Accessibilité) dans l'app."
            } else {
                "Ouvre l'app et touche 'Lancer AUTO' 1 fois pour valider."
            }
            ScanStateBus.setAutoStatusText(msg)
            val fallback = (ScanStateBus.lastResult.value ?: ruleEngine.evaluate(
                com.dbl.equipscanner.model.ScanFrameData(),
                prefs.loadThresholds()
            )).copy(
                step = ScanStep.DIAGNOSTIC,
                needsConfirmation = true,
                alertReason = null,
                recommendedAction = msg
            )
            mainHandler.post {
                overlayHud?.update(fallback, isPaused, false, autoPlanner.statsLabel())
            }
            return
        }

        autoPlanner.reset()
        ruleEngine.resetTimers()
        isPaused = false
        isAutoActive = true
        ScanStateBus.setPaused(false)
        ScanStateBus.setAutoActive(true)
        ScanStateBus.setAutoStatusText("Auto en cours — ouvrez la boîte ou une fiche équipement.")
        val last = ScanStateBus.lastResult.value
        if (last != null) {
            mainHandler.post {
                overlayHud?.update(last, false, true, autoPlanner.statsLabel())
            }
        }
    }

    private fun triggerSingleScan() {
        if (isAnalyzing) return
        serviceScope.launch { runScanOnce() }
    }

    private fun startScanLoop() {
        scanLoopJob?.cancel()
        scanLoopJob = serviceScope.launch {
            // Laisser l'utilisateur basculer sur le jeu
            delay(1000L)
            while (isActive) {
                if (!isPaused) {
                    runScanOnce()
                }
                val interval = prefs.loadThresholds().scanIntervalMs
                delay(interval)
            }
        }
    }

    private suspend fun runScanOnce() {
        if (isAnalyzing) return
        val reader = imageReader ?: return
        isAnalyzing = true

        var bitmap: Bitmap? = null
        try {
            val image = reader.acquireLatestImage() ?: return
            bitmap = image.use { img -> imageToBitmap(img) } ?: return

            val thresholds = prefs.loadThresholds()
            val roi = prefs.loadSlotRoi()
            val forceUltra = prefs.isForceUltraBonanza()
            val pvpPriority = prefs.isPvpPriorityMode()

            val frame = analyzer.analyze(
                bitmap = bitmap,
                roiConfig = roi,
                thresholds = thresholds,
                forceUltraBonanza = forceUltra,
                pvpPriorityMode = pvpPriority
            )

            // Si notre propre app est encore au premier plan, patienter calmement
            if (frame.rawOcrText == DblOcrParser.OWN_APP_MARKER) {
                val waiting = ruleEngine.evaluate(frame, thresholds).copy(
                    step = ScanStep.DIAGNOSTIC,
                    needsConfirmation = false,
                    alertReason = null,
                    recommendedAction = "Ouvre Dragon Ball Legends, puis ta boîte d'équipements."
                )
                withContext(Dispatchers.Main) {
                    overlayHud?.update(waiting, isPaused, isAutoActive, autoPlanner.statsLabel())
                }
                return
            }

            var result = ruleEngine.evaluate(frame, thresholds)

            // Suivi des tentatives (détecté via baisse du stock de gommes) -> pause toutes les 50
            val currentErasers = frame.resources.erasers
            val previousErasers = lastObservedErasers
            if (currentErasers != null) {
                if (previousErasers != null && currentErasers < previousErasers) {
                    attemptCount += (previousErasers - currentErasers)
                    ScanStateBus.setAttemptCount(attemptCount)
                }
                lastObservedErasers = currentErasers
            }

            if (attemptCount >= lastRestAlertAtAttempt + REST_INTERVAL_ATTEMPTS &&
                result.step == ScanStep.UPGRADE
            ) {
                lastRestAlertAtAttempt = attemptCount
                result = result.copy(
                    step = ScanStep.PAUSE,
                    needsConfirmation = true,
                    alertReason = "Palier de $attemptCount tentatives atteint — pause recommandée",
                    recommendedAction = "Faire une courte pause, vérifier vos stocks puis reprendre."
                )
            }

            val grid = prefs.loadGridConfig()
            var autoStats = autoPlanner.statsLabel()

            if (isAutoActive && !isPaused) {
                val a11y = AutoUpgradeAccessibilityService.instance
                if (a11y == null) {
                    isAutoActive = false
                    ScanStateBus.setAutoActive(false)
                    result = result.copy(
                        step = ScanStep.PAUSE,
                        needsConfirmation = true,
                        alertReason = "Service Accessibilité désactivé",
                        recommendedAction = "Réactiver Accessibilité dans les paramètres Android."
                    )
                } else {
                    val slotCenters = mapOf(
                        1 to ((roi.slot1X * frame.screenWidth).toInt() to (roi.slotsY * frame.screenHeight).toInt()),
                        2 to ((roi.slot2X * frame.screenWidth).toInt() to (roi.slotsY * frame.screenHeight).toInt()),
                        3 to ((roi.slot3X * frame.screenWidth).toInt() to (roi.slotsY * frame.screenHeight).toInt())
                    )
                    when (val action = autoPlanner.nextAction(frame, result, slotCenters, grid)) {
                        is AutoAction.Tap -> {
                            a11y.performTap(action.x.toFloat(), action.y.toFloat())
                            result = result.copy(recommendedAction = "AUTO : ${action.label}")
                            ScanStateBus.setAutoStatusText(action.label)
                        }
                        is AutoAction.Swipe -> {
                            a11y.performSwipe(
                                action.startX.toFloat(), action.startY.toFloat(),
                                action.endX.toFloat(), action.endY.toFloat(),
                                action.durationMs
                            )
                            result = result.copy(recommendedAction = "AUTO : ${action.label}")
                            ScanStateBus.setAutoStatusText(action.label)
                        }
                        is AutoAction.Wait -> {
                            ScanStateBus.setAutoStatusText(action.reason)
                        }
                        is AutoAction.Stop -> {
                            isAutoActive = false
                            ScanStateBus.setAutoActive(false)
                            ScanStateBus.setAutoStatusText(action.reason)
                            result = result.copy(
                                step = if (action.isCompleted) ScanStep.DIAGNOSTIC else ScanStep.PAUSE,
                                needsConfirmation = !action.isCompleted,
                                alertReason = action.reason,
                                recommendedAction = if (action.isCompleted) action.reason else "Auto arrêté : vérifier puis relancer."
                            )
                        }
                    }
                    autoStats = autoPlanner.statsLabel()
                }
            }

            ScanStateBus.publishResult(result, frame.rawOcrText)

            withContext(Dispatchers.Main) {
                overlayHud?.updateGuideConfig(roi, grid)
                overlayHud?.update(result, isPaused, isAutoActive, autoStats)
            }
        } catch (_: Exception) {
            // On ignore les frames transitoires lors des rotations ou transitions système
        } finally {
            bitmap?.recycle()
            isAnalyzing = false
        }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride

        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)

        return if (paddedWidth == image.width) {
            padded
        } else {
            val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            padded.recycle()
            cropped
        }
    }

    private fun updateDisplayMetrics() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
            screenDensity = resources.configuration.densityDpi
        } else {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
            screenDensity = metrics.densityDpi
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Scan d'écran DBL",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Analyse en direct des équipements Dragon Ball Legends"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        scanLoopJob?.cancel()
        roiPreviewJob?.cancel()
        resetCounterJob?.cancel()
        overlayHud?.dismiss()
        overlayHud = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        analyzer.close()
        serviceScope.cancel()
        ScanStateBus.clear()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.dbl.equipscanner.action.START"
        const val ACTION_STOP = "com.dbl.equipscanner.action.STOP"
        const val ACTION_TOGGLE_AUTO = "com.dbl.equipscanner.action.TOGGLE_AUTO"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "dbl_equip_scanner_channel"
        private const val NOTIFICATION_ID = 4201
        private const val DOWNSCALE_FACTOR = 1 // 1 = netteté OCR maximale
        private const val REST_INTERVAL_ATTEMPTS = 50
    }
}
