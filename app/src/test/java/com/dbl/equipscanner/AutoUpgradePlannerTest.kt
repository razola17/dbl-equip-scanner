package com.dbl.equipscanner

import com.dbl.equipscanner.analysis.DblOcrParser
import com.dbl.equipscanner.engine.AutoAction
import com.dbl.equipscanner.engine.AutoUpgradePlanner
import com.dbl.equipscanner.engine.DblRuleEngine
import com.dbl.equipscanner.engine.GridScanConfig
import com.dbl.equipscanner.model.ActionButton
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.OcrLineBox
import com.dbl.equipscanner.model.ScanFrameData
import com.dbl.equipscanner.model.ScreenKind
import com.dbl.equipscanner.model.SlotColor
import com.dbl.equipscanner.model.SlotState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoUpgradePlannerTest {

    @Test
    fun boxScreenOpensCellsThenSwipesNextPage() {
        val planner = AutoUpgradePlanner()
        val engine = DblRuleEngine()
        val grid = GridScanConfig(cols = 2, rows = 1, actionDelayMs = 100L)

        val f1 = ScanFrameData(
            timestampMs = 1_000L,
            screenKind = ScreenKind.EQUIPMENT_BOX,
            slots = listOf(SlotState(1, SlotColor.GOLD), SlotState(2, SlotColor.GOLD), SlotState(3, SlotColor.GOLD)),
            isPvpPriority = true,
            rawOcrText = "page 1"
        )
        val a1 = planner.nextAction(f1, engine.evaluate(f1), emptyMap(), grid)
        assertTrue(a1 is AutoAction.Tap)

        // Cooldown respected
        val fWait = f1.copy(timestampMs = 1_050L)
        assertTrue(planner.nextAction(fWait, engine.evaluate(fWait), emptyMap(), grid) is AutoAction.Wait)

        val f2 = f1.copy(timestampMs = 1_200L)
        assertTrue(planner.nextAction(f2, engine.evaluate(f2), emptyMap(), grid) is AutoAction.Tap)

        val fSwipe = f1.copy(timestampMs = 1_500L)
        assertTrue(planner.nextAction(fSwipe, engine.evaluate(fSwipe), emptyMap(), grid) is AutoAction.Swipe)
    }

    @Test
    fun hardStopsOnChronoAndSellAndGoldenEraser() {
        val planner = AutoUpgradePlanner()
        val engine = DblRuleEngine()

        val ccFrame = ScanFrameData(timestampMs = 2_000L, isChronoSpendPrompt = true)
        assertTrue(planner.nextAction(ccFrame, engine.evaluate(ccFrame), emptyMap()) is AutoAction.Stop)

        val sellFrame = ScanFrameData(timestampMs = 5_000L, isSellDialogVisible = true)
        assertTrue(planner.nextAction(sellFrame, engine.evaluate(sellFrame), emptyMap()) is AutoAction.Stop)

        val goldenFrame = ScanFrameData(
            timestampMs = 8_000L,
            screenKind = ScreenKind.EQUIPMENT_DETAIL,
            isPvpPriority = true,
            currentRank = EquipmentRank.Z,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.5, 20.0),
                SlotState(2, SlotColor.RED, 19.6, 20.0),
                SlotState(3, SlotColor.RED, 19.8, 20.0)
            )
        )
        assertTrue(planner.nextAction(goldenFrame, engine.evaluate(goldenFrame), emptyMap()) is AutoAction.Stop)
    }

    @Test
    fun skipsGreenSlot1AndUpgradesGoldSlot1WithOcrButton() {
        val planner = AutoUpgradePlanner()
        val engine = DblRuleEngine()

        val greenFrame = ScanFrameData(
            timestampMs = 1_000L,
            screenKind = ScreenKind.EQUIPMENT_DETAIL,
            isPvpPriority = true,
            slots = listOf(SlotState(1, SlotColor.GREEN), SlotState(2, SlotColor.GOLD), SlotState(3, SlotColor.GOLD)),
            detectedButtons = mapOf(ActionButton.BACK to OcrLineBox("Retour", 90, 120))
        )
        val skip = planner.nextAction(greenFrame, engine.evaluate(greenFrame), emptyMap())
        assertTrue(skip is AutoAction.Tap && skip.x == 90 && skip.y == 120)

        val goodFrame = ScanFrameData(
            timestampMs = 4_000L,
            screenKind = ScreenKind.EQUIPMENT_DETAIL,
            isPvpPriority = true,
            slots = listOf(
                SlotState(1, SlotColor.RED, 19.5, 20.0),
                SlotState(2, SlotColor.GOLD, 12.0, 20.0),
                SlotState(3, SlotColor.GOLD, 15.0, 20.0)
            ),
            detectedButtons = mapOf(ActionButton.REUPGRADE to OcrLineBox("Relancer", 540, 1800))
        )
        val tap = planner.nextAction(goodFrame, engine.evaluate(goodFrame), emptyMap())
        assertTrue(tap is AutoAction.Tap)
        assertEquals(540, (tap as AutoAction.Tap).x)
        assertEquals(1800, tap.y)
    }

    @Test
    fun parserDetectsScreenKindAndButtons() {
        val frame = DblOcrParser.parse(
            rawText = "Emplacement 1\nEmplacement 2\nRelancer\nAmélioration sécurisée",
            detectedSlotColors = listOf(SlotColor.RED, SlotColor.GOLD, SlotColor.GOLD),
            lineBoxes = listOf(
                OcrLineBox("Relancer", 400, 1700),
                OcrLineBox("Amélioration sécurisée", 680, 1700)
            )
        )
        assertEquals(ScreenKind.REUPGRADE_SCREEN, frame.screenKind)
        assertTrue(ActionButton.REUPGRADE in frame.detectedButtons)
        assertTrue(ActionButton.SECURE_UPGRADE in frame.detectedButtons)
    }

    @Test
    fun ignoresOwnAppConfigurationScreen() {
        val frame = DblOcrParser.parse(
            rawText = "DBL Auto Équipements\nDémarrage en 3 étapes\nCristaux du temps\nVendre",
            detectedSlotColors = listOf(SlotColor.UNKNOWN, SlotColor.UNKNOWN, SlotColor.UNKNOWN)
        )
        assertEquals(DblOcrParser.OWN_APP_MARKER, frame.rawOcrText)
        assertEquals(false, frame.isChronoSpendPrompt)
        assertEquals(false, frame.isSellDialogVisible)
        assertEquals(false, frame.hasBlockingPopup)
    }
}
