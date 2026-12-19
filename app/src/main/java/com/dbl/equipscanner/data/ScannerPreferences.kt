package com.dbl.equipscanner.data

import android.content.Context
import android.content.SharedPreferences
import com.dbl.equipscanner.engine.GridScanConfig
import com.dbl.equipscanner.model.EquipmentRank
import com.dbl.equipscanner.model.SafetyThresholds

/**
 * Calibration normalisée (0f..1f) des 3 pastilles d'emplacement sur l'écran.
 * Par défaut alignée sur un affichage portrait standard de fiche équipement DBL.
 * Ajustable dans MainActivity selon le ratio d'écran du téléphone.
 */
data class SlotRoiConfig(
    val slot1X: Float = 0.20f,
    val slot2X: Float = 0.31f,
    val slot3X: Float = 0.42f,
    val slotsY: Float = 0.41f,
    val radiusFraction: Float = 0.022f
)

class ScannerPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadThresholds(): SafetyThresholds {
        val rawWhitelist = prefs.getString(KEY_WHITELIST, "") ?: ""
        val whitelist = rawWhitelist
            .split("\n", ",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        return SafetyThresholds(
            minErasers = prefs.getInt(KEY_MIN_ERASERS, 30),
            minZeni = prefs.getLong(KEY_MIN_ZENI, 150_000_000L),
            minSouls = prefs.getInt(KEY_MIN_SOULS, 500),
            maxNetworkErrorSeconds = prefs.getLong(KEY_MAX_NET_ERR_SEC, 15L),
            awakenedHighGoldPercent = prefs.getInt(KEY_AWAKENED_GOLD_PCT, 90),
            secureUpgradeStartPercent = prefs.getInt(KEY_SECURE_START_PCT, 85),
            goldenGuaranteeGapPercent = prefs.getFloat(KEY_GOLDEN_GAP_PCT, 3.0f).toDouble(),
            defaultPvpTargetRank = EquipmentRank.entries
                .firstOrNull { it.name == prefs.getString(KEY_PVP_TARGET, EquipmentRank.Z_PLUS.name) }
                ?: EquipmentRank.Z_PLUS,
            defaultSecondaryTargetRank = EquipmentRank.Z,
            whitelistedGreenSlot1Names = whitelist,
            scanIntervalMs = prefs.getLong(KEY_SCAN_INTERVAL_MS, 1200L),
            blurThreshold = prefs.getFloat(KEY_BLUR_THRESHOLD, 28.0f).toDouble()
        )
    }

    fun saveThresholds(
        minErasers: Int,
        minZeniMillions: Long,
        minSouls: Int,
        awakenedHighGoldPct: Int,
        scanIntervalMs: Long,
        whitelistRaw: String,
        targetGodlyForPvp: Boolean
    ) {
        prefs.edit()
            .putInt(KEY_MIN_ERASERS, minErasers.coerceAtLeast(0))
            .putLong(KEY_MIN_ZENI, minZeniMillions.coerceAtLeast(0L) * 1_000_000L)
            .putInt(KEY_MIN_SOULS, minSouls.coerceAtLeast(0))
            .putInt(KEY_AWAKENED_GOLD_PCT, awakenedHighGoldPct.coerceIn(70, 99))
            .putLong(KEY_SCAN_INTERVAL_MS, scanIntervalMs.coerceIn(500L, 5000L))
            .putString(KEY_WHITELIST, whitelistRaw)
            .putString(
                KEY_PVP_TARGET,
                if (targetGodlyForPvp) EquipmentRank.GODLY.name else EquipmentRank.Z_PLUS.name
            )
            .apply()
    }

    fun setTargetRank(rank: EquipmentRank) {
        prefs.edit().putString(KEY_PVP_TARGET, rank.name).apply()
    }

    fun isForceUltraBonanza(): Boolean = prefs.getBoolean(KEY_FORCE_ULTRA_BONANZA, false)
    fun setForceUltraBonanza(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FORCE_ULTRA_BONANZA, enabled).apply()
    }

    fun isPvpPriorityMode(): Boolean = prefs.getBoolean(KEY_PVP_PRIORITY_MODE, true)
    fun setPvpPriorityMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PVP_PRIORITY_MODE, enabled).apply()
    }

    fun loadSlotRoi(): SlotRoiConfig = SlotRoiConfig(
        slot1X = prefs.getFloat(KEY_ROI_S1_X, 0.20f),
        slot2X = prefs.getFloat(KEY_ROI_S2_X, 0.31f),
        slot3X = prefs.getFloat(KEY_ROI_S3_X, 0.42f),
        slotsY = prefs.getFloat(KEY_ROI_Y, 0.41f),
        radiusFraction = prefs.getFloat(KEY_ROI_RADIUS, 0.022f)
    )

    fun saveSlotRoi(config: SlotRoiConfig) {
        prefs.edit()
            .putFloat(KEY_ROI_S1_X, config.slot1X.coerceIn(0.05f, 0.95f))
            .putFloat(KEY_ROI_S2_X, config.slot2X.coerceIn(0.05f, 0.95f))
            .putFloat(KEY_ROI_S3_X, config.slot3X.coerceIn(0.05f, 0.95f))
            .putFloat(KEY_ROI_Y, config.slotsY.coerceIn(0.05f, 0.95f))
            .putFloat(KEY_ROI_RADIUS, config.radiusFraction.coerceIn(0.01f, 0.06f))
            .apply()
    }

    fun getWhitelistRaw(): String = prefs.getString(KEY_WHITELIST, "") ?: ""

    fun isAutoRiskAccepted(): Boolean = prefs.getBoolean(KEY_AUTO_RISK_ACCEPTED, false)
    fun setAutoRiskAccepted(accepted: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_RISK_ACCEPTED, accepted).apply()
    }

    fun loadGridConfig(): GridScanConfig = GridScanConfig(
        cols = prefs.getInt(KEY_GRID_COLS, 5).coerceIn(2, 8),
        rows = prefs.getInt(KEY_GRID_ROWS, 3).coerceIn(1, 6),
        actionDelayMs = prefs.getLong(KEY_AUTO_DELAY_MS, 1600L).coerceIn(800L, 6000L),
        maxPages = prefs.getInt(KEY_GRID_MAX_PAGES, 10).coerceIn(1, 40)
    )

    fun saveGridConfig(cols: Int, rows: Int, actionDelayMs: Long, maxPages: Int) {
        prefs.edit()
            .putInt(KEY_GRID_COLS, cols.coerceIn(2, 8))
            .putInt(KEY_GRID_ROWS, rows.coerceIn(1, 6))
            .putLong(KEY_AUTO_DELAY_MS, actionDelayMs.coerceIn(800L, 6000L))
            .putInt(KEY_GRID_MAX_PAGES, maxPages.coerceIn(1, 40))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "dbl_equip_scanner_prefs"
        private const val KEY_MIN_ERASERS = "min_erasers"
        private const val KEY_MIN_ZENI = "min_zeni"
        private const val KEY_MIN_SOULS = "min_souls"
        private const val KEY_MAX_NET_ERR_SEC = "max_net_err_sec"
        private const val KEY_AWAKENED_GOLD_PCT = "awakened_gold_pct"
        private const val KEY_SECURE_START_PCT = "secure_start_pct"
        private const val KEY_GOLDEN_GAP_PCT = "golden_gap_pct"
        private const val KEY_PVP_TARGET = "pvp_target"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_SCAN_INTERVAL_MS = "scan_interval_ms"
        private const val KEY_BLUR_THRESHOLD = "blur_threshold"
        private const val KEY_FORCE_ULTRA_BONANZA = "force_ultra_bonanza"
        private const val KEY_PVP_PRIORITY_MODE = "pvp_priority_mode"
        private const val KEY_ROI_S1_X = "roi_s1_x"
        private const val KEY_ROI_S2_X = "roi_s2_x"
        private const val KEY_ROI_S3_X = "roi_s3_x"
        private const val KEY_ROI_Y = "roi_y"
        private const val KEY_ROI_RADIUS = "roi_radius"
        private const val KEY_AUTO_RISK_ACCEPTED = "auto_risk_accepted"
        private const val KEY_GRID_COLS = "grid_cols"
        private const val KEY_GRID_ROWS = "grid_rows"
        private const val KEY_AUTO_DELAY_MS = "auto_delay_ms"
        private const val KEY_GRID_MAX_PAGES = "grid_max_pages"
    }
}
