package com.dbl.equipscanner

import com.dbl.equipscanner.analysis.DblOcrParser
import com.dbl.equipscanner.engine.DblRuleEngine
import com.dbl.equipscanner.engine.DefaultEquipmentCatalog
import com.dbl.equipscanner.engine.EquipStatTag
import com.dbl.equipscanner.engine.EquipmentBlueprint
import com.dbl.equipscanner.engine.EquipmentRecommender
import com.dbl.equipscanner.model.CharacterRole
import com.dbl.equipscanner.model.CharacterSnapshot
import com.dbl.equipscanner.model.EquipmentCategory
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.ResourceStock
import com.dbl.equipscanner.model.SafetyThresholds
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.ScanStep
import com.dbl.equipscanner.model.SlotColor
import com.dbl.equipscanner.model.SlotState
import com.dbl.equipscanner.service.ScanHistoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DblRuleEngineTest {

    @Test
    fun blocksBlurryImage() {
        val engine = DblRuleEngine()
        val frame = ScanFrameData(isBlurry = true, sharpnessScore = 10.0)
        val res = engine.evaluate(frame)
        assertEquals(ScanStep.STOP_UNCERTAIN, res.step)
        assertTrue(res.needsConfirmation)
        assertFalse(res.isSafeToProceed)
    }

    @Test
    fun blocksChronoCrystalSpendPrompt() {
        val engine = DblRuleEngine()
        val frame = ScanFrameData(isChronoSpendPrompt = true)
        val res = engine.evaluate(frame)
        assertEquals(ScanStep.PAUSE, res.step)
        assertTrue(res.needsConfirmation)
        assertFalse(res.isSafeToProceed)
    }

    @Test
    fun blocksLowErasersZeniAndSouls() {
        val engine = DblRuleEngine()
        val frame = ScanFrameData(
            resources = ResourceStock(erasers = 25, zeni = 120_000_000L, souls = 300),
            slots = listOf(SlotState(1, SlotColor.RED), SlotState(2, SlotColor.GOLD), SlotState(3, SlotColor.GOLD))
        )
        val res = engine.evaluate(frame)
        assertEquals(ScanStep.PAUSE, res.step)
        assertTrue(res.alertReason?.contains("Gommes") == true)
        assertTrue(res.alertReason?.contains("Zénis") == true)
        assertTrue(res.alertReason?.contains("Âmes") == true)
    }

    @Test
    fun blocksGreenSlot1UnlessWhitelistedUnique() {
        val engine = DblRuleEngine()
        val normal = ScanFrameData(
            equipmentName = "Équipement Or Classique",
            equipmentCategory = EquipmentCategory.GOLD,
            slots = listOf(SlotState(1, SlotColor.GREEN), SlotState(2, SlotColor.GOLD), SlotState(3, SlotColor.GOLD)),
            isPvpPriority = true
        )
        assertFalse(engine.evaluate(normal).isSafeToProceed)

        val whitelisted = ScanFrameData(
            equipmentName = "Unique Goku Ultra",
            equipmentCategory = EquipmentCategory.UNIQUE,
            slots = listOf(SlotState(1, SlotColor.GREEN), SlotState(2, SlotColor.GOLD), SlotState(3, SlotColor.GOLD)),
            isPvpPriority = true
        )
        val thresholds = SafetyThresholds(whitelistedGreenSlot1Names = setOf("unique goku ultra"))
        assertTrue(engine.evaluate(whitelisted, thresholds).isSafeToProceed)
    }

    @Test
    fun triggersPauseAfter15sNetworkError() {
        val engine = DblRuleEngine()
        val first = ScanFrameData(timestampMs = 1_000L, hasNetworkError = true)
        val r1 = engine.evaluate(first)
        assertEquals(ScanStep.DIAGNOSTIC, r1.step)

        val after16s = ScanFrameData(timestampMs = 17_000L, hasNetworkError = true)
        val r2 = engine.evaluate(after16s)
        assertEquals(ScanStep.PAUSE, r2.step)
        assertTrue(r2.needsConfirmation)
    }

    @Test
    fun prioritizesUnlockingSlot2ThenSlot3() {
        val engine = DblRuleEngine()
        val locked2 = ScanFrameData(
            isPvpPriority = true,
            slots = listOf(
                SlotState(1, SlotColor.GOLD),
                SlotState(2, SlotColor.LOCKED, isUnlocked = false),
                SlotState(3, SlotColor.LOCKED, isUnlocked = false)
            )
        )
        assertEquals(2, engine.evaluate(locked2).targetSlotIndex)

        val locked3 = ScanFrameData(
            isPvpPriority = true,
            slots = listOf(
                SlotState(1, SlotColor.GOLD),
                SlotState(2, SlotColor.GREEN),
                SlotState(3, SlotColor.LOCKED, isUnlocked = false)
            )
        )
        assertEquals(3, engine.evaluate(locked3).targetSlotIndex)
    }

    @Test
    fun targetsRedTierOnUniqueSlot3() {
        val engine = DblRuleEngine()
        val frame = ScanFrameData(
            isPvpPriority = true,
            equipmentCategory = EquipmentCategory.UNIQUE,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.0, 20.0),
                SlotState(2, SlotColor.GOLD, 12.0, 20.0),
                SlotState(3, SlotColor.GOLD, 18.0, 20.0, isTieredUniqueSlot3 = true)
            )
        )
        val res = engine.evaluate(frame)
        assertEquals(3, res.targetSlotIndex)
    }

    @Test
    fun recommendsSecureUpgradeAndGoldenEraser() {
        val engine = DblRuleEngine()
        val secure = ScanFrameData(
            isPvpPriority = true,
            currentRank = EquipmentRank.S,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.0, 20.0),
                SlotState(2, SlotColor.GOLD, 17.4, 20.0), // 87%
                SlotState(3, SlotColor.RED, 19.6, 20.0)
            )
        )
        val resSecure = engine.evaluate(secure)
        assertTrue(resSecure.useSecureUpgrade)
        assertFalse(resSecure.useGoldenEraser)

        val golden = ScanFrameData(
            isPvpPriority = true,
            currentRank = EquipmentRank.Z,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.0, 20.0),
                SlotState(2, SlotColor.RED, 19.6, 20.0), // 98% (2% gap)
                SlotState(3, SlotColor.RED, 19.8, 20.0)
            )
        )
        val resGolden = engine.evaluate(golden)
        assertTrue(resGolden.useGoldenEraser)
        assertTrue(resGolden.needsConfirmation)
    }

    @Test
    fun ocrParserExtractsResourcesAndBonanza() {
        val raw = """
            Ultra Bonanza
            Unique Saiyan!
            Gommes: 48
            Zénis: 250 000 000
            Âmes: 1200
            Rang Z
            +18.50% / 20.00%
            +15.00% / 20.00%
            +19.20% / 20.00%
        """.trimIndent()

        val frame = DblOcrParser.parse(
            rawText = raw,
            detectedSlotColors = listOf(SlotColor.RED, SlotColor.GOLD, SlotColor.RED),
            sharpnessScore = 95.0
        )

        assertTrue(frame.isUltraBonanzaActive)
        assertEquals(48, frame.resources.erasers)
        assertEquals(250_000_000L, frame.resources.zeni)
        assertEquals(1200, frame.resources.souls)
        assertEquals(EquipmentCategory.UNIQUE, frame.equipmentCategory)
        assertEquals(EquipmentRank.Z, frame.currentRank)
        assertEquals(75, frame.slots[1].fillPercent)
    }

    @Test
    fun parsesSuffixedAndFormattedQuantities() {
        assertEquals(250_000_000L, DblOcrParser.parseQuantityToken("250 000 000"))
        assertEquals(150_000_000L, DblOcrParser.parseQuantityToken("150M"))
        assertEquals(1_500_000L, DblOcrParser.parseQuantityToken("1,5M"))
        assertEquals(2_300_000_000L, DblOcrParser.parseQuantityToken("2.3B"))
        assertEquals(1_200_000_000L, DblOcrParser.parseQuantityToken("1,2Md"))
        assertEquals(45_000L, DblOcrParser.parseQuantityToken("45K"))

        val frame = DblOcrParser.parse("Zénis: 149,5M\nGommes: 35\nÂmes: 1,2K\n7★")
        assertEquals(149_500_000L, frame.resources.zeni)
        assertEquals(35, frame.resources.erasers)
        assertEquals(1200, frame.resources.souls)
        assertEquals(7, frame.character.stars)
    }

    @Test
    fun blocksLowGoldAwakenedAndBoxFullAndSell() {
        val engine = DblRuleEngine()
        val lowAwakened = ScanFrameData(
            equipmentCategory = EquipmentCategory.AWAKENED,
            isPvpPriority = true,
            slots = listOf(
                SlotState(1, SlotColor.GOLD, 16.0, 20.0), // 80% < 90%
                SlotState(2, SlotColor.GOLD),
                SlotState(3, SlotColor.GOLD)
            )
        )
        assertFalse(engine.evaluate(lowAwakened).isSafeToProceed)

        val fullBox = ScanFrameData(isBoxFull = true)
        assertEquals(ScanStep.PAUSE, engine.evaluate(fullBox).step)

        val sell = ScanFrameData(isSellDialogVisible = true)
        assertEquals(ScanStep.PAUSE, engine.evaluate(sell).step)
    }

    @Test
    fun recommenderFiltersEligibilityAndKeepsPureStat() {
        val recommender = EquipmentRecommender()
        val goku = CharacterSnapshot(
            name = "Goku Super Saiyan",
            role = CharacterRole.MELEE,
            tags = listOf("Saiyan", "Famille Goku"),
            color = "RED"
        )
        val top3 = recommender.recommendTop3(
            character = goku,
            catalog = DefaultEquipmentCatalog.sample,
            teamHasHighBaseBonus = true
        )
        assertEquals(3, top3.size)
        assertTrue(top3.any { it.blueprint.hasPureStat })
        assertTrue(top3.none { it.blueprint.requiredRole == CharacterRole.DEFENSE })

        // Vérifier le remplacement forcé pour garder au moins 1 stat pure
        val customCatalog = listOf(
            EquipmentBlueprint("a1", "Éveillé 1", EquipmentCategory.AWAKENED, stats = setOf(EquipStatTag.STRIKE_BASE)),
            EquipmentBlueprint("a2", "Éveillé 2", EquipmentCategory.AWAKENED, stats = setOf(EquipStatTag.STRIKE_BASE)),
            EquipmentBlueprint("a3", "Éveillé 3", EquipmentCategory.AWAKENED, stats = setOf(EquipStatTag.HP)),
            EquipmentBlueprint("p1", "Or Pur", EquipmentCategory.GOLD, stats = setOf(EquipStatTag.STRIKE_PURE))
        )
        val balanced = recommender.recommendTop3(goku, customCatalog, teamHasHighBaseBonus = true)
        assertTrue(balanced.any { it.blueprint.id == "p1" })
    }

    @Test
    fun historyStoreCapsAt20EntriesNewestFirst() {
        ScanHistoryStore.clear()
        val engine = DblRuleEngine()
        for (i in 1..25) {
            val res = engine.evaluate(ScanFrameData(equipmentName = "Eq #$i"))
            ScanHistoryStore.record(res, "ocr $i", timestampMs = i * 1000L)
        }
        val snap = ScanHistoryStore.snapshot()
        assertEquals(20, snap.size)
        assertTrue(snap.first().summary.contains("Eq #25"))
        assertTrue(snap.last().summary.contains("Eq #6"))
        ScanHistoryStore.clear()
    }
}
