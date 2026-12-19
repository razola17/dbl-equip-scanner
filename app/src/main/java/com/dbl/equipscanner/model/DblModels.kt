package com.dbl.equipscanner.model

enum class CharacterRole(val labelFr: String, val priorityStatsFr: String) {
    MELEE("Physique", "Att. physique pure/base, PV, Défenses"),
    BLAST("Énergie", "Att. énergie pure/base, Défenses"),
    DEFENSE("Défense", "PV, Défenses, Réduction dégâts"),
    SUPPORT("Soutien", "PV, Défenses, Vitesse pioche, Récup. ki"),
    UNKNOWN("Inconnu", "Vérifier fiche personnage")
}

enum class EquipmentCategory(val labelFr: String) {
    STANDARD("Standard"),
    SILVER("Argent"),
    GOLD("Or"),
    UNIQUE("Unique"),
    AWAKENED("Éveillé"),
    UNKNOWN("Inconnue")
}

enum class EquipmentRank(val labelFr: String, val order: Int) {
    UNKNOWN("?", -1),
    D("D", 0),
    C("C", 1),
    B("B", 2),
    A("A", 3),
    S("S", 4),
    Z("Z", 5),
    Z_PLUS("Z+", 6),
    GODLY("Divin", 7)
}

enum class SlotColor(val labelFr: String, val dot: String) {
    LOCKED("Verrouillé", "🔒"),
    GREEN("Vert", "🟢"),
    GOLD("Or", "🟡"),
    RED("Rouge", "🔴"),
    UNKNOWN("?", "⚪")
}

enum class ScanStep(val labelFr: String) {
    DIAGNOSTIC("Diagnostic"),
    SELECTION("Sélection"),
    UPGRADE("Amélioration"),
    PAUSE("Pause sécurité"),
    STOP_UNCERTAIN("Arrêt — capture douteuse")
}

enum class ScreenKind {
    EQUIPMENT_BOX,
    EQUIPMENT_DETAIL,
    REUPGRADE_SCREEN,
    POPUP,
    UNKNOWN
}

enum class ActionButton {
    ENHANCE,
    REUPGRADE,
    SECURE_UPGRADE,
    GOLDEN_ERASER,
    UNLOCK_SLOT,
    CONFIRM,
    CANCEL,
    CLOSE,
    BACK
}

data class OcrLineBox(
    val text: String,
    val centerX: Int,
    val centerY: Int
)

data class SlotState(
    val index: Int, // 1, 2, ou 3
    val color: SlotColor = SlotColor.UNKNOWN,
    val currentValue: Double? = null,
    val maxValue: Double? = null,
    val isUnlocked: Boolean = true,
    val isTieredUniqueSlot3: Boolean = false
) {
    val fillRatio: Double?
        get() = if (currentValue != null && maxValue != null && maxValue > 0.0) {
            (currentValue / maxValue).coerceIn(0.0, 1.0)
        } else null

    val fillPercent: Int?
        get() = fillRatio?.let { (it * 100.0).toInt() }

    fun formatShort(): String {
        val pct = fillPercent?.let { " $it%" } ?: ""
        return "S$index:${color.dot}$pct"
    }
}

data class ResourceStock(
    val erasers: Int? = null,          // Gommes (Slot Removers)
    val zeni: Long? = null,            // Zénis
    val souls: Int? = null,            // Âmes
    val chronoCrystals: Int? = null    // Cristaux du temps (lecture seule)
) {
    fun formatShort(): String {
        val g = erasers?.toString() ?: "?"
        val z = zeni?.let { "${it / 1_000_000}M" } ?: "?"
        val a = souls?.toString() ?: "?"
        val c = chronoCrystals?.toString() ?: "?"
        return "G:$g · Z:$z · Â:$a · CC:$c"
    }
}

data class CharacterSnapshot(
    val name: String? = null,
    val rarity: String? = null,
    val episode: String? = null,
    val color: String? = null,
    val role: CharacterRole = CharacterRole.UNKNOWN,
    val stars: Int? = null,
    val zenkaiRank: Int? = null,
    val tags: List<String> = emptyList()
)

data class ScanFrameData(
    val timestampMs: Long = System.currentTimeMillis(),
    val isBlurry: Boolean = false,
    val hasBlockingPopup: Boolean = false,
    val hasNetworkError: Boolean = false,
    val isBoxFull: Boolean = false,
    val isSellDialogVisible: Boolean = false,
    val isChronoSpendPrompt: Boolean = false,
    val isBonanzaActive: Boolean = false,
    val isUltraBonanzaActive: Boolean = false,
    val isPvpPriority: Boolean = false,
    val hasPureStat: Boolean = false,
    val teamHasHighBaseBonus: Boolean = false,
    val character: CharacterSnapshot = CharacterSnapshot(),
    val equipmentName: String? = null,
    val equipmentCategory: EquipmentCategory = EquipmentCategory.UNKNOWN,
    val currentRank: EquipmentRank = EquipmentRank.UNKNOWN,
    val slots: List<SlotState> = listOf(SlotState(1), SlotState(2), SlotState(3)),
    val resources: ResourceStock = ResourceStock(),
    val rawOcrText: String = "",
    val sharpnessScore: Double = 0.0,
    val screenKind: ScreenKind = ScreenKind.UNKNOWN,
    val detectedButtons: Map<ActionButton, OcrLineBox> = emptyMap(),
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400
)

data class SafetyThresholds(
    val minErasers: Int = 30,
    val minZeni: Long = 150_000_000L,
    val minSouls: Int = 500,
    val maxNetworkErrorSeconds: Long = 15L,
    val awakenedHighGoldPercent: Int = 90,
    val secureUpgradeStartPercent: Int = 85,
    val goldenGuaranteeGapPercent: Double = 3.0,
    val defaultPvpTargetRank: EquipmentRank = EquipmentRank.Z_PLUS,
    val defaultSecondaryTargetRank: EquipmentRank = EquipmentRank.Z,
    val whitelistedGreenSlot1Names: Set<String> = emptySet(),
    val scanIntervalMs: Long = 1200L,
    val blurThreshold: Double = 28.0
)

data class EvaluationResult(
    val step: ScanStep,
    val targetRank: EquipmentRank,
    val needsConfirmation: Boolean,
    val alertReason: String? = null,
    val recommendedAction: String,
    val characterAndEquipSummary: String,
    val slotsSummary: String,
    val resourcesSummary: String,
    val roleAdvice: String? = null,
    val isSafeToProceed: Boolean,
    val targetSlotIndex: Int? = null,
    val useSecureUpgrade: Boolean = false,
    val useGoldenEraser: Boolean = false
)
