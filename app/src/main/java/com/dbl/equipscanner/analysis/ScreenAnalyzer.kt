package com.dbl.equipscanner.analysis

import android.graphics.Bitmap
import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.model.OcrLineBox
import com.dbl.equipscanner.model.SafetyThresholds
import com.dbl.equipscanner.model.ScanFrameData
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Pipeline d'analyse complète d'une image capturée :
 * 1) Netteté (anti-flou)
 * 2) Couleurs HSV des 3 emplacements
 * 3) OCR hors-ligne Google ML Kit + coordonnées exactes des boutons
 * 4) Parsing structuré FR/EN + identification d'écran
 */
class ScreenAnalyzer {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun analyze(
        bitmap: Bitmap,
        roiConfig: SlotRoiConfig,
        thresholds: SafetyThresholds,
        forceUltraBonanza: Boolean,
        pvpPriorityMode: Boolean
    ): ScanFrameData {
        val sharpness = SlotColorDetector.computeSharpnessScore(bitmap)
        val slotColors = SlotColorDetector.detectSlotColors(bitmap, roiConfig)
        val (rawText, lineBoxes) = recognizeTextWithBoxes(bitmap)

        return DblOcrParser.parse(
            rawText = rawText,
            detectedSlotColors = slotColors,
            sharpnessScore = sharpness,
            blurThreshold = thresholds.blurThreshold,
            forceUltraBonanza = forceUltraBonanza,
            pvpPriorityMode = pvpPriorityMode,
            lineBoxes = lineBoxes,
            screenWidth = bitmap.width,
            screenHeight = bitmap.height
        )
    }

    private suspend fun recognizeTextWithBoxes(bitmap: Bitmap): Pair<String, List<OcrLineBox>> =
        suspendCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val boxes = mutableListOf<OcrLineBox>()
                    for (block in result.textBlocks) {
                        for (line in block.lines) {
                            val rect = line.boundingBox ?: continue
                            boxes.add(
                                OcrLineBox(
                                    text = line.text,
                                    centerX = rect.centerX(),
                                    centerY = rect.centerY()
                                )
                            )
                        }
                    }
                    cont.resume((result.text ?: "") to boxes)
                }
                .addOnFailureListener {
                    cont.resume("" to emptyList())
                }
        }

    fun close() {
        recognizer.close()
    }
}
