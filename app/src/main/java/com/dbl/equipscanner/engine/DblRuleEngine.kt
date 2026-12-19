package com.dbl.equipscanner.engine

import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.EquipmentCategory
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.EvaluationResult
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.ScanStep
import com.dbl.equipscanner.model.SafetyThresholds
import com.dbl.equipscanner.model.SlotColor
import com.dbl.equipscanner.model.SlotState

/**
 * Moteur de règles pur Kotlin implémentant sans exception le plan validé :
 * - Arrêt sur capture floue / pop-up / incertitude
 * - Interdiction absolue de dépenser des Cristaux du temps
 * - Blocage des gommes sur Slot 1 vert (sauf unique validé en liste blanche)
 * - Seuils de pause (gommes, zénis, âmes, boîte pleine, erreur réseau > 15s, vente)
 * - Déblocage S2/S3, ciblage du slot le plus faible, palier rouge S3 unique
 * - Amélioration sécurisée (85–90 %) et gomme dorée (< 3 % du max)
 * - Priorisation Ultra Bonanza vs hors événement
 */
class DblRuleEngine {

    private var networkErrorStartedAtMs: Long? = null

    fun resetTimers() {
        networkErrorStartedAtMs = null
    }

    fun evaluate(
        frame: ScanFrameData,
        thresholds: SafetyThresholds = SafetyThresholds()
    ): EvaluationResult {
        val targetRank = computeTargetRank(frame, thresholds)
        val charEquipSummary = buildCharEquipSummary(frame)
        val slotsSummary = buildSlotsSummary(frame, targetRank)
        val resourcesSummary = frame.resources.formatShort()
        val roleAdvice = buildRoleAdvice(frame)

        // 0. Suivi de la durée d'erreur réseau
        if (frame.hasNetworkError) {
            val startedAt = networkErrorStartedAtMs ?: frame.timestampMs.also {
                networkErrorStartedAtMs = it
            }
            val elapsedSec = (frame.timestampMs - startedAt) / 1000L
            if (elapsedSec >= thresholds.maxNetworkErrorSeconds) {
                return pause(
                    targetRank = targetRank,
                    charEquipSummary = charEquipSummary,
                    slotsSummary = slotsSummary,
                    resourcesSummary = resourcesSummary,
                    roleAdvice = roleAdvice,
                    reason = "Erreur réseau > ${thresholds.maxNetworkErrorSeconds}s (${elapsedSec}s)",
                    action = "STOP : vérifier la connexion puis relancer le scan."
                )
            }
        } else {
            networkErrorStartedAtMs = null
        }

        // 1. Interdiction absolue : proposition de dépense de Cristaux du temps
        if (frame.isChronoSpendPrompt) {
            return pause(
                targetRank = targetRank,
                charEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                reason = "Proposition de Cristaux du temps détectée (interdit)",
                action = "Annuler immédiatement — aucun CC ne doit être dépensé."
            )
        }

        // 2. Arrêt sur capture floue ou pop-up bloquant
        if (frame.isBlurry || frame.hasBlockingPopup) {
            val cause = when {
                frame.isBlurry && frame.hasBlockingPopup -> "Image floue + fenêtre contextuelle"
                frame.isBlurry -> "Image floue (netteté ${frame.sharpnessScore.toInt()})"
                else -> "Fenêtre contextuelle / pop-up détecté"
            }
            return EvaluationResult(
                step = ScanStep.STOP_UNCERTAIN,
                targetRank = targetRank,
                needsConfirmation = true,
                alertReason = cause,
                recommendedAction = "Fermer le pop-up / stabiliser l'écran et refaire un scan.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        // 3. Garde-fous de pause : boîte pleine, vente, seuils ressources
        if (frame.isBoxFull) {
            return pause(
                targetRank, charEquipSummary, slotsSummary, resourcesSummary, roleAdvice,
                reason = "Boîte d'équipements pleine",
                action = "Libérer manuellement la boîte (ne pas agrandir avec des CC)."
            )
        }
        if (frame.isSellDialogVisible) {
            return pause(
                targetRank, charEquipSummary, slotsSummary, resourcesSummary, roleAdvice,
                reason = "Vente d'équipement détectée",
                action = "Vérifier manuellement avant de confirmer la vente."
            )
        }

        val lowResources = collectLowResourceAlerts(frame, thresholds)
        if (lowResources.isNotEmpty()) {
            return pause(
                targetRank, charEquipSummary, slotsSummary, resourcesSummary, roleAdvice,
                reason = "Seuil bas : ${lowResources.joinToString(", ")}",
                action = "Mettre en pause et confirmer avant de dépenser davantage."
            )
        }

        // 4. Erreur réseau récente (< 15s) : avertir sans bloquer définitivement
        if (frame.hasNetworkError) {
            val elapsedSec = networkErrorStartedAtMs?.let { (frame.timestampMs - it) / 1000L } ?: 0L
            return EvaluationResult(
                step = ScanStep.DIAGNOSTIC,
                targetRank = targetRank,
                needsConfirmation = false,
                alertReason = "Instabilité réseau (${elapsedSec}s/${thresholds.maxNetworkErrorSeconds}s)",
                recommendedAction = "Attendre le rétablissement réseau avant la prochaine tentative.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        // 5. Contrôle Slot 1 (pas de gommes sur vert, boucle sérieuse réservée à or/rouge)
        val slot1 = frame.slots.firstOrNull { it.index == 1 } ?: SlotState(1)
        val slot2 = frame.slots.firstOrNull { it.index == 2 } ?: SlotState(2)
        val slot3 = frame.slots.firstOrNull { it.index == 3 } ?: SlotState(3)

        if (slot1.color == SlotColor.UNKNOWN) {
            return EvaluationResult(
                step = ScanStep.DIAGNOSTIC,
                targetRank = targetRank,
                needsConfirmation = false,
                alertReason = "Slot 1 non identifié",
                recommendedAction = "Ouvrir la fiche d'un équipement (calibrer la zone si besoin).",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        val isWhitelistedUnique = frame.equipmentCategory == EquipmentCategory.UNIQUE &&
            frame.equipmentName != null &&
            thresholds.whitelistedGreenSlot1Names.any {
                frame.equipmentName.lowercase().contains(it)
            }

        if (slot1.color == SlotColor.GREEN && !isWhitelistedUnique) {
            return EvaluationResult(
                step = ScanStep.SELECTION,
                targetRank = targetRank,
                needsConfirmation = true,
                alertReason = "Slot 1 vert — gommes interdites",
                recommendedAction = "Ne pas améliorer : garder ou farmer un exemplaire avec Slot 1 or/rouge.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        val slot1Pct = slot1.fillPercent
        if (frame.equipmentCategory == EquipmentCategory.AWAKENED &&
            slot1.color == SlotColor.GOLD &&
            slot1Pct != null &&
            slot1Pct < thresholds.awakenedHighGoldPercent
        ) {
            return EvaluationResult(
                step = ScanStep.SELECTION,
                targetRank = targetRank,
                needsConfirmation = true,
                alertReason = "Éveillé Slot 1 or faible ($slot1Pct% < ${thresholds.awakenedHighGoldPercent}%)",
                recommendedAction = "Attendre un Slot 1 or élevé ou rouge avant d'investir des gommes.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        // 6. Étape 1 d'amélioration : débloquer Slots 2 et 3 d'abord
        if (!slot2.isUnlocked || slot2.color == SlotColor.LOCKED) {
            return EvaluationResult(
                step = ScanStep.UPGRADE,
                targetRank = targetRank,
                needsConfirmation = false,
                recommendedAction = "Débloquer l'emplacement 2 en priorité.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = true,
                targetSlotIndex = 2
            )
        }
        if (!slot3.isUnlocked || slot3.color == SlotColor.LOCKED) {
            return EvaluationResult(
                step = ScanStep.UPGRADE,
                targetRank = targetRank,
                needsConfirmation = false,
                recommendedAction = "Débloquer l'emplacement 3 avant toute relance de gomme.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = true,
                targetSlotIndex = 3
            )
        }

        // 7. Hors Bonanza : limiter aux pièces prioritaires PvP
        if (!frame.isUltraBonanzaActive && !frame.isBonanzaActive && !frame.isPvpPriority) {
            return EvaluationResult(
                step = ScanStep.PAUSE,
                targetRank = targetRank,
                needsConfirmation = true,
                alertReason = "Hors Bonanza et pièce non prioritaire PvP",
                recommendedAction = "Économiser les gommes pour un Ultra Bonanza ou un équipement PvP.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        // 8. Cas particulier : emplacement 3 à paliers sur équipement unique -> viser rouge
        if (frame.equipmentCategory == EquipmentCategory.UNIQUE &&
            slot3.isTieredUniqueSlot3 &&
            slot3.color != SlotColor.RED
        ) {
            return EvaluationResult(
                step = ScanStep.UPGRADE,
                targetRank = targetRank,
                needsConfirmation = false,
                recommendedAction = if (frame.isUltraBonanzaActive) {
                    "Ultra Bonanza : relancer Slot 3 (unique) pour viser le palier ROUGE."
                } else {
                    "Relancer Slot 3 (unique) pour obtenir le palier ROUGE."
                },
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = true,
                targetSlotIndex = 3
            )
        }

        // 9. Sélection de l'emplacement améliorable (S2 ou S3) le plus faible
        val candidate = chooseWeakestSlot(slot2, slot3)
        val pct = candidate.fillPercent
        val gapFromMaxPct = candidate.fillRatio?.let { (1.0 - it) * 100.0 }

        val bonanzaTag = when {
            frame.isUltraBonanzaActive -> " [Ultra Bonanza]"
            frame.isBonanzaActive -> " [Bonanza]"
            else -> ""
        }

        // Déjà au rang cible (ou mieux) avec S2/S3 rouges
        if (frame.currentRank.order >= targetRank.order &&
            slot2.color == SlotColor.RED && slot3.color == SlotColor.RED
        ) {
            return EvaluationResult(
                step = ScanStep.DIAGNOSTIC,
                targetRank = targetRank,
                needsConfirmation = false,
                recommendedAction = "Objectif atteint (${frame.currentRank.labelFr}). Passer à l'équipement suivant.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = false
            )
        }

        if (gapFromMaxPct != null && gapFromMaxPct > 0.0 && gapFromMaxPct <= thresholds.goldenGuaranteeGapPercent) {
            return EvaluationResult(
                step = ScanStep.UPGRADE,
                targetRank = targetRank,
                needsConfirmation = true,
                alertReason = "À ${"%.1f".format(gapFromMaxPct)}% du max sur S${candidate.index}",
                recommendedAction = "Utiliser une boule de gomme DORÉE (garantie) sur Slot ${candidate.index}$bonanzaTag.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = true,
                targetSlotIndex = candidate.index,
                useSecureUpgrade = true,
                useGoldenEraser = true
            )
        }

        if (pct != null && pct >= thresholds.secureUpgradeStartPercent) {
            return EvaluationResult(
                step = ScanStep.UPGRADE,
                targetRank = targetRank,
                needsConfirmation = false,
                recommendedAction = "Passer en amélioration SÉCURISÉE sur Slot ${candidate.index} ($pct%)$bonanzaTag.",
                characterAndEquipSummary = charEquipSummary,
                slotsSummary = slotsSummary,
                resourcesSummary = resourcesSummary,
                roleAdvice = roleAdvice,
                isSafeToProceed = true,
                targetSlotIndex = candidate.index,
                useSecureUpgrade = true
            )
        }

        val actionPrefix = if (frame.isUltraBonanzaActive) {
            "Ultra Bonanza : pousser l'amélioration sur"
        } else {
            "Améliorer"
        }
        val pctLabel = pct?.let { " ($it%)" } ?: " (${candidate.color.labelFr})"
        val uniqueExceptionTag = if (slot1.color == SlotColor.GREEN && isWhitelistedUnique) {
            " [Exception Unique validée]"
        } else ""

        return EvaluationResult(
            step = ScanStep.UPGRADE,
            targetRank = targetRank,
            needsConfirmation = false,
            recommendedAction = "$actionPrefix Slot ${candidate.index}$pctLabel$uniqueExceptionTag.",
            characterAndEquipSummary = charEquipSummary,
            slotsSummary = slotsSummary,
            resourcesSummary = resourcesSummary,
            roleAdvice = roleAdvice,
            isSafeToProceed = true,
            targetSlotIndex = candidate.index
        )
    }

    private fun chooseWeakestSlot(slot2: SlotState, slot3: SlotState): SlotState {
        val r2 = slot2.fillRatio
        val r3 = slot3.fillRatio
        if (r2 != null && r3 != null) {
            return if (r2 <= r3) slot2 else slot3
        }
        // Fallback par couleur si l'OCR ne lit pas le pourcentage exact
        val score2 = colorStrength(slot2.color)
        val score3 = colorStrength(slot3.color)
        return if (score2 <= score3) slot2 else slot3
    }

    private fun colorStrength(color: SlotColor): Int = when (color) {
        SlotColor.LOCKED -> -1
        SlotColor.UNKNOWN -> 0
        SlotColor.GREEN -> 1
        SlotColor.GOLD -> 2
        SlotColor.RED -> 3
    }

    private fun collectLowResourceAlerts(
        frame: ScanFrameData,
        thresholds: SafetyThresholds
    ): List<String> {
        val alerts = mutableListOf<String>()
        frame.resources.erasers?.let {
            if (it < thresholds.minErasers) alerts.add("Gommes $it < ${thresholds.minErasers}")
        }
        frame.resources.zeni?.let {
            if (it < thresholds.minZeni) {
                alerts.add("Zénis ${it / 1_000_000}M < ${thresholds.minZeni / 1_000_000}M")
            }
        }
        frame.resources.souls?.let {
            if (it < thresholds.minSouls) alerts.add("Âmes $it < ${thresholds.minSouls}")
        }
        return alerts
    }

    private fun computeTargetRank(
        frame: ScanFrameData,
        thresholds: SafetyThresholds
    ): EquipmentRank {
        return when {
            frame.isPvpPriority -> thresholds.defaultPvpTargetRank
            frame.isUltraBonanzaActive -> EquipmentRank.Z_PLUS
            else -> thresholds.defaultSecondaryTargetRank
        }
    }

    private fun buildCharEquipSummary(frame: ScanFrameData): String {
        val charPart = buildString {
            append(frame.character.name ?: "Personnage ?")
            if (frame.character.role != CharacterRole.UNKNOWN) {
                append(" (${frame.character.role.labelFr})")
            }
            frame.character.zenkaiRank?.let { append(" Z$it") }
        }
        val equipPart = buildString {
            append(frame.equipmentName ?: "Équipement ?")
            if (frame.equipmentCategory != EquipmentCategory.UNKNOWN) {
                append(" [${frame.equipmentCategory.labelFr}]")
            }
        }
        return "$charPart | $equipPart"
    }

    private fun buildSlotsSummary(frame: ScanFrameData, targetRank: EquipmentRank): String {
        val s = (1..3).joinToString(" · ") { idx ->
            (frame.slots.firstOrNull { it.index == idx } ?: SlotState(idx)).formatShort()
        }
        return "$s → ${frame.currentRank.labelFr} / visé ${targetRank.labelFr}"
    }

    private fun buildRoleAdvice(frame: ScanFrameData): String? {
        if (frame.character.role == CharacterRole.UNKNOWN) return null
        val base = "Rôle ${frame.character.role.labelFr} : ${frame.character.role.priorityStatsFr}"
        return if (frame.teamHasHighBaseBonus && !frame.hasPureStat) {
            "$base — ajouter au moins 1 stat PURE."
        } else {
            base
        }
    }

    private fun pause(
        targetRank: EquipmentRank,
        charEquipSummary: String,
        slotsSummary: String,
        resourcesSummary: String,
        roleAdvice: String?,
        reason: String,
        action: String
    ): EvaluationResult = EvaluationResult(
        step = ScanStep.PAUSE,
        targetRank = targetRank,
        needsConfirmation = true,
        alertReason = reason,
        recommendedAction = action,
        characterAndEquipSummary = charEquipSummary,
        slotsSummary = slotsSummary,
        resourcesSummary = resourcesSummary,
        roleAdvice = roleAdvice,
        isSafeToProceed = false
    )
}
