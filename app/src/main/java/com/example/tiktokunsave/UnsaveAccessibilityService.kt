package com.example.tiktokunsave

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlin.random.Random

class UnsaveAccessibilityService : AccessibilityService() {

    private lateinit var prefs: AppPrefs
    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    private var hudView: View? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var targetView: View? = null
    private var targetParams: WindowManager.LayoutParams? = null

    private var tvHudStatus: TextView? = null
    private var btnHudToggle: Button? = null
    private var btnHudTest: Button? = null
    private var btnHudSkipWait: Button? = null

    private val isRunning = AtomicBoolean(false)
    private val skipWait = AtomicBoolean(false)
    @Volatile private var workerThread: Thread? = null
    @Volatile private var lastScreenshotTime = 0L
    @Volatile private var config: UnsaveConfig = UnsaveConfig()

    private var unsavedTotal = 0
    private var skippedTotal = 0
    private var batchUnsaved = 0
    private var failStreak = 0
    private var cooldownRetries = 0
    private var unknownStreak = 0

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        config = prefs.loadConfig()
        instance = this
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning.get() || !config.pauseOnLeaveTikTok) return
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        val allowed = pkg == packageName ||
            pkg == TIKTOK_GLOBAL ||
            pkg == TIKTOK_ASIA ||
            pkg == "com.android.systemui" ||
            pkg.contains("inputmethod", ignoreCase = true) ||
            pkg.contains("keyboard", ignoreCase = true) ||
            pkg.contains("honeyboard", ignoreCase = true) ||
            pkg.contains("gboard", ignoreCase = true)

        if (!allowed) {
            stopAutomation("Đã dừng (rời khỏi TikTok)")
        }
    }

    override fun onInterrupt() {
        stopAutomation("Bị gián đoạn bởi hệ thống")
    }

    override fun onDestroy() {
        stopAutomation("Dịch vụ đã tắt")
        hideOverlays()
        screenshotExecutor.shutdownNow()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun reloadConfig() {
        config = prefs.loadConfig()
        mainHandler.post {
            val tv = targetView ?: return@post
            val tp = targetParams ?: return@post
            tp.width = dpToPx(config.scanWidthDp)
            tp.height = dpToPx(config.scanHeightDp)
            try {
                windowManager.updateViewLayout(tv, tp)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    fun showOverlays() {
        config = prefs.loadConfig()
        mainHandler.post {
            if (hudView != null || targetView != null) {
                reloadConfig()
                updateHudStatus("Sẵn sàng — phủ dải vàng lên cột nút Lưu")
                return@post
            }
            addTargetOverlay()
            addHudOverlay()
        }
    }

    fun hideOverlays() {
        stopAutomation(null)
        mainHandler.post {
            hudView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            targetView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            hudView = null
            hudParams = null
            targetView = null
            targetParams = null
            tvHudStatus = null
            btnHudToggle = null
            btnHudTest = null
            btnHudSkipWait = null
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun addTargetOverlay() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_target, null)
        val bounds = currentScreenBounds()
        val widthPx = dpToPx(config.scanWidthDp)
        val heightPx = dpToPx(config.scanHeightDp)
        val defaultX = (bounds.width() * 0.90f).roundToInt() - widthPx / 2
        val defaultY = (bounds.height() * 0.62f).roundToInt() - heightPx / 2

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getTargetX(defaultX).coerceIn(0, (bounds.width() - widthPx).coerceAtLeast(0))
            y = prefs.getTargetY(defaultY).coerceIn(0, (bounds.height() - heightPx).coerceAtLeast(0))
        }

        view.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (isRunning.get()) return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val b = currentScreenBounds()
                        params.x = (startX + (event.rawX - touchX)).roundToInt()
                            .coerceIn(0, (b.width() - params.width).coerceAtLeast(0))
                        params.y = (startY + (event.rawY - touchY)).roundToInt()
                            .coerceIn(0, (b.height() - params.height).coerceAtLeast(0))
                        try {
                            windowManager.updateViewLayout(v, params)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        prefs.saveTargetPosition(params.x, params.y)
                        return true
                    }
                }
                return false
            }
        })

        targetView = view
        targetParams = params
        windowManager.addView(view, params)
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun addHudOverlay() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_hud, null)
        val bounds = currentScreenBounds()
        val defaultX = dpToPx(12)
        val defaultY = dpToPx(48)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getHudX(defaultX).coerceIn(0, (bounds.width() - dpToPx(100)).coerceAtLeast(0))
            y = prefs.getHudY(defaultY).coerceIn(0, (bounds.height() - dpToPx(60)).coerceAtLeast(0))
        }

        tvHudStatus = view.findViewById(R.id.tvHudStatus)
        btnHudToggle = view.findViewById(R.id.btnHudToggle)
        btnHudTest = view.findViewById(R.id.btnHudTest)
        btnHudSkipWait = view.findViewById(R.id.btnHudSkipWait)
        val btnClose = view.findViewById<Button>(R.id.btnHudClose)
        val dragHandle = view.findViewById<View>(R.id.tvDragHandle)

        val dragListener = object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val b = currentScreenBounds()
                        params.x = (startX + (event.rawX - touchX)).roundToInt()
                            .coerceIn(0, (b.width() - dpToPx(80)).coerceAtLeast(0))
                        params.y = (startY + (event.rawY - touchY)).roundToInt()
                            .coerceIn(0, (b.height() - dpToPx(40)).coerceAtLeast(0))
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        prefs.saveHudPosition(params.x, params.y)
                        return true
                    }
                }
                return false
            }
        }
        dragHandle.setOnTouchListener(dragListener)
        tvHudStatus?.setOnTouchListener(dragListener)

        btnHudTest?.setOnClickListener { runColorProbe() }
        btnHudToggle?.setOnClickListener {
            if (isRunning.get()) stopAutomation("Đã dừng thủ công") else startAutomation()
        }
        btnHudSkipWait?.setOnClickListener { skipWait.set(true) }
        btnClose.setOnClickListener { hideOverlays() }

        hudView = view
        hudParams = params
        windowManager.addView(view, params)
    }

    private fun runColorProbe() {
        if (isRunning.get()) return
        updateHudStatus("Đang kiểm tra màu...")
        Thread {
            val result = captureAndAnalyze()
            if (result == null) {
                updateHudStatus("Lỗi chụp màn hình — thử lại sau 1s")
            } else {
                val oPct = (result.orangeRatio * 100f).roundToInt()
                val wPct = (result.whiteRatio * 100f).roundToInt()
                updateHudStatus("Test: ${result.shortLabel()} (cam ${oPct}%, trắng ${wPct}%)")
            }
        }.start()
    }

    private fun startAutomation() {
        if (isRunning.getAndSet(true)) return
        config = prefs.loadConfig()
        unsavedTotal = 0
        skippedTotal = 0
        batchUnsaved = 0
        failStreak = 0
        cooldownRetries = 0
        unknownStreak = 0
        skipWait.set(false)

        mainHandler.post {
            setTargetTouchable(false)
            setKeepScreenOn(true)
            btnHudToggle?.text = "Dừng"
            btnHudToggle?.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFFE2C55.toInt())
            btnHudTest?.isEnabled = false
            btnHudSkipWait?.visibility = View.GONE
            updateHudStatus("Đang bắt đầu...")
        }

        val t = Thread { runLoop() }
        workerThread = t
        t.start()
    }

    private fun stopAutomation(reason: String?) {
        val wasRunning = isRunning.getAndSet(false)
        skipWait.set(true)
        workerThread?.interrupt()
        workerThread = null

        mainHandler.post {
            setTargetTouchable(true)
            setKeepScreenOn(false)
            btnHudToggle?.text = "Chạy"
            btnHudToggle?.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF2B8A3E.toInt())
            btnHudTest?.isEnabled = true
            btnHudSkipWait?.visibility = View.GONE
            if (reason != null && (wasRunning || tvHudStatus != null)) {
                updateHudStatus("$reason | Bỏ lưu: $unsavedTotal | Bỏ qua: $skippedTotal")
            }
        }
    }

    private fun runLoop() {
        try {
            while (isRunning.get()) {
                val detected = captureAndAnalyze()
                if (!isRunning.get()) break

                if (detected == null) {
                    updateHudStatus("Chụp màn hình lỗi, thử lại...")
                    sleepInterruptible(1200L)
                    continue
                }

                when (detected.state) {
                    IconState.SAVED_ORANGE -> {
                        unknownStreak = 0
                        updateHudStatus("Thấy CAM → đang bấm bỏ lưu...")
                        val tapped = performTap(detected.tapX, detected.tapY)
                        if (!tapped) {
                            updateHudStatus("Lỗi gửi chạm, thử lại...")
                            sleepInterruptible(1000L)
                            continue
                        }

                        // Wait until the EXACT tapped bookmark location turns WHITE
                        val turnedWhite = waitUntilWhite(detected.tapX, detected.tapY, config.verifyTimeoutMs)
                        if (!isRunning.get()) break

                        if (turnedWhite) {
                            failStreak = 0
                            cooldownRetries = 0
                            unsavedTotal++
                            batchUnsaved++
                            updateHudStatus("✓ Bỏ lưu: $unsavedTotal | Đợt: $batchUnsaved/${config.batchSize} | Bỏ qua: $skippedTotal")

                            if (batchUnsaved >= config.batchSize) {
                                batchUnsaved = 0
                                enterCooldown(config.restAfterBatchMinutes, "Xong đợt ${config.batchSize}")
                                if (!isRunning.get()) break
                            } else {
                                sleepInterruptible(config.afterUnsaveMs)
                                if (!isRunning.get()) break
                                performSwipeUp()
                                sleepInterruptible(config.afterSwipeMs)
                            }
                        } else {
                            failStreak++
                            updateHudStatus("⚠ Chưa chuyển trắng ($failStreak/${config.maxFailStreak})")
                            if (failStreak >= config.maxFailStreak) {
                                cooldownRetries++
                                if (cooldownRetries > config.maxCooldownRetries) {
                                    stopAutomation("Đã nghỉ ${config.maxCooldownRetries} lần vẫn lỗi")
                                    break
                                }
                                enterCooldown(
                                    config.cooldownOnFailMinutes,
                                    "Chậm/chặn lần $cooldownRetries/${config.maxCooldownRetries}"
                                )
                                if (!isRunning.get()) break
                                // On resume, probe 1 video before resetting streak fully
                                failStreak = config.maxFailStreak - 1
                            } else {
                                sleepInterruptible(1000L)
                            }
                        }
                    }

                    IconState.UNSAVED_WHITE -> {
                        unknownStreak = 0
                        skippedTotal++
                        updateHudStatus("Trắng (bỏ qua: $skippedTotal) | Bỏ lưu: $unsavedTotal")
                        performSwipeUp()
                        sleepInterruptible(config.afterSwipeMs)
                    }

                    IconState.UNKNOWN -> {
                        unknownStreak++
                        updateHudStatus("Không thấy nút Lưu ($unknownStreak/5)")
                        if (unknownStreak >= 5) {
                            stopAutomation("Dừng: không thấy nút Lưu (CAPTCHA/hết list?)")
                            break
                        }
                        sleepInterruptible(1500L)
                    }
                }
            }
        } catch (_: InterruptedException) {
            // Stopped cleanly
        }
    }

    private fun waitUntilWhite(tapX: Float, tapY: Float, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        val halfBoxPx = dpToPx(24)
        // Give TikTok UI a brief moment to react before polling screenshot
        sleepInterruptible(650L)
        while (isRunning.get() && System.currentTimeMillis() < deadline) {
            val res = captureAndAnalyzeTight(tapX, tapY, halfBoxPx)
            if (res != null && res.state == IconState.UNSAVED_WHITE) {
                return true
            }
            sleepInterruptible(450L)
        }
        return false
    }

    private fun enterCooldown(minutes: Int, label: String) {
        skipWait.set(false)
        mainHandler.post { btnHudSkipWait?.visibility = View.VISIBLE }
        val endAt = System.currentTimeMillis() + minutes * 60_000L
        try {
            while (isRunning.get() && !skipWait.get() && System.currentTimeMillis() < endAt) {
                val leftSec = ((endAt - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                val mm = leftSec / 60L
                val ss = leftSec % 60L
                updateHudStatus("$label | Tự chạy sau %02d:%02d | Bỏ lưu: $unsavedTotal".format(mm, ss))
                sleepInterruptible(1000L)
            }
        } finally {
            skipWait.set(false)
            mainHandler.post { btnHudSkipWait?.visibility = View.GONE }
        }
    }

    private fun captureAndAnalyze(): DetectionResult? {
        val tv = targetView ?: return null

        // Respect Android's screenshot interval throttle (~1000ms)
        val sinceLast = System.currentTimeMillis() - lastScreenshotTime
        if (sinceLast < MIN_SCREENSHOT_INTERVAL_MS) {
            sleepInterruptible(MIN_SCREENSHOT_INTERVAL_MS - sinceLast)
        }
        if (isRunning.get().not() && Thread.currentThread() === workerThread) return null

        val screenRect = Rect()
        val locReady = CountDownLatch(1)
        mainHandler.post {
            val loc = IntArray(2)
            tv.getLocationOnScreen(loc)
            screenRect.set(loc[0], loc[1], loc[0] + tv.width, loc[1] + tv.height)
            // Hide target ring so we never read our own yellow dashed border pixels
            tv.visibility = View.INVISIBLE
            locReady.countDown()
        }
        locReady.await(500L, TimeUnit.MILLISECONDS)
        sleepInterruptible(90L)

        var softwareBitmap: Bitmap? = null
        try {
            softwareBitmap = takeScreenshotBlocking()
            val bmp = softwareBitmap ?: return null

            val bounds = currentScreenBounds()
            val scaleX = if (bounds.width() > 0) bmp.width.toFloat() / bounds.width() else 1f
            val scaleY = if (bounds.height() > 0) bmp.height.toFloat() / bounds.height() else 1f

            val scaledRect = Rect(
                (screenRect.left * scaleX).roundToInt(),
                (screenRect.top * scaleY).roundToInt(),
                (screenRect.right * scaleX).roundToInt(),
                (screenRect.bottom * scaleY).roundToInt()
            )
            val fallbackX = screenRect.exactCenterX()
            val fallbackY = screenRect.exactCenterY()

            val analysis = BookmarkColorDetector.scanStrip(
                bitmap = bmp,
                stripRect = scaledRect,
                density = resources.displayMetrics.density * scaleX
            )
            return analysis.copy(
                tapX = if (scaleX != 0f) analysis.tapX / scaleX else fallbackX,
                tapY = if (scaleY != 0f) analysis.tapY / scaleY else fallbackY
            )
        } finally {
            softwareBitmap?.recycle()
            mainHandler.post { tv.visibility = View.VISIBLE }
        }
    }

    private fun captureAndAnalyzeTight(centerX: Float, centerY: Float, halfBoxPx: Int): DetectionResult? {
        val tv = targetView ?: return null

        val sinceLast = System.currentTimeMillis() - lastScreenshotTime
        if (sinceLast < MIN_SCREENSHOT_INTERVAL_MS) {
            sleepInterruptible(MIN_SCREENSHOT_INTERVAL_MS - sinceLast)
        }
        if (isRunning.get().not() && Thread.currentThread() === workerThread) return null

        val hideReady = CountDownLatch(1)
        mainHandler.post {
            tv.visibility = View.INVISIBLE
            hideReady.countDown()
        }
        hideReady.await(500L, TimeUnit.MILLISECONDS)
        sleepInterruptible(80L)

        var softwareBitmap: Bitmap? = null
        try {
            softwareBitmap = takeScreenshotBlocking()
            val bmp = softwareBitmap ?: return null

            val bounds = currentScreenBounds()
            val scaleX = if (bounds.width() > 0) bmp.width.toFloat() / bounds.width() else 1f
            val scaleY = if (bounds.height() > 0) bmp.height.toFloat() / bounds.height() else 1f

            val tightRect = Rect(
                ((centerX - halfBoxPx) * scaleX).roundToInt(),
                ((centerY - halfBoxPx) * scaleY).roundToInt(),
                ((centerX + halfBoxPx) * scaleX).roundToInt(),
                ((centerY + halfBoxPx) * scaleY).roundToInt()
            )
            return BookmarkColorDetector.analyzeTightBox(
                bitmap = bmp,
                box = tightRect,
                fallbackX = centerX,
                fallbackY = centerY
            )
        } finally {
            softwareBitmap?.recycle()
            mainHandler.post { tv.visibility = View.VISIBLE }
        }
    }

    private fun takeScreenshotBlocking(allowRetry: Boolean = true): Bitmap? {
        val latch = CountDownLatch(1)
        var outBitmap: Bitmap? = null
        var errorCode = 0

        lastScreenshotTime = System.currentTimeMillis()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            screenshotExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hwBuffer = screenshot.hardwareBuffer
                    try {
                        val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                        if (wrapped != null) {
                            try {
                                outBitmap = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                wrapped.recycle()
                            }
                        }
                    } catch (_: Exception) {
                        outBitmap = null
                    } finally {
                        hwBuffer.close()
                        latch.countDown()
                    }
                }

                override fun onFailure(code: Int) {
                    errorCode = code
                    latch.countDown()
                }
            }
        )

        latch.await(3000L, TimeUnit.MILLISECONDS)
        if (outBitmap == null && allowRetry && errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            sleepInterruptible(600L)
            return takeScreenshotBlocking(allowRetry = false)
        }
        return outBitmap
    }

    private fun performTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 70L)
        return dispatchGestureBlocking(GestureDescription.Builder().addStroke(stroke).build())
    }

    private fun performSwipeUp(): Boolean {
        val b = currentScreenBounds()
        // Swipe in the open mid-left area to avoid:
        // - center-bottom photo/slideshow pagination dots (~50% X, ~72%-80% Y)
        // - right-side action icons (~84%-100% X)
        // - Android edge back gesture (0%-6% X)
        val jitterX = Random.nextInt(-16, 17).toFloat()
        val startX = b.width() * 0.32f + jitterX
        val endX = b.width() * 0.32f + Random.nextInt(-12, 13).toFloat()
        val startY = b.height() * 0.60f + Random.nextInt(-18, 19).toFloat()
        val endY = b.height() * 0.20f + Random.nextInt(-18, 19).toFloat()

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val duration = Random.nextLong(200L, 260L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        return dispatchGestureBlocking(GestureDescription.Builder().addStroke(stroke).build())
    }

    private fun dispatchGestureBlocking(gesture: GestureDescription): Boolean {
        val latch = CountDownLatch(1)
        var completed = false
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completed = false
                    latch.countDown()
                }
            },
            mainHandler
        )
        if (!dispatched) return false
        latch.await(2000L, TimeUnit.MILLISECONDS)
        return completed
    }

    private fun setTargetTouchable(touchable: Boolean) {
        val tv = targetView ?: return
        val tp = targetParams ?: return
        tp.flags = if (touchable) {
            tp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            tp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        try {
            windowManager.updateViewLayout(tv, tp)
        } catch (_: Exception) {
        }
    }

    private fun setKeepScreenOn(keepOn: Boolean) {
        val hv = hudView ?: return
        val hp = hudParams ?: return
        hp.flags = if (keepOn) {
            hp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            hp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        try {
            windowManager.updateViewLayout(hv, hp)
        } catch (_: Exception) {
        }
    }

    private fun updateHudStatus(message: String) {
        mainHandler.post {
            tvHudStatus?.text = message
        }
    }

    private fun sleepInterruptible(ms: Long) {
        if (ms <= 0L) return
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (!isRunning.get() && Thread.currentThread() === workerThread) return
            val chunk = (end - System.currentTimeMillis()).coerceAtMost(100L)
            if (chunk > 0L) Thread.sleep(chunk)
        }
    }

    private fun currentScreenBounds(): Rect = windowManager.maximumWindowMetrics.bounds

    private fun dpToPx(dp: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp.toFloat(),
        resources.displayMetrics
    ).roundToInt()

    companion object {
        private const val MIN_SCREENSHOT_INTERVAL_MS = 1000L
        const val TIKTOK_GLOBAL = "com.zhiliaoapp.musically"
        const val TIKTOK_ASIA = "com.ss.android.ugc.trill"

        @Volatile
        var instance: UnsaveAccessibilityService? = null
            private set
    }
}
