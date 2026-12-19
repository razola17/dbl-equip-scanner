package com.dbl.equipscanner.service

import com.dbl.equipscanner.model.EvaluationResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ScanHistoryEntry(
    val timestampMs: Long,
    val stepLabel: String,
    val summary: String,
    val slots: String,
    val alert: String?,
    val action: String,
    val ocrSnippet: String
) {
    fun formatBlock(): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date(timestampMs))
        return buildString {
            appendLine("[$time] $stepLabel")
            appendLine("  $summary")
            appendLine("  $slots")
            if (!alert.isNullOrBlank()) appendLine("  ⚠ $alert")
            appendLine("  → $action")
            if (ocrSnippet.isNotBlank()) {
                val preview = ocrSnippet.replace('\n', ' ').take(120)
                append("  OCR: $preview")
            }
        }
    }
}

/**
 * Tampon mémoire des 20 derniers scans pour faciliter le débogage OCR & mire sur téléphone.
 */
object ScanHistoryStore {
    private const val MAX_ENTRIES = 20
    private val entries = ArrayDeque<ScanHistoryEntry>()

    @Synchronized
    fun record(result: EvaluationResult, ocrSnippet: String, timestampMs: Long = System.currentTimeMillis()) {
        entries.addFirst(
            ScanHistoryEntry(
                timestampMs = timestampMs,
                stepLabel = result.step.labelFr,
                summary = result.characterAndEquipSummary,
                slots = result.slotsSummary,
                alert = result.alertReason,
                action = result.recommendedAction,
                ocrSnippet = ocrSnippet.trim().take(240)
            )
        )
        while (entries.size > MAX_ENTRIES) {
            entries.removeLast()
        }
    }

    @Synchronized
    fun snapshot(): List<ScanHistoryEntry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
