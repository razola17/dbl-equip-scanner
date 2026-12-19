package com.dbl.equipscanner.analysis

import android.graphics.Bitmap
import com.dbl.equipscanner.data.SlotRoiConfig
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
 * 3) OCR hors-ligne Google ML Kit
 * 4) Parsing structuré FR/EN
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
        val rawText = recognizeText(bitmap)

        return DblOcrParser.parse(
            rawText = rawText,
            detectedSlotColors = slotColors,
            sharpnessScore = sharpness,
            blurThreshold = thresholds.blurThreshold,
            forceUltraBonanza = forceUltraBonanza,
            pvpPriorityMode = pvpPriorityMode
        )
    }

    private suspend fun recognizeText(bitmap: Bitmap): String = suspendCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                cont.resume(result.text ?: "")
            }
            .addOnFailureListener {
                cont.resume("")
            }
    }

    fun close() {
        recognizer.close()
    }
}
