package com.dbl.equipscanner.service

import com.dbl.equipscanner.data.SlotRoiConfig
import com.dbl.equipscanner.model.EvaluationResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ScanStateBus {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _isAutoActive = MutableStateFlow(false)
    val isAutoActive: StateFlow<Boolean> = _isAutoActive.asStateFlow()

    private val _autoStatusText = MutableStateFlow("")
    val autoStatusText: StateFlow<String> = _autoStatusText.asStateFlow()

    private val _lastResult = MutableStateFlow<EvaluationResult?>(null)
    val lastResult: StateFlow<EvaluationResult?> = _lastResult.asStateFlow()

    private val _lastOcrSnippet = MutableStateFlow("")
    val lastOcrSnippet: StateFlow<String> = _lastOcrSnippet.asStateFlow()

    private val _roiPreview = MutableStateFlow<SlotRoiConfig?>(null)
    val roiPreview: StateFlow<SlotRoiConfig?> = _roiPreview.asStateFlow()

    private val _attemptCount = MutableStateFlow(0)
    val attemptCount: StateFlow<Int> = _attemptCount.asStateFlow()

    private val _resetAttemptsNonce = MutableStateFlow(0)
    val resetAttemptsNonce: StateFlow<Int> = _resetAttemptsNonce.asStateFlow()

    fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun setPaused(paused: Boolean) {
        _isPaused.value = paused
    }

    fun setAutoActive(active: Boolean) {
        _isAutoActive.value = active
    }

    fun setAutoStatusText(text: String) {
        _autoStatusText.value = text
    }

    fun publishResult(result: EvaluationResult, ocrSnippet: String) {
        _lastResult.value = result
        _lastOcrSnippet.value = ocrSnippet.take(400)
        ScanHistoryStore.record(result, ocrSnippet)
    }

    fun publishRoiPreview(roi: SlotRoiConfig) {
        _roiPreview.value = roi
    }

    fun setAttemptCount(count: Int) {
        _attemptCount.value = count
    }

    fun requestResetAttempts() {
        _attemptCount.value = 0
        _resetAttemptsNonce.value += 1
    }

    fun clear() {
        _isRunning.value = false
        _isPaused.value = false
        _isAutoActive.value = false
        _autoStatusText.value = ""
        _attemptCount.value = 0
    }
}
