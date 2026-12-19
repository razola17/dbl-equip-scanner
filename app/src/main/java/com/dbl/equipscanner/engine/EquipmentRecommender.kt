package com.dbl.equipscanner.engine

import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.CharacterSnapshot
import com.dbl.equipscanner.model.EquipmentCategory

enum class EquipStatTag {
    STRIKE_PURE,
    STRIKE_BASE,
    BLAST_PURE,
    BLAST_BASE,
    HP,
    STRIKE_DEF,
    BLAST_DEF,
    DAMAGE_REDUCTION,
    DRAW_SPEED,
    KI_RECOVERY
}

data class EquipmentBlueprint(
    val id: String,
    val name: String,
    val category: EquipmentCategory,
    val dedicatedCharacter: String? = null,
    val requiredTags: Set<String> = emptySet(),
    val requiredEpisode: String? = null,
    val requiredColor: String? = null,
    val requiredRole: CharacterRole? = null,
    val stats: Set<EquipStatTag>,
    val isRecent: Boolean = true
) {
    val hasPureStat: Boolean
        get() = EquipStatTag.STRIKE_PURE in stats || EquipStatTag.BLAST_PURE in stats
}

data class RecommendedEquipment(
    val blueprint: EquipmentBlueprint,
    val score: Int,
    val reason: String
)

/**
 * Moteur de recommandation Top 3 conforme à la Phase 2 du plan :
 * 1) Éligibilité stricte (tag, épisode, couleur, rôle, personnage dédié)
 * 2) Priorité : Unique dédié > Éveillé compatible > Récent à stats pures
 * 3) Pondération adaptée au rôle (Physique / Énergie / Défense / Soutien)
 * 4) Règle d'équilibre : conserver au moins 1 statistique pure si bonus de base équipe élevé
 */
class EquipmentRecommender {

    fun recommendTop3(
        character: CharacterSnapshot,
        catalog: List<EquipmentBlueprint>,
        teamHasHighBaseBonus: Boolean = true
    ): List<RecommendedEquipment> {
        val eligible = catalog.filter { isEligible(character, it) }
        if (eligible.isEmpty()) return emptyList()

        val scored = eligible
            .map { bp ->
                val score = scoreForCharacter(character, bp, teamHasHighBaseBonus)
                RecommendedEquipment(bp, score, buildReason(bp, character))
            }
            .sortedByDescending { it.score }

        val top3 = scored.take(3).toMutableList()

        // Règle d'équilibre : au moins 1 stat pure si les bonus de base de l'équipe sont élevés
        if (teamHasHighBaseBonus && top3.none { it.blueprint.hasPureStat }) {
            val bestPure = scored.firstOrNull { it.blueprint.hasPureStat }
            if (bestPure != null && top3.isNotEmpty()) {
                // Remplacer la pièce la moins prioritaire (éviter de retirer un Unique dédié)
                val replaceIndex = top3.indexOfLast {
                    !(it.blueprint.category == EquipmentCategory.UNIQUE && it.blueprint.dedicatedCharacter != null)
                }
                if (replaceIndex >= 0) {
                    top3[replaceIndex] = bestPure.copy(
                        reason = "${bestPure.reason} · Équilibre stat PURE"
                    )
                }
            }
        }

        return top3.sortedByDescending { it.score }
    }

    fun isEligible(character: CharacterSnapshot, equip: EquipmentBlueprint): Boolean {
        if (equip.dedicatedCharacter != null) {
            val charName = character.name?.lowercase() ?: return false
            if (!charName.contains(equip.dedicatedCharacter.lowercase())) return false
        }

        if (equip.requiredTags.isNotEmpty()) {
            val charTags = character.tags.map { it.lowercase() }.toSet()
            val allMatch = equip.requiredTags.all { req ->
                val reqLower = req.lowercase()
                charTags.any { it == reqLower || it.contains(reqLower) }
            }
            if (!allMatch) return false
        }

        if (equip.requiredEpisode != null) {
            val ep = character.episode?.lowercase() ?: return false
            if (!ep.contains(equip.requiredEpisode.lowercase())) return false
        }

        if (equip.requiredColor != null) {
            val color = character.color?.uppercase() ?: return false
            if (color != equip.requiredColor.uppercase()) return false
        }

        if (equip.requiredRole != null) {
            if (character.role != equip.requiredRole) return false
        }

        return true
    }

    private fun scoreForCharacter(
        character: CharacterSnapshot,
        bp: EquipmentBlueprint,
        teamHasHighBaseBonus: Boolean
    ): Int {
        // Hiérarchie stricte de catégorie
        var score = when {
            bp.category == EquipmentCategory.UNIQUE && bp.dedicatedCharacter != null -> 100
            bp.category == EquipmentCategory.UNIQUE -> 85
            bp.category == EquipmentCategory.AWAKENED -> 72
            bp.isRecent && bp.hasPureStat -> 64
            bp.category == EquipmentCategory.GOLD -> 50
            bp.category == EquipmentCategory.SILVER -> 30
            else -> 20
        }

        // Pondération par rôle
        val roleWeights: Map<EquipStatTag, Int> = when (character.role) {
            CharacterRole.MELEE -> mapOf(
                EquipStatTag.STRIKE_PURE to 18,
                EquipStatTag.STRIKE_BASE to 12,
                EquipStatTag.HP to 10,
                EquipStatTag.STRIKE_DEF to 7,
                EquipStatTag.BLAST_DEF to 7
            )
            CharacterRole.BLAST -> mapOf(
                EquipStatTag.BLAST_PURE to 18,
                EquipStatTag.BLAST_BASE to 12,
                EquipStatTag.STRIKE_DEF to 8,
                EquipStatTag.BLAST_DEF to 8,
                EquipStatTag.HP to 6
            )
            CharacterRole.DEFENSE -> mapOf(
                EquipStatTag.HP to 18,
                EquipStatTag.STRIKE_DEF to 12,
                EquipStatTag.BLAST_DEF to 12,
                EquipStatTag.DAMAGE_REDUCTION to 16
            )
            CharacterRole.SUPPORT -> mapOf(
                EquipStatTag.HP to 14,
                EquipStatTag.STRIKE_DEF to 9,
                EquipStatTag.BLAST_DEF to 9,
                EquipStatTag.DRAW_SPEED to 16,
                EquipStatTag.KI_RECOVERY to 14
            )
            CharacterRole.UNKNOWN -> mapOf(
                EquipStatTag.HP to 10,
                EquipStatTag.STRIKE_DEF to 6,
                EquipStatTag.BLAST_DEF to 6
            )
        }

        bp.stats.forEach { stat ->
            score += roleWeights[stat] ?: 0
        }

        if (teamHasHighBaseBonus && bp.hasPureStat) {
            score += 8
        }

        return score
    }

    private fun buildReason(bp: EquipmentBlueprint, character: CharacterSnapshot): String {
        val catLabel = when {
            bp.category == EquipmentCategory.UNIQUE && bp.dedicatedCharacter != null -> "Unique dédié"
            bp.category == EquipmentCategory.AWAKENED -> "Éveillé"
            bp.hasPureStat -> "Stat pure"
            else -> bp.category.labelFr
        }
        return "$catLabel · ${character.role.labelFr}"
    }
}

/**
 * Catalogue modèle hors-ligne servant de base (extensible selon vos équipes).
 */
object DefaultEquipmentCatalog {
    val sample: List<EquipmentBlueprint> = listOf(
        EquipmentBlueprint(
            id = "awak_saiyan_strike",
            name = "Éveillé — Fierté Saiyan (Physique)",
            category = EquipmentCategory.AWAKENED,
            requiredTags = setOf("Saiyan"),
            stats = setOf(EquipStatTag.STRIKE_BASE, EquipStatTag.STRIKE_DEF, EquipStatTag.HP)
        ),
        EquipmentBlueprint(
            id = "pure_saiyan_melee",
            name = "Hargne du Guerrier (Pur Physique)",
            category = EquipmentCategory.GOLD,
            requiredTags = setOf("Saiyan"),
            stats = setOf(EquipStatTag.STRIKE_PURE, EquipStatTag.STRIKE_DEF, EquipStatTag.BLAST_DEF)
        ),
        EquipmentBlueprint(
            id = "pure_saiyan_blast",
            name = "Foudre d'Énergie (Pur Énergie)",
            category = EquipmentCategory.GOLD,
            requiredTags = setOf("Saiyan"),
            stats = setOf(EquipStatTag.BLAST_PURE, EquipStatTag.STRIKE_DEF, EquipStatTag.BLAST_DEF)
        ),
        EquipmentBlueprint(
            id = "awak_universal_tank",
            name = "Éveillé — Rempart Inébranlable",
            category = EquipmentCategory.AWAKENED,
            requiredRole = CharacterRole.DEFENSE,
            stats = setOf(EquipStatTag.HP, EquipStatTag.STRIKE_DEF, EquipStatTag.BLAST_DEF, EquipStatTag.DAMAGE_REDUCTION)
        ),
        EquipmentBlueprint(
            id = "gold_support_tempo",
            name = "Tactique de Soutien (Pioche & Ki)",
            category = EquipmentCategory.GOLD,
            requiredRole = CharacterRole.SUPPORT,
            stats = setOf(EquipStatTag.HP, EquipStatTag.DRAW_SPEED, EquipStatTag.KI_RECOVERY, EquipStatTag.STRIKE_DEF)
        ),
        EquipmentBlueprint(
            id = "unique_melee_core",
            name = "Unique — Assaut Décisif!",
            category = EquipmentCategory.UNIQUE,
            requiredRole = CharacterRole.MELEE,
            stats = setOf(EquipStatTag.STRIKE_PURE, EquipStatTag.STRIKE_BASE, EquipStatTag.HP, EquipStatTag.BLAST_DEF)
        ),
        EquipmentBlueprint(
            id = "unique_blast_core",
            name = "Unique — Salve Divine!",
            category = EquipmentCategory.UNIQUE,
            requiredRole = CharacterRole.BLAST,
            stats = setOf(EquipStatTag.BLAST_PURE, EquipStatTag.BLAST_BASE, EquipStatTag.STRIKE_DEF, EquipStatTag.BLAST_DEF)
        ),
        EquipmentBlueprint(
            id = "awak_universal_blast",
            name = "Éveillé — Concentration Ki",
            category = EquipmentCategory.AWAKENED,
            requiredRole = CharacterRole.BLAST,
            stats = setOf(EquipStatTag.BLAST_BASE, EquipStatTag.STRIKE_DEF, EquipStatTag.BLAST_DEF)
        )
    )
}
