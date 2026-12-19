package com.dbl.equipscanner.engine

import com.dbl.equipscanner.model.ActionButton
import com.dbl.equipscanner.model.EvaluationResult
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.ScanStep
import com.dbl.equipscanner.model.ScreenKind

data class GridScanConfig(
    val startXNorm: Float = 0.14f,
    val endXNorm: Float = 0.86f,
    val startYNorm: Float = 0.30f,
    val endYNorm: Float = 0.72f,
    val cols: Int = 5,
    val rows: Int = 3,
    val actionDelayMs: Long = 1600L,
    val maxPages: Int = 10
)

sealed class AutoAction {
    data class Tap(val x: Int, val y: Int, val label: String) : AutoAction()
    data class Swipe(
        val startX: Int,
        val startY: Int,
        val endX: Int,
        val endY: Int,
        val durationMs: Long,
        val label: String
    ) : AutoAction()
    data class Wait(val reason: String) : AutoAction()
    data class Stop(val reason: String, val isCompleted: Boolean = false) : AutoAction()
}

/**
 * Machine à états pure Kotlin pilotant le parcours de toute la boîte d'équipements
 * et l'amélioration sécurisée vers Z / Z+ / Divin.
 *
 * Règles de sécurité absolues avant CHAQUE geste :
 * - Jamais de dépense de Cristaux du temps (STOP immédiat ou Annuler)
 * - Jamais de vente sans validation humaine
 * - Arrêt immédiat sur seuils bas (gommes, zénis, âmes), boîte pleine, erreur réseau > 15s,
 *   capture floue / pop-up bloquant, ou palier de 50 tentatives.
 * - Zéro gomme sur Slot 1 vert (retour liste pour passer à la pièce suivante).
 */
class AutoUpgradePlanner {

    private var gridIndex = 0
    private var pagesScanned = 0
    private var lastActionAtMs = 0L
    private var currentEquipmentUpgradesDone = 0
    private var skippedCount = 0
    private var upgradedCount = 0
    private var lastOpenedBoxOcrHash: Int? = null
    private var unchangedPageStreak = 0

    fun reset() {
        gridIndex = 0
        pagesScanned = 0
        lastActionAtMs = 0L
        currentEquipmentUpgradesDone = 0
        skippedCount = 0
        upgradedCount = 0
        lastOpenedBoxOcrHash = null
        unchangedPageStreak = 0
    }

    fun statsLabel(): String = "Amél.: $upgradedCount · Ign.: $skippedCount · Page: ${pagesScanned + 1}"

    fun nextAction(
        frame: ScanFrameData,
        eval: EvaluationResult,
        slotCentersPx: Map<Int, Pair<Int, Int>>,
        grid: GridScanConfig = GridScanConfig(),
        maxUpgradesPerEquipment: Int = 25
    ): AutoAction {
        // 1. Cadence prudente pour laisser les animations du jeu se terminer proprement
        if (lastActionAtMs > 0L && frame.timestampMs - lastActionAtMs < grid.actionDelayMs) {
            return AutoAction.Wait("Attente animation (${grid.actionDelayMs}ms)")
        }

        // 2. Arrêts critiques absolus (aucun tap d'amélioration autorisé)
        if (frame.isChronoSpendPrompt) {
            val cancel = frame.detectedButtons[ActionButton.CANCEL]
            if (cancel != null) {
                markAction(frame.timestampMs)
                return AutoAction.Stop("Proposition Cristaux du temps — STOP (aucun CC dépensé)")
            }
            return AutoAction.Stop("Proposition Cristaux du temps — STOP immédiat")
        }

        if (frame.isSellDialogVisible) {
            return AutoAction.Stop("Vente détectée — STOP pour validation manuelle")
        }
        if (frame.isBoxFull) {
            return AutoAction.Stop("Boîte d'équipements pleine — STOP")
        }
        if (eval.step == ScanStep.PAUSE) {
            return AutoAction.Stop(eval.alertReason ?: "Pause sécurité déclenchée")
        }
        if (eval.step == ScanStep.STOP_UNCERTAIN) {
            return AutoAction.Stop(eval.alertReason ?: "Écran flou ou pop-up bloquant")
        }

        // 3. Logique selon l'écran détecté par OCR
        return when (frame.screenKind) {
            ScreenKind.EQUIPMENT_BOX -> handleEquipmentBox(frame, grid)
            ScreenKind.EQUIPMENT_DETAIL -> handleEquipmentDetail(frame, eval, slotCentersPx, maxUpgradesPerEquipment)
            ScreenKind.REUPGRADE_SCREEN -> handleReupgradeScreen(frame, eval)
            ScreenKind.POPUP -> AutoAction.Stop("Fenêtre contextuelle bloquante détectée")
            ScreenKind.UNKNOWN -> AutoAction.Wait("Écran non reconnu — ouvrir la boîte ou une fiche équipement")
        }
    }

    private fun handleEquipmentBox(frame: ScanFrameData, grid: GridScanConfig): AutoAction {
        val cellsPerPage = (grid.cols * grid.rows).coerceAtLeast(1)
        val w = frame.screenWidth.coerceAtLeast(1)
        val h = frame.screenHeight.coerceAtLeast(1)

        if (gridIndex >= cellsPerPage) {
            val currentHash = frame.rawOcrText.trim().hashCode()
            if (lastOpenedBoxOcrHash == currentHash) {
                unchangedPageStreak++
            } else {
                unchangedPageStreak = 0
                lastOpenedBoxOcrHash = currentHash
            }

            if (unchangedPageStreak >= 2 || pagesScanned + 1 >= grid.maxPages) {
                return AutoAction.Stop(
                    "Parcours terminé ($upgradedCount améliorés, $skippedCount ignorés)",
                    isCompleted = true
                )
            }

            gridIndex = 0
            pagesScanned++
            val midX = (w * 0.5f).toInt()
            val startY = (h * grid.endYNorm).toInt()
            val endY = (h * grid.startYNorm).toInt()
            markAction(frame.timestampMs)
            return AutoAction.Swipe(midX, startY, midX, endY, 450L, "Défiler page suivante")
        }

        val col = gridIndex % grid.cols
        val row = gridIndex / grid.cols
        val xNorm = if (grid.cols > 1) {
            grid.startXNorm + (grid.endXNorm - grid.startXNorm) * (col.toFloat() / (grid.cols - 1))
        } else {
            (grid.startXNorm + grid.endXNorm) / 2f
        }
        val yNorm = if (grid.rows > 1) {
            grid.startYNorm + (grid.endYNorm - grid.startYNorm) * (row.toFloat() / (grid.rows - 1))
        } else {
            (grid.startYNorm + grid.endYNorm) / 2f
        }

        val tapX = (xNorm * w).toInt().coerceIn(1, w - 1)
        val tapY = (yNorm * h).toInt().coerceIn(1, h - 1)
        gridIndex++
        currentEquipmentUpgradesDone = 0
        markAction(frame.timestampMs)
        return AutoAction.Tap(tapX, tapY, "Ouvrir équipement #$gridIndex (page ${pagesScanned + 1})")
    }

    private fun handleEquipmentDetail(
        frame: ScanFrameData,
        eval: EvaluationResult,
        slotCentersPx: Map<Int, Pair<Int, Int>>,
        maxUpgradesPerEquipment: Int
    ): AutoAction {
        // Si gomme dorée recommandée -> demander confirmation humaine avant dépense rare
        if (eval.useGoldenEraser) {
            return AutoAction.Stop(
                "Équipement quasi max (< 3%) — confirmer manuellement la gomme dorée"
            )
        }

        // Si pièce non éligible (Slot 1 vert, objectif déjà atteint, éveillé or faible) -> passer à la suivante
        val shouldSkip = !eval.isSafeToProceed || currentEquipmentUpgradesDone >= maxUpgradesPerEquipment
        if (shouldSkip) {
            val backBtn = frame.detectedButtons[ActionButton.BACK]
                ?: frame.detectedButtons[ActionButton.CLOSE]
            skippedCount++
            markAction(frame.timestampMs)
            return if (backBtn != null) {
                AutoAction.Tap(backBtn.centerX, backBtn.centerY, "Passer (retour liste)")
            } else {
                // Zone retour standard en haut à gauche
                AutoAction.Tap(
                    (frame.screenWidth * 0.08f).toInt(),
                    (frame.screenHeight * 0.06f).toInt(),
                    "Passer (retour haut-gauche)"
                )
            }
        }

        val targetSlot = eval.targetSlotIndex ?: 2
        val buttons = frame.detectedButtons

        // Déblocage prioritaire S2 / S3
        val unlockBtn = buttons[ActionButton.UNLOCK_SLOT]
        if (unlockBtn != null && eval.recommendedAction.startsWith("Débloquer")) {
            markAction(frame.timestampMs)
            return AutoAction.Tap(unlockBtn.centerX, unlockBtn.centerY, "Débloquer Slot $targetSlot")
        }

        // Amélioration sécurisée si proche du plafond
        if (eval.useSecureUpgrade) {
            val secureBtn = buttons[ActionButton.SECURE_UPGRADE]
            if (secureBtn != null) {
                currentEquipmentUpgradesDone++
                upgradedCount++
                markAction(frame.timestampMs)
                return AutoAction.Tap(secureBtn.centerX, secureBtn.centerY, "Sécurisée Slot $targetSlot")
            }
        }

        // Bouton Re-améliorer / Améliorer détecté par OCR
        val enhanceBtn = buttons[ActionButton.REUPGRADE] ?: buttons[ActionButton.ENHANCE]
        if (enhanceBtn != null) {
            currentEquipmentUpgradesDone++
            upgradedCount++
            markAction(frame.timestampMs)
            return AutoAction.Tap(enhanceBtn.centerX, enhanceBtn.centerY, "Améliorer Slot $targetSlot")
        }

        // Sinon appuyer directement sur la pastille S2/S3 calibrée pour ouvrir le menu d'amélioration
        val slotCenter = slotCentersPx[targetSlot]
        if (slotCenter != null) {
            markAction(frame.timestampMs)
            return AutoAction.Tap(slotCenter.first, slotCenter.second, "Sélectionner Slot $targetSlot")
        }

        return AutoAction.Wait("Bouton Améliorer non trouvé — vérifier la mire S1/S2/S3")
    }

    private fun handleReupgradeScreen(frame: ScanFrameData, eval: EvaluationResult): AutoAction {
        if (eval.useGoldenEraser) {
            return AutoAction.Stop("Gomme dorée recommandée — validation manuelle requise")
        }

        val buttons = frame.detectedButtons
        if (eval.useSecureUpgrade) {
            val secure = buttons[ActionButton.SECURE_UPGRADE]
            if (secure != null) {
                markAction(frame.timestampMs)
                return AutoAction.Tap(secure.centerX, secure.centerY, "Choisir Amélioration sécurisée")
            }
        }

        val confirm = buttons[ActionButton.CONFIRM] ?: buttons[ActionButton.REUPGRADE]
        if (confirm != null) {
            currentEquipmentUpgradesDone++
            upgradedCount++
            markAction(frame.timestampMs)
            return AutoAction.Tap(confirm.centerX, confirm.centerY, "Confirmer relance")
        }

        return AutoAction.Wait("Bouton Confirmer non visible sur l'écran de relance")
    }

    private fun markAction(nowMs: Long) {
        lastActionAtMs = nowMs
    }
}
