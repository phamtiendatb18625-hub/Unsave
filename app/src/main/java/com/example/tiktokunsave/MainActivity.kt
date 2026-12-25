package com.example.tiktokunsave

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AppPrefs

    private lateinit var tvPermStatus: TextView
    private lateinit var etBatchSize: EditText
    private lateinit var etRestMinutes: EditText
    private lateinit var etCooldownMinutes: EditText
    private lateinit var etMaxFailStreak: EditText
    private lateinit var etAfterUnsaveMs: EditText
    private lateinit var etAfterSwipeMs: EditText
    private lateinit var etVerifyTimeoutMs: EditText
    private lateinit var etScanRadiusDp: EditText
    private lateinit var cbPauseOnLeaveTikTok: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = AppPrefs(this)

        tvPermStatus = findViewById(R.id.tvPermStatus)
        etBatchSize = findViewById(R.id.etBatchSize)
        etRestMinutes = findViewById(R.id.etRestMinutes)
        etCooldownMinutes = findViewById(R.id.etCooldownMinutes)
        etMaxFailStreak = findViewById(R.id.etMaxFailStreak)
        etAfterUnsaveMs = findViewById(R.id.etAfterUnsaveMs)
        etAfterSwipeMs = findViewById(R.id.etAfterSwipeMs)
        etVerifyTimeoutMs = findViewById(R.id.etVerifyTimeoutMs)
        etScanRadiusDp = findViewById(R.id.etScanRadiusDp)
        cbPauseOnLeaveTikTok = findViewById(R.id.cbPauseOnLeaveTikTok)

        loadConfigIntoUi()

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnAccessibilityPerm).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnSaveConfig).setOnClickListener {
            saveConfigFromUi()
            UnsaveAccessibilityService.instance?.reloadConfig()
            Toast.makeText(this, "Đã lưu cấu hình", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnShowOverlay).setOnClickListener {
            saveConfigFromUi()
            val svc = UnsaveAccessibilityService.instance
            if (svc == null) {
                Toast.makeText(
                    this,
                    "Hãy bật Quyền Trợ năng cho TT Unsave Helper trước",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            svc.showOverlays()
            Toast.makeText(this, "Đã hiện thanh nổi và ô quét màu vàng", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnOpenTikTok).setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage(UnsaveAccessibilityService.TIKTOK_GLOBAL)
                ?: packageManager.getLaunchIntentForPackage(UnsaveAccessibilityService.TIKTOK_ASIA)
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "Không tìm thấy ứng dụng TikTok trên máy", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnHideOverlay).setOnClickListener {
            UnsaveAccessibilityService.instance?.hideOverlays()
            Toast.makeText(this, "Đã ẩn thanh nổi", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
    }

    private fun updatePermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = UnsaveAccessibilityService.instance != null
        val overlayText = if (overlayOk) "✓ Đã bật" else "✗ Chưa bật"
        val a11yText = if (a11yOk) "✓ Đã bật" else "✗ Chưa bật"
        tvPermStatus.text = "Hiển thị đè: $overlayText   |   Trợ năng: $a11yText"
    }

    private fun loadConfigIntoUi() {
        val cfg = prefs.loadConfig()
        etBatchSize.setText(cfg.batchSize.toString())
        etRestMinutes.setText(cfg.restAfterBatchMinutes.toString())
        etCooldownMinutes.setText(cfg.cooldownOnFailMinutes.toString())
        etMaxFailStreak.setText(cfg.maxFailStreak.toString())
        etAfterUnsaveMs.setText(cfg.afterUnsaveMs.toString())
        etAfterSwipeMs.setText(cfg.afterSwipeMs.toString())
        etVerifyTimeoutMs.setText(cfg.verifyTimeoutMs.toString())
        etScanRadiusDp.setText(cfg.scanRadiusDp.toString())
        cbPauseOnLeaveTikTok.isChecked = cfg.pauseOnLeaveTikTok
    }

    private fun saveConfigFromUi() {
        val current = prefs.loadConfig()
        val updated = UnsaveConfig(
            batchSize = etBatchSize.text.toString().toIntOrNull() ?: current.batchSize,
            restAfterBatchMinutes = etRestMinutes.text.toString().toIntOrNull() ?: current.restAfterBatchMinutes,
            cooldownOnFailMinutes = etCooldownMinutes.text.toString().toIntOrNull() ?: current.cooldownOnFailMinutes,
            maxFailStreak = etMaxFailStreak.text.toString().toIntOrNull() ?: current.maxFailStreak,
            maxCooldownRetries = current.maxCooldownRetries,
            afterUnsaveMs = etAfterUnsaveMs.text.toString().toLongOrNull() ?: current.afterUnsaveMs,
            afterSwipeMs = etAfterSwipeMs.text.toString().toLongOrNull() ?: current.afterSwipeMs,
            verifyTimeoutMs = etVerifyTimeoutMs.text.toString().toLongOrNull() ?: current.verifyTimeoutMs,
            scanRadiusDp = etScanRadiusDp.text.toString().toIntOrNull() ?: current.scanRadiusDp,
            pauseOnLeaveTikTok = cbPauseOnLeaveTikTok.isChecked
        )
        prefs.saveConfig(updated)
    }
}
