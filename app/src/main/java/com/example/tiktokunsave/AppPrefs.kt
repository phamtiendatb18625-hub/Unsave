package com.example.tiktokunsave

import android.content.Context

data class UnsaveConfig(
    val batchSize: Int = 250,
    val restAfterBatchMinutes: Int = 30,
    val cooldownOnFailMinutes: Int = 60,
    val maxFailStreak: Int = 4,
    val maxCooldownRetries: Int = 6,
    val afterUnsaveMs: Long = 2000L,
    val afterSwipeMs: Long = 2000L,
    val verifyTimeoutMs: Long = 2500L,
    val scanWidthDp: Int = 68,
    val scanHeightDp: Int = 240,
    val pauseOnLeaveTikTok: Boolean = true
)

class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("tt_unsave_prefs", Context.MODE_PRIVATE)

    fun loadConfig(): UnsaveConfig = UnsaveConfig(
        batchSize = prefs.getInt(KEY_BATCH_SIZE, 250).coerceIn(10, 5000),
        restAfterBatchMinutes = prefs.getInt(KEY_REST_MIN, 30).coerceIn(1, 360),
        cooldownOnFailMinutes = prefs.getInt(KEY_COOLDOWN_MIN, 60).coerceIn(5, 720),
        maxFailStreak = prefs.getInt(KEY_MAX_FAIL_STREAK, 4).coerceIn(2, 20),
        maxCooldownRetries = prefs.getInt(KEY_MAX_COOLDOWN_RETRIES, 6).coerceIn(1, 24),
        afterUnsaveMs = prefs.getLong(KEY_AFTER_UNSAVE_MS, 2000L).coerceIn(400L, 10000L),
        afterSwipeMs = prefs.getLong(KEY_AFTER_SWIPE_MS, 2000L).coerceIn(500L, 10000L),
        verifyTimeoutMs = prefs.getLong(KEY_VERIFY_TIMEOUT_MS, 2500L).coerceIn(1000L, 8000L),
        scanWidthDp = prefs.getInt(KEY_SCAN_WIDTH_DP, 68).coerceIn(44, 120),
        scanHeightDp = prefs.getInt(KEY_SCAN_HEIGHT_DP, 240).coerceIn(64, 420),
        pauseOnLeaveTikTok = prefs.getBoolean(KEY_PAUSE_ON_LEAVE, true)
    )

    fun saveConfig(config: UnsaveConfig) {
        prefs.edit()
            .putInt(KEY_BATCH_SIZE, config.batchSize.coerceIn(10, 5000))
            .putInt(KEY_REST_MIN, config.restAfterBatchMinutes.coerceIn(1, 360))
            .putInt(KEY_COOLDOWN_MIN, config.cooldownOnFailMinutes.coerceIn(5, 720))
            .putInt(KEY_MAX_FAIL_STREAK, config.maxFailStreak.coerceIn(2, 20))
            .putInt(KEY_MAX_COOLDOWN_RETRIES, config.maxCooldownRetries.coerceIn(1, 24))
            .putLong(KEY_AFTER_UNSAVE_MS, config.afterUnsaveMs.coerceIn(400L, 10000L))
            .putLong(KEY_AFTER_SWIPE_MS, config.afterSwipeMs.coerceIn(500L, 10000L))
            .putLong(KEY_VERIFY_TIMEOUT_MS, config.verifyTimeoutMs.coerceIn(1000L, 8000L))
            .putInt(KEY_SCAN_WIDTH_DP, config.scanWidthDp.coerceIn(44, 120))
            .putInt(KEY_SCAN_HEIGHT_DP, config.scanHeightDp.coerceIn(64, 420))
            .putBoolean(KEY_PAUSE_ON_LEAVE, config.pauseOnLeaveTikTok)
            .apply()
    }

    fun getTargetX(defaultX: Int): Int = prefs.getInt(KEY_TARGET_X, defaultX)
    fun getTargetY(defaultY: Int): Int = prefs.getInt(KEY_TARGET_Y, defaultY)

    fun saveTargetPosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_TARGET_X, x)
            .putInt(KEY_TARGET_Y, y)
            .apply()
    }

    fun getHudX(defaultX: Int): Int = prefs.getInt(KEY_HUD_X, defaultX)
    fun getHudY(defaultY: Int): Int = prefs.getInt(KEY_HUD_Y, defaultY)

    fun saveHudPosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_HUD_X, x)
            .putInt(KEY_HUD_Y, y)
            .apply()
    }

    companion object {
        private const val KEY_BATCH_SIZE = "batch_size"
        private const val KEY_REST_MIN = "rest_after_batch_min"
        private const val KEY_COOLDOWN_MIN = "cooldown_on_fail_min"
        private const val KEY_MAX_FAIL_STREAK = "max_fail_streak"
        private const val KEY_MAX_COOLDOWN_RETRIES = "max_cooldown_retries"
        private const val KEY_AFTER_UNSAVE_MS = "after_unsave_ms"
        private const val KEY_AFTER_SWIPE_MS = "after_swipe_ms"
        private const val KEY_VERIFY_TIMEOUT_MS = "verify_timeout_ms"
        private const val KEY_SCAN_WIDTH_DP = "scan_width_dp"
        private const val KEY_SCAN_HEIGHT_DP = "scan_height_dp"
        private const val KEY_PAUSE_ON_LEAVE = "pause_on_leave_tiktok"
        private const val KEY_TARGET_X = "target_x"
        private const val KEY_TARGET_Y = "target_y"
        private const val KEY_HUD_X = "hud_x"
        private const val KEY_HUD_Y = "hud_y"
    }
}
