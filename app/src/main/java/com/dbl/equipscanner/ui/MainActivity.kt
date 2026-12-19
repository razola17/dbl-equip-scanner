package com.dbl.equipscanner.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.dbl.equipscanner.data.EquipmentCatalogRepository
import com.dbl.equipscanner.data.ScannerPreferences
import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.databinding.ActivityMainBinding
import com.dbl.equipscanner.engine.DblRuleEngine
import com.dbl.equipscanner.engine.EquipmentRecommender
import com.dbl.equipscanner.service.AutoUpgradeAccessibilityService
import com.dbl.equipscanner.service.ScanHistoryStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.CharacterSnapshot
import com.dbl.equipscanner.model.EquipmentCategory
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.EvaluationResult
import com.dbl.equipscanner.model.ResourceStock
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.SlotColor
import com.dbl.equipscanner.model.SlotState
import com.dbl.equipscanner.service.ScanStateBus
import com.dbl.equipscanner.service.ScreenScanService
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: ScannerPreferences
    private lateinit var catalogRepo: EquipmentCatalogRepository
    private val testEngine = DblRuleEngine()
    private val recommender = EquipmentRecommender()
    private val selectableRoles = listOf(
        CharacterRole.MELEE,
        CharacterRole.BLAST,
        CharacterRole.DEFENSE,
        CharacterRole.SUPPORT
    )

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionUi()
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Facultatif mais recommandé pour voir la notification de contrôle
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startScanService(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Capture d'écran refusée.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = ScannerPreferences(this)
        catalogRepo = EquipmentCatalogRepository(this)
        loadPreferencesIntoUi()
        wireActions()
        observeScannerState()
        updatePermissionUi()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
    }

    private fun loadPreferencesIntoUi() {
        val thresholds = prefs.loadThresholds()
        binding.etMinErasers.setText(thresholds.minErasers.toString())
        binding.etMinZeniM.setText((thresholds.minZeni / 1_000_000L).toString())
        binding.etMinSouls.setText(thresholds.minSouls.toString())
        binding.etAwakenedGoldPct.setText(thresholds.awakenedHighGoldPercent.toString())
        binding.etScanIntervalMs.setText(thresholds.scanIntervalMs.toString())
        binding.etWhitelist.setText(prefs.getWhitelistRaw())

        binding.switchUltraBonanza.isChecked = prefs.isForceUltraBonanza()
        binding.switchPvpPriority.isChecked = prefs.isPvpPriorityMode()
        binding.switchTargetGodly.isChecked =
            thresholds.defaultPvpTargetRank == EquipmentRank.GODLY
        updateTargetRankButtons(thresholds.defaultPvpTargetRank == EquipmentRank.GODLY)

        val roi = prefs.loadSlotRoi()
        binding.seekRoiY.progress = ((roi.slotsY * 100f).toInt() - 10).coerceIn(0, 80)
        binding.seekS1X.progress = ((roi.slot1X * 100f).toInt() - 5).coerceIn(0, 80)
        val spacingPct = (((roi.slot2X - roi.slot1X) * 100f).toInt()).coerceIn(5, 25)
        binding.seekSpacingX.progress = spacingPct
        updateRoiLabel()

        val roleAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            selectableRoles.map { it.labelFr }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerRole.adapter = roleAdapter

        val grid = prefs.loadGridConfig()
        binding.etGridCols.setText(grid.cols.toString())
        binding.etGridRows.setText(grid.rows.toString())
        binding.etAutoDelayMs.setText(grid.actionDelayMs.toString())
        binding.etGridMaxPages.setText(grid.maxPages.toString())
    }

    private fun wireActions() {
        binding.btnTargetZPlus.setOnClickListener {
            prefs.setTargetRank(EquipmentRank.Z_PLUS)
            binding.switchTargetGodly.isChecked = false
            updateTargetRankButtons(false)
            Toast.makeText(this, "Objectif : Z+", Toast.LENGTH_SHORT).show()
        }

        binding.btnTargetGodly.setOnClickListener {
            prefs.setTargetRank(EquipmentRank.GODLY)
            binding.switchTargetGodly.isChecked = true
            updateTargetRankButtons(true)
            Toast.makeText(this, "Objectif : Divin", Toast.LENGTH_SHORT).show()
        }

        binding.btnToggleAdvanced.setOnClickListener {
            val show = binding.advancedContainer.visibility != View.VISIBLE
            binding.advancedContainer.visibility = if (show) View.VISIBLE else View.GONE
            binding.btnToggleAdvanced.text = if (show) {
                "⚙ Réglages avancés (masquer)"
            } else {
                "⚙ Réglages avancés (afficher)"
            }
        }

        binding.btnOverlayPerm.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermLauncher.launch(intent)
            } else {
                Toast.makeText(this, "Permission overlay déjà accordée.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnToggleScan.setOnClickListener {
            if (ScanStateBus.isRunning.value) {
                stopScanService()
            } else {
                requestStartScan()
            }
        }

        binding.switchUltraBonanza.setOnCheckedChangeListener { _, isChecked ->
            prefs.setForceUltraBonanza(isChecked)
        }

        binding.switchPvpPriority.setOnCheckedChangeListener { _, isChecked ->
            prefs.setPvpPriorityMode(isChecked)
        }

        binding.btnSaveSettings.setOnClickListener {
            val minErasers = binding.etMinErasers.text?.toString()?.toIntOrNull() ?: 30
            val minZeniM = binding.etMinZeniM.text?.toString()?.toLongOrNull() ?: 150L
            val minSouls = binding.etMinSouls.text?.toString()?.toIntOrNull() ?: 500
            val awakenedPct = binding.etAwakenedGoldPct.text?.toString()?.toIntOrNull() ?: 90
            val intervalMs = binding.etScanIntervalMs.text?.toString()?.toLongOrNull() ?: 1200L
            val whitelist = binding.etWhitelist.text?.toString() ?: ""

            prefs.saveThresholds(
                minErasers = minErasers,
                minZeniMillions = minZeniM,
                minSouls = minSouls,
                awakenedHighGoldPct = awakenedPct,
                scanIntervalMs = intervalMs,
                whitelistRaw = whitelist,
                targetGodlyForPvp = binding.switchTargetGodly.isChecked
            )
            Toast.makeText(this, "Seuils enregistrés.", Toast.LENGTH_SHORT).show()
        }

        val roiListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateRoiLabel()
                if (fromUser) {
                    ScanStateBus.publishRoiPreview(currentRoiFromSliders())
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        binding.seekRoiY.setOnSeekBarChangeListener(roiListener)
        binding.seekS1X.setOnSeekBarChangeListener(roiListener)
        binding.seekSpacingX.setOnSeekBarChangeListener(roiListener)

        binding.btnSaveRoi.setOnClickListener {
            val roi = currentRoiFromSliders()
            prefs.saveSlotRoi(roi)
            ScanStateBus.publishRoiPreview(roi)
            Toast.makeText(this, "Calibration mire enregistrée.", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestRules.setOnClickListener {
            runRuleSimulation()
        }

        binding.btnRecommendTop3.setOnClickListener {
            runTop3Recommendation()
        }

        binding.btnEditCatalog.setOnClickListener {
            showCatalogEditorDialog()
        }

        binding.btnShowHistory.setOnClickListener {
            showHistoryDialog()
        }

        binding.btnResetAttempts.setOnClickListener {
            ScanStateBus.requestResetAttempts()
            Toast.makeText(this, "Compteur de tentatives remis à 0.", Toast.LENGTH_SHORT).show()
        }

        binding.btnEnableA11y.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnSaveGrid.setOnClickListener {
            val cols = binding.etGridCols.text?.toString()?.toIntOrNull() ?: 5
            val rows = binding.etGridRows.text?.toString()?.toIntOrNull() ?: 3
            val delayMs = binding.etAutoDelayMs.text?.toString()?.toLongOrNull() ?: 1600L
            val maxPages = binding.etGridMaxPages.text?.toString()?.toIntOrNull() ?: 10
            prefs.saveGridConfig(cols, rows, delayMs, maxPages)
            ScanStateBus.publishRoiPreview(currentRoiFromSliders())
            Toast.makeText(this, "Grille et cadence enregistrées.", Toast.LENGTH_SHORT).show()
        }

        binding.btnToggleAutoMain.setOnClickListener {
            if (ScanStateBus.isAutoActive.value) {
                sendToggleAutoToService()
                return@setOnClickListener
            }
            if (!AutoUpgradeAccessibilityService.isEnabled()) {
                Toast.makeText(
                    this,
                    "Activez d'abord le service Accessibilité pour DBL Equip Scanner.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (!ScanStateBus.isRunning.value) {
                Toast.makeText(
                    this,
                    "Démarrez d'abord le scan d'écran avant de lancer AUTO.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (!prefs.isAutoRiskAccepted()) {
                showAutoRiskDialog()
            } else {
                sendToggleAutoToService()
            }
        }
    }

    private fun showAutoRiskDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Avertissement — Automatisation tactile")
            .setMessage(
                "L'automatisation des clics dans Dragon Ball Legends peut enfreindre les conditions d'utilisation de Bandai Namco et exposer votre compte à une sanction (bannissement).\n\n" +
                    "Les garde-fous restent actifs avant chaque action : zéro Cristaux du temps, Slot 1 vert bloqué, pause si gommes < 30 / zénis < 150M / âmes < 500 / vente / erreur réseau > 15s / 50 tentatives.\n\n" +
                    "Voulez-vous vraiment activer le mode AUTO sous votre responsabilité ?"
            )
            .setPositiveButton("J'accepte et je lance") { _, _ ->
                prefs.setAutoRiskAccepted(true)
                sendToggleAutoToService()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun sendToggleAutoToService() {
        val intent = Intent(this, ScreenScanService::class.java).apply {
            action = ScreenScanService.ACTION_TOGGLE_AUTO
        }
        startService(intent)
    }

    private fun currentRoiFromSliders(): SlotRoiConfig {
        val yPct = binding.seekRoiY.progress + 10
        val s1Pct = binding.seekS1X.progress + 5
        val spacing = binding.seekSpacingX.progress.coerceAtLeast(5)
        val s2Pct = (s1Pct + spacing).coerceAtMost(92)
        val s3Pct = (s2Pct + spacing).coerceAtMost(95)
        return SlotRoiConfig(
            slot1X = s1Pct / 100f,
            slot2X = s2Pct / 100f,
            slot3X = s3Pct / 100f,
            slotsY = yPct / 100f,
            radiusFraction = 0.022f
        )
    }

    private fun updateRoiLabel() {
        val r = currentRoiFromSliders()
        binding.tvRoiLabel.text = "Y: ${(r.slotsY * 100).toInt()}% · X: " +
            "${(r.slot1X * 100).toInt()}% / ${(r.slot2X * 100).toInt()}% / ${(r.slot3X * 100).toInt()}%"
    }

    private fun requestStartScan() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Accordez d'abord la permission d'overlay.", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun startScanService(resultCode: Int, data: Intent) {
        val intent = Intent(this, ScreenScanService::class.java).apply {
            action = ScreenScanService.ACTION_START
            putExtra(ScreenScanService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenScanService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(this, intent)
        launchDragonBallLegends()
    }

    private fun launchDragonBallLegends() {
        val candidates = listOf(
            "com.bandainamcoent.dblegends_ww",
            "com.bandainamcoent.dblegends_jp"
        )
        for (pkg in candidates) {
            val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
                return
            }
        }
        Toast.makeText(
            this,
            "Barre flottante lancée ! Ouvre Dragon Ball Legends manuellement.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun updateTargetRankButtons(godlySelected: Boolean) {
        val cyan = Color.parseColor("#00D4FF")
        val gold = Color.parseColor("#FFD740")
        val dark = Color.parseColor("#334155")
        val inkDark = Color.parseColor("#0A0F18")
        val inkLight = Color.parseColor("#F1F5F9")

        binding.btnTargetZPlus.setBackgroundColor(if (godlySelected) dark else cyan)
        binding.btnTargetZPlus.setTextColor(if (godlySelected) inkLight else inkDark)

        binding.btnTargetGodly.setBackgroundColor(if (godlySelected) gold else dark)
        binding.btnTargetGodly.setTextColor(if (godlySelected) inkDark else inkLight)
    }

    private fun stopScanService() {
        val intent = Intent(this, ScreenScanService::class.java).apply {
            action = ScreenScanService.ACTION_STOP
        }
        startService(intent)
    }

    private fun observeScannerState() {
        lifecycleScope.launch {
            ScanStateBus.isRunning.collectLatest { running ->
                binding.tvStatus.text = if (running) {
                    "Statut : Actif (barre flottante lancée)"
                } else {
                    "Statut : Arrêté"
                }
                binding.btnToggleScan.text = if (running) {
                    "Arrêter la barre flottante"
                } else {
                    "3. DÉMARRER & OUVRIR DBL"
                }
                binding.btnToggleScan.setBackgroundColor(
                    Color.parseColor(if (running) "#DC2626" else "#16A34A")
                )
            }
        }
        lifecycleScope.launch {
            ScanStateBus.lastResult.collectLatest { res ->
                if (res != null) {
                    binding.tvLastReport.text = formatReport(res)
                }
            }
        }
        lifecycleScope.launch {
            ScanStateBus.attemptCount.collectLatest { count ->
                val mod = count % 50
                binding.tvAttemptCounter.text =
                    "Tentatives détectées (session) : $count (prochaine pause dans ${50 - mod})"
            }
        }
        lifecycleScope.launch {
            ScanStateBus.isAutoActive.collectLatest { active ->
                updateAutoUi(active, ScanStateBus.autoStatusText.value)
            }
        }
        lifecycleScope.launch {
            ScanStateBus.autoStatusText.collectLatest { text ->
                updateAutoUi(ScanStateBus.isAutoActive.value, text)
            }
        }
    }

    private fun updateAutoUi(active: Boolean, statusText: String) {
        val a11yOk = AutoUpgradeAccessibilityService.isEnabled()
        val a11yLabel = if (a11yOk) "OK ✅" else "à activer"
        val modeLabel = if (active) "ACTIF" else "OFF"
        val extra = if (statusText.isNotBlank()) "\n$statusText" else ""
        binding.tvAutoStatus.text = "Clics auto : $modeLabel (Accessibilité : $a11yLabel)$extra"
        binding.btnEnableA11y.text = if (a11yOk) {
            "2. Clics automatiques OK ✅"
        } else {
            "2. Autoriser les clics automatiques"
        }
        binding.btnEnableA11y.setBackgroundColor(
            Color.parseColor(if (a11yOk) "#15803D" else "#334155")
        )
        binding.btnToggleAutoMain.text = if (active) "STOP AUTO" else "Lancer AUTO"
        binding.btnToggleAutoMain.setBackgroundColor(
            Color.parseColor(if (active) "#DC2626" else "#334155")
        )
    }

    private fun updatePermissionUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        binding.btnOverlayPerm.text = if (hasOverlay) {
            "1. Barre flottante OK ✅"
        } else {
            "1. Autoriser la barre flottante"
        }
        binding.btnOverlayPerm.setBackgroundColor(
            Color.parseColor(if (hasOverlay) "#15803D" else "#334155")
        )
        binding.tvPermissionsHint.text = when {
            !hasOverlay -> "Commence par l'étape 1."
            !AutoUpgradeAccessibilityService.isEnabled() -> "Fais l'étape 2 pour activer les clics auto."
            else -> "Tout est prêt ! Touche 3, ouvre ta boîte d'équipements, puis touche GO."
        }
        updateAutoUi(ScanStateBus.isAutoActive.value, ScanStateBus.autoStatusText.value)
    }

    private fun runTop3Recommendation() {
        val role = selectableRoles.getOrElse(binding.spinnerRole.selectedItemPosition) {
            CharacterRole.MELEE
        }
        val tags = binding.etRecTags.text?.toString()
            .orEmpty()
            .split(",", ";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val character = CharacterSnapshot(
            name = "Sélection (${role.labelFr})",
            role = role,
            tags = tags
        )
        val top3 = recommender.recommendTop3(
            character = character,
            catalog = catalogRepo.loadCatalog(),
            teamHasHighBaseBonus = binding.switchHighBaseBonus.isChecked
        )

        binding.tvTop3Result.text = if (top3.isEmpty()) {
            "Aucun équipement éligible dans le catalogue (${catalogRepo.loadCatalog().size} pièces)."
        } else {
            top3.mapIndexed { idx, rec ->
                "${idx + 1}. ${rec.blueprint.name} (${rec.score} pts)\n   ${rec.reason}"
            }.joinToString("\n\n")
        }
    }

    private fun showCatalogEditorDialog() {
        val input = EditText(this).apply {
            setText(catalogRepo.exportJson())
            minLines = 10
            maxLines = 18
            textSize = 11f
            setPadding(32, 24, 32, 24)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Catalogue d'équipements (JSON)")
            .setView(input)
            .setPositiveButton("Enregistrer") { _, _ ->
                try {
                    val count = catalogRepo.saveCatalogJson(input.text.toString())
                    Toast.makeText(this, "Catalogue enregistré ($count équipements).", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "JSON invalide : ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Réinitialiser") { _, _ ->
                catalogRepo.resetToDefault()
                Toast.makeText(this, "Catalogue modèle restauré.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun showHistoryDialog() {
        val entries = ScanHistoryStore.snapshot()
        val message = if (entries.isEmpty()) {
            "Aucun scan enregistré dans cette session."
        } else {
            entries.joinToString("\n\n──────────────────\n\n") { it.formatBlock() }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Historique & OCR brut (${entries.size}/20)")
            .setMessage(message)
            .setNeutralButton("Vider") { _, _ ->
                ScanHistoryStore.clear()
                Toast.makeText(this, "Historique vidé.", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Fermer", null)
            .show()
    }

    private fun runRuleSimulation() {
        val sample = ScanFrameData(
            isUltraBonanzaActive = prefs.isForceUltraBonanza(),
            isPvpPriority = prefs.isPvpPriorityMode(),
            character = CharacterSnapshot(name = "Goku SSJ (Test)", role = CharacterRole.MELEE),
            equipmentName = "Équipement Unique Test!",
            equipmentCategory = EquipmentCategory.UNIQUE,
            currentRank = EquipmentRank.S,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.2, 20.0),
                SlotState(2, SlotColor.GOLD, 16.0, 20.0),
                SlotState(3, SlotColor.GOLD, 17.5, 20.0, isTieredUniqueSlot3 = true)
            ),
            resources = ResourceStock(erasers = 120, zeni = 420_000_000L, souls = 2500, chronoCrystals = 4500),
            sharpnessScore = 120.0
        )
        val result = testEngine.evaluate(sample, prefs.loadThresholds())
        binding.tvLastReport.text = formatReport(result)
        Toast.makeText(this, "Simulation exécutée.", Toast.LENGTH_SHORT).show()
    }

    private fun formatReport(res: EvaluationResult): String = buildString {
        appendLine("Étape : ${res.step.labelFr}")
        appendLine("Cible : ${res.characterAndEquipSummary}")
        appendLine("Slots : ${res.slotsSummary}")
        appendLine("Stocks : ${res.resourcesSummary}")
        if (!res.alertReason.isNullOrBlank()) {
            appendLine("Alerte : ${res.alertReason}")
        }
        appendLine("Confirm. : ${if (res.needsConfirmation) "OUI" else "Non"}")
        append("Action : ${res.recommendedAction}")
        if (!res.roleAdvice.isNullOrBlank()) {
            append("\nConseil : ${res.roleAdvice}")
        }
    }
}
