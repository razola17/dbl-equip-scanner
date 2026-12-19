package com.dbl.equipscanner.analysis

import com.dbl.equipscanner.model.ActionButton
import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.CharacterSnapshot
import com.dbl.equipscanner.model.EquipmentCategory
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.OcrLineBox
import com.dbl.equipscanner.model.ResourceStock
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.ScreenKind
import com.dbl.equipscanner.model.SlotColor
import com.dbl.equipscanner.model.SlotState
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Parseur OCR pur Kotlin (FR + EN) pour Dragon Ball Legends.
 * Gère les formats français/anglais, les suffixes abrégés (K / M / B / Md),
 * les alertes de sécurité, les couleurs/rôles/tags et les plages de stats.
 */
object DblOcrParser {

    private val ERASER_REGEX = Regex(
        """(?:gommes?|slot\s*removers?)\s*[:\-]?\s*([0-9][0-9\s.,]{0,7}\s*[kmb]?)""",
        RegexOption.IGNORE_CASE
    )
    private val ZENI_REGEX = Regex(
        """(?:z[eé]nis?|zeni)\s*[:\-]?\s*([0-9][0-9\s.,]{0,14}\s*(?:md|m|b|k)?)""",
        RegexOption.IGNORE_CASE
    )
    private val SOULS_REGEX = Regex(
        """(?:[aâ]mes?|souls?)\s*[:\-]?\s*([0-9][0-9\s.,]{0,8}\s*[kmb]?)""",
        RegexOption.IGNORE_CASE
    )
    private val CHRONO_REGEX = Regex(
        """(?:cristaux(?:\s+du\s+temps)?|chrono\s*crystals?|cc)\s*[:\-]?\s*([0-9][0-9\s.,]{0,8}\s*[kmb]?)""",
        RegexOption.IGNORE_CASE
    )

    // Ex: "+14.20% / 18.00%" ou "14,20% - 18,00%" ou "14.20 / 18.00%"
    private val STAT_RANGE_REGEX = Regex(
        """([0-9]{1,2}[.,][0-9]{1,2})\s*%?\s*(?:/|sur|of|\-|–|~)\s*([0-9]{1,2}[.,][0-9]{1,2})\s*%?""",
        RegexOption.IGNORE_CASE
    )

    private val EXPLICIT_RANK_REGEX = Regex(
        """(?:rang|rank|grade|raret[eé])\s*[:\-]?\s*(divin|godly|z\+|z|s|a|b|c|d)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ZENKAI_REGEX = Regex("""zenkai\s*(?:[ivx]+|([1-7]))""", RegexOption.IGNORE_CASE)
    private val STARS_REGEX = Regex("""(1[0-4]|[1-9])\s*(?:★|etoiles?|étoiles?|stars?)""", RegexOption.IGNORE_CASE)

    private val KNOWN_TAGS = listOf(
        "Saiyan", "Métis", "Hybrid", "Dieu Ki", "God Ki", "Futur", "Future",
        "Fusion", "Tournoi du Pouvoir", "Universe Rep", "Régénération", "Regen",
        "Cybernétique", "Android", "Lignée maléfique", "Lineage of Evil",
        "Sagas des Films", "Movies", "GT", "Famille Goku", "Son Family", "Famille Vegeta"
    )

    fun parse(
        rawText: String,
        detectedSlotColors: List<SlotColor> = listOf(SlotColor.UNKNOWN, SlotColor.UNKNOWN, SlotColor.UNKNOWN),
        sharpnessScore: Double = 100.0,
        blurThreshold: Double = 28.0,
        forceUltraBonanza: Boolean = false,
        pvpPriorityMode: Boolean = true,
        timestampMs: Long = System.currentTimeMillis(),
        lineBoxes: List<OcrLineBox> = emptyList(),
        screenWidth: Int = 1080,
        screenHeight: Int = 2400
    ): ScanFrameData {
        val text = rawText.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val lower = text.lowercase(Locale.FRENCH)

        val isUltraBonanza = forceUltraBonanza ||
            lower.contains("ultra bonanza") ||
            lower.contains("ultra-bonanza")
        val isBonanza = isUltraBonanza || lower.contains("bonanza")

        // Ignorer notre propre écran de configuration pour éviter de faux arrêts "CC/Vente"
        val isOwnAppScreen = containsAny(
            lower,
            "dbl auto équipements",
            "dbl auto equipements",
            "dbl equip scanner",
            "démarrage en 3 étapes",
            "demarrage en 3 etapes",
            "réglages avancés",
            "reglages avances",
            "autoriser la barre flottante",
            "autoriser les clics automatiques"
        )
        if (isOwnAppScreen) {
            return ScanFrameData(
                timestampMs = timestampMs,
                isBlurry = false,
                hasBlockingPopup = false,
                screenKind = ScreenKind.UNKNOWN,
                rawOcrText = OWN_APP_MARKER,
                sharpnessScore = sharpnessScore,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
        }

        val hasNetworkError = containsAny(
            lower,
            "erreur de connexion",
            "erreur réseau",
            "erreur reseau",
            "erreur communication",
            "communication error",
            "connection error",
            "retry",
            "réessayer",
            "reessayer"
        )

        val isBoxFull = containsAny(
            lower,
            "limite atteinte",
            "boîte pleine",
            "boite pleine",
            "équipements plein",
            "equipements plein",
            "equipment limit",
            "box is full",
            "no space",
            "plus de place"
        )

        val isSellDialog = containsAny(
            lower,
            "vendre cet équipement",
            "vendre ces équipements",
            "confirmer la vente",
            "sell equipment",
            "sell selected"
        )

        val isChronoPrompt = containsAny(
            lower,
            "utiliser des cristaux",
            "dépenser des cristaux",
            "depenser des cristaux",
            "use chrono",
            "chrono crystals to",
            "agrandir l'espace",
            "expand equipment"
        ) && !containsAny(lower, "obtenir des cristaux", "get chrono")

        val hasBlockingPopup = hasNetworkError || isBoxFull || isSellDialog || isChronoPrompt ||
            containsAny(
                lower,
                "erreur inconnue",
                "maintenance",
                "session expirée",
                "session expiree",
                "session expired",
                "retour au titre"
            )

        val category = detectCategory(lower)
        val rank = detectRank(text, lower)
        val resources = ResourceStock(
            erasers = extractQuantity(ERASER_REGEX, text)?.toInt(),
            zeni = extractQuantity(ZENI_REGEX, text),
            souls = extractQuantity(SOULS_REGEX, text)?.toInt(),
            chronoCrystals = extractQuantity(CHRONO_REGEX, text)?.toInt()
        )

        val statRanges = STAT_RANGE_REGEX.findAll(text)
            .mapNotNull { m ->
                val cur = m.groupValues[1].replace(',', '.').toDoubleOrNull()
                val max = m.groupValues[2].replace(',', '.').toDoubleOrNull()
                if (cur != null && max != null && max > 0.0 && cur <= max * 1.05) {
                    cur to max
                } else null
            }
            .toList()

        val lockedSlot2 = containsAny(lower, "emplacement 2 verrouillé", "slot 2 locked", "débloquer 2")
        val lockedSlot3 = containsAny(lower, "emplacement 3 verrouillé", "slot 3 locked", "débloquer 3")

        val slots = (1..3).map { index ->
            val color = detectedSlotColors.getOrElse(index - 1) { SlotColor.UNKNOWN }
            val range = statRanges.getOrNull(index - 1)
            val isLocked = when (index) {
                2 -> lockedSlot2 || color == SlotColor.LOCKED
                3 -> lockedSlot3 || color == SlotColor.LOCKED
                else -> false
            }
            SlotState(
                index = index,
                color = if (isLocked) SlotColor.LOCKED else color,
                currentValue = range?.first,
                maxValue = range?.second,
                isUnlocked = !isLocked,
                isTieredUniqueSlot3 = index == 3 && category == EquipmentCategory.UNIQUE
            )
        }

        val role = detectRole(lower)
        val zenkaiRank = ZENKAI_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val stars = STARS_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val charColor = detectElementColor(lower)
        val tags = KNOWN_TAGS.filter { lower.contains(it.lowercase(Locale.FRENCH)) }
        val hasPureStat = containsAny(lower, "pure", "pures", "par membre", "per battle member")
        val detectedButtons = detectActionButtons(lineBoxes)
        val screenKind = detectScreenKind(lower, hasBlockingPopup, detectedButtons)

        return ScanFrameData(
            timestampMs = timestampMs,
            isBlurry = sharpnessScore < blurThreshold,
            hasBlockingPopup = hasBlockingPopup,
            hasNetworkError = hasNetworkError,
            isBoxFull = isBoxFull,
            isSellDialogVisible = isSellDialog,
            isChronoSpendPrompt = isChronoPrompt,
            isBonanzaActive = isBonanza,
            isUltraBonanzaActive = isUltraBonanza,
            isPvpPriority = pvpPriorityMode,
            hasPureStat = hasPureStat,
            teamHasHighBaseBonus = false,
            character = CharacterSnapshot(
                name = extractLikelyTitle(rawText),
                color = charColor,
                role = role,
                stars = stars,
                zenkaiRank = zenkaiRank,
                tags = tags
            ),
            equipmentName = extractEquipmentName(rawText),
            equipmentCategory = category,
            currentRank = rank,
            slots = slots,
            resources = resources,
            rawOcrText = rawText,
            sharpnessScore = sharpnessScore,
            screenKind = screenKind,
            detectedButtons = detectedButtons,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
    }

    private fun detectActionButtons(lineBoxes: List<OcrLineBox>): Map<ActionButton, OcrLineBox> {
        val map = mutableMapOf<ActionButton, OcrLineBox>()
        for (box in lineBoxes) {
            val l = box.text.trim().lowercase(Locale.FRENCH)
            if (l.isEmpty() || l.length > 34) continue
            when {
                containsAny(l, "amélioration sécurisée", "amelioration securisee", "secure upgrade", "garantie", "guaranteed") ->
                    map.putIfAbsent(ActionButton.SECURE_UPGRADE, box)
                containsAny(l, "gomme dorée", "gomme doree", "golden eraser", "slot remover") ->
                    map.putIfAbsent(ActionButton.GOLDEN_ERASER, box)
                containsAny(l, "re-améliorer", "reaméliorer", "reameliorer", "re-renforcer", "tout relancer", "relancer", "reupgrade", "re-upgrade", "batch") ->
                    map.putIfAbsent(ActionButton.REUPGRADE, box)
                containsAny(l, "débloquer", "debloquer", "unlock") ->
                    map.putIfAbsent(ActionButton.UNLOCK_SLOT, box)
                containsAny(l, "améliorer", "ameliorer", "renforcer", "enhance", "upgrade") ->
                    map.putIfAbsent(ActionButton.ENHANCE, box)
                containsAny(l, "annuler", "cancel", "non", "no") ->
                    map.putIfAbsent(ActionButton.CANCEL, box)
                containsAny(l, "confirmer", "valider", "confirm", "exécuter", "executer", "ok", "oui", "yes") ->
                    map.putIfAbsent(ActionButton.CONFIRM, box)
                containsAny(l, "fermer", "close") ->
                    map.putIfAbsent(ActionButton.CLOSE, box)
                containsAny(l, "retour", "back") ->
                    map.putIfAbsent(ActionButton.BACK, box)
            }
        }
        return map
    }

    private fun detectScreenKind(
        lower: String,
        hasBlockingPopup: Boolean,
        buttons: Map<ActionButton, OcrLineBox>
    ): ScreenKind = when {
        hasBlockingPopup -> ScreenKind.POPUP
        containsAny(lower, "re-améliorer", "reameliorer", "re-renforcer", "reupgrade", "re-upgrade", "taux de réussite", "amélioration sécurisée", "amelioration securisee", "secure upgrade", "gommes utilisées", "tout relancer", "lot") ->
            ScreenKind.REUPGRADE_SCREEN
        containsAny(lower, "emplacement 1", "emplacement 2", "emplacement 3", "slot 1", "slot 2", "slot 3", "attribut", "effet") ||
            (ActionButton.REUPGRADE in buttons || ActionButton.ENHANCE in buttons) ->
            ScreenKind.EQUIPMENT_DETAIL
        containsAny(lower, "liste d'équipements", "liste d’équipements", "équipements", "equipements", "équip.", "equip.", "equipments", "equipment", "trier", "filtrer", "filter", "sort", "capacité", "capacity") ->
            ScreenKind.EQUIPMENT_BOX
        else -> ScreenKind.UNKNOWN
    }

    const val OWN_APP_MARKER = "__OWN_APP_SCREEN__"

    /**
     * Extrait une quantité en gérant les séparateurs de milliers FR/EN
     * et les suffixes abrégés K (10^3), M (10^6), B/Md (10^9).
     */
    internal fun parseQuantityToken(raw: String): Long? {
        val cleaned = raw.trim().lowercase(Locale.FRENCH)
        if (cleaned.isEmpty()) return null

        val suffixMatch = Regex("""(md|m|b|k)$""").find(cleaned)
        val multiplier = when (suffixMatch?.value) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b", "md" -> 1_000_000_000.0
            else -> 1.0
        }

        val numPart = if (suffixMatch != null) {
            cleaned.removeSuffix(suffixMatch.value).trim()
        } else {
            cleaned
        }

        if (multiplier > 1.0) {
            // Avec suffixe, "." ou "," est un séparateur décimal (ex: 1,5M ou 2.3B)
            val normalized = numPart.replace(" ", "").replace(',', '.')
            return normalized.toDoubleOrNull()?.let { (it * multiplier).roundToLong() }
        }

        // Sans suffixe, supprimer espaces/points/virgules utilisés comme séparateurs de milliers
        val digitsOnly = numPart.replace(Regex("[\\s.,]"), "")
        return digitsOnly.toLongOrNull()
    }

    private fun extractQuantity(regex: Regex, text: String): Long? {
        val raw = regex.find(text)?.groupValues?.getOrNull(1) ?: return null
        return parseQuantityToken(raw)
    }

    private fun detectCategory(lower: String): EquipmentCategory = when {
        containsAny(lower, "éveillé", "eveille", "awakened") -> EquipmentCategory.AWAKENED
        containsAny(lower, "unique", "platine", "platinum") -> EquipmentCategory.UNIQUE
        containsAny(lower, "argent", "silver") -> EquipmentCategory.SILVER
        containsAny(lower, "standard", "bronze") -> EquipmentCategory.STANDARD
        containsAny(lower, "or ", "gold") -> EquipmentCategory.GOLD
        else -> EquipmentCategory.UNKNOWN
    }

    private fun detectRank(text: String, lower: String): EquipmentRank {
        if (lower.contains("divin") || lower.contains("godly")) return EquipmentRank.GODLY
        if (lower.contains("z+")) return EquipmentRank.Z_PLUS

        val token = EXPLICIT_RANK_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: return EquipmentRank.UNKNOWN
        return when (token.lowercase(Locale.FRENCH)) {
            "divin", "godly" -> EquipmentRank.GODLY
            "z+" -> EquipmentRank.Z_PLUS
            "z" -> EquipmentRank.Z
            "s" -> EquipmentRank.S
            "a" -> EquipmentRank.A
            "b" -> EquipmentRank.B
            "c" -> EquipmentRank.C
            "d" -> EquipmentRank.D
            else -> EquipmentRank.UNKNOWN
        }
    }

    private fun detectRole(lower: String): CharacterRole = when {
        containsAny(lower, "physique", "melee") -> CharacterRole.MELEE
        containsAny(lower, "énergie", "energie", "ranged", "blast") -> CharacterRole.BLAST
        containsAny(lower, "défense", "defense") -> CharacterRole.DEFENSE
        containsAny(lower, "soutien", "support") -> CharacterRole.SUPPORT
        else -> CharacterRole.UNKNOWN
    }

    private fun detectElementColor(lower: String): String? = when {
        containsAny(lower, " rouge", " red", "\nred") -> "RED"
        containsAny(lower, " jaune", " yel", " yellow") -> "YEL"
        containsAny(lower, " violet", " pur", " purple") -> "PUR"
        containsAny(lower, " vert", " grn", " green") -> "GRN"
        containsAny(lower, " bleu", " blu", " blue") -> "BLU"
        else -> null
    }

    private fun extractLikelyTitle(rawText: String): String? {
        val lines = rawText.lines().map { it.trim() }.filter { it.length in 3..36 }
        return lines.firstOrNull { line ->
            val l = line.lowercase(Locale.FRENCH)
            !containsAny(l, "gomme", "zénis", "zeni", "âmes", "ames", "cristaux", "bonus", "emplacement", "slot", "bonanza")
        }
    }

    private fun extractEquipmentName(rawText: String): String? {
        val lines = rawText.lines().map { it.trim() }.filter { it.length in 4..44 }
        return lines.firstOrNull { line ->
            val l = line.lowercase(Locale.FRENCH)
            containsAny(l, "!", "…", "éveillé", "eveille", "unique", "awakened", "saiyan", "goku", "vegeta", "gohan", "frieza", "broly")
        }
    }

    private fun containsAny(text: String, vararg needles: String): Boolean {
        return needles.any { text.contains(it) }
    }
}
