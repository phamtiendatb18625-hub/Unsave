package com.example.tiktokunsave

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs

enum class IconState {
    SAVED_ORANGE,
    UNSAVED_WHITE,
    UNKNOWN
}

data class DetectionResult(
    val state: IconState,
    val orangeRatio: Float,
    val whiteRatio: Float,
    val tapX: Float,
    val tapY: Float,
    val relYPercent: Int = -1
) {
    fun shortLabel(): String = when (state) {
        IconState.SAVED_ORANGE -> if (relYPercent >= 0) "CAM (vị trí dọc ${relYPercent}%)" else "CAM (đã lưu)"
        IconState.UNSAVED_WHITE -> "TRẮNG (không thấy cam)"
        IconState.UNKNOWN -> "KHÔNG RÕ"
    }
}

object BookmarkColorDetector {
    // TikTok saved bookmark is warm yellow-orange (#FACE15 -> H≈49°, S≈0.92, V≈0.98)
    private const val ORANGE_HUE_MIN = 22f
    private const val ORANGE_HUE_MAX = 65f
    private const val ORANGE_SAT_MIN = 0.45f
    private const val ORANGE_VAL_MIN = 0.50f

    // Unsaved bookmark is white / light grey
    private const val WHITE_SAT_MAX = 0.22f
    private const val WHITE_VAL_MIN = 0.65f

    // For a tight verification box right around the tapped bookmark icon
    private const val TIGHT_ORANGE_MIN_RATIO = 0.035f
    private const val TIGHT_WHITE_MIN_RATIO = 0.035f

    // For the tall vertical strip scanning the right-hand action bar
    private const val STRIP_WHITE_MIN_RATIO = 0.025f
    private const val STRIP_WHITE_MAX_RATIO = 0.55f // Above this is likely a bright white dialog/CAPTCHA

    /**
     * Scans a tall vertical strip along TikTok's right action bar to locate the orange/yellow
     * Bookmark icon even when its vertical position shifts between videos.
     *
     * Groups adjacent rows containing orange pixels into compact vertical clusters so we never
     * average two unrelated orange areas together.
     */
    fun scanStrip(bitmap: Bitmap, stripRect: Rect, density: Float): DetectionResult {
        val left = stripRect.left.coerceIn(0, bitmap.width - 1)
        val top = stripRect.top.coerceIn(0, bitmap.height - 1)
        val right = stripRect.right.coerceIn(left + 1, bitmap.width)
        val bottom = stripRect.bottom.coerceIn(top + 1, bitmap.height)
        val stripWidth = (right - left).coerceAtLeast(1)
        val stripHeight = (bottom - top).coerceAtLeast(1)
        val centerX = left + stripWidth * 0.5f

        val step = 2
        val hsv = FloatArray(3)
        val sampledRows = ((bottom - top) + step - 1) / step
        val rowOrangeCount = IntArray(sampledRows)
        val rowSumX = LongArray(sampledRows)
        val rowMinX = IntArray(sampledRows) { Int.MAX_VALUE }
        val rowMaxX = IntArray(sampledRows) { Int.MIN_VALUE }

        var totalSampled = 0
        var totalOrange = 0
        var totalWhite = 0

        var rIdx = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]

                if (h in ORANGE_HUE_MIN..ORANGE_HUE_MAX && s >= ORANGE_SAT_MIN && v >= ORANGE_VAL_MIN) {
                    totalOrange++
                    rowOrangeCount[rIdx]++
                    rowSumX[rIdx] += x
                    if (x < rowMinX[rIdx]) rowMinX[rIdx] = x
                    if (x > rowMaxX[rIdx]) rowMaxX[rIdx] = x
                } else if (s <= WHITE_SAT_MAX && v >= WHITE_VAL_MIN) {
                    totalWhite++
                }
                totalSampled++
                x += step
            }
            rIdx++
            y += step
        }

        if (totalSampled == 0) {
            return DetectionResult(IconState.UNKNOWN, 0f, 0f, centerX, top + stripHeight * 0.5f)
        }

        val overallOrangeRatio = totalOrange.toFloat() / totalSampled
        val overallWhiteRatio = totalWhite.toFloat() / totalSampled

        // Expected bookmark icon size bounds (adaptive to screen density)
        val minRowPixels = (3 * density / step).toInt().coerceAtLeast(2)
        val minClusterHeightPx = (14f * density).coerceAtLeast(18f)
        val maxClusterHeightPx = (58f * density).coerceAtLeast(90f)
        val minClusterPixels = ((minClusterHeightPx / step) * minRowPixels * 0.9f).toInt().coerceAtLeast(12)
        val maxGapRows = (4f * density / step).toInt().coerceAtLeast(2)

        data class Cluster(
            val score: Float,
            val tapX: Float,
            val tapY: Float,
            val pixels: Int,
            val heightPx: Int,
            val widthPx: Int
        )

        var best: Cluster? = null
        var i = 0
        while (i < sampledRows) {
            if (rowOrangeCount[i] < minRowPixels) {
                i++
                continue
            }
            val startRow = i
            var lastActiveRow = i
            var gap = 0
            var cPixels = 0
            var cSumX = 0L
            var cSumY = 0L
            var cMinX = Int.MAX_VALUE
            var cMaxX = Int.MIN_VALUE

            while (i < sampledRows) {
                val cnt = rowOrangeCount[i]
                if (cnt >= minRowPixels) {
                    lastActiveRow = i
                    gap = 0
                    val actualY = top + i * step
                    cPixels += cnt
                    cSumX += rowSumX[i]
                    cSumY += cnt.toLong() * actualY
                    if (rowMinX[i] < cMinX) cMinX = rowMinX[i]
                    if (rowMaxX[i] > cMaxX) cMaxX = rowMaxX[i]
                } else {
                    gap++
                    if (gap > maxGapRows) break
                }
                i++
            }

            val heightPx = (lastActiveRow - startRow + 1) * step
            val widthPx = if (cMaxX >= cMinX) (cMaxX - cMinX + step) else 0

            // Filter out tiny speckles and huge flat orange/yellow video backgrounds
            val bboxSampledArea = ((heightPx.toFloat() / step) * (widthPx.toFloat() / step)).coerceAtLeast(1f)
            val fillDensity = cPixels.toFloat() / bboxSampledArea
            val isReasonableSize = cPixels >= minClusterPixels &&
                heightPx >= minClusterHeightPx &&
                heightPx <= maxClusterHeightPx &&
                widthPx <= (stripWidth * 0.96f) &&
                fillDensity >= 0.20f

            if (isReasonableSize) {
                val tapX = cSumX.toFloat() / cPixels
                val tapY = cSumY.toFloat() / cPixels
                // Favor compact clusters centered horizontally inside the right action bar
                val centerPenalty = (abs(tapX - centerX) / stripWidth).coerceIn(0f, 1f)
                val score = cPixels * (1.2f - centerPenalty * 0.6f) * fillDensity
                if (best == null || score > best.score) {
                    best = Cluster(score, tapX, tapY, cPixels, heightPx, widthPx)
                }
            }
        }

        if (best != null) {
            val relY = (((best.tapY - top) / stripHeight) * 100f).toInt().coerceIn(0, 100)
            return DetectionResult(
                state = IconState.SAVED_ORANGE,
                orangeRatio = overallOrangeRatio,
                whiteRatio = overallWhiteRatio,
                tapX = best.tapX,
                tapY = best.tapY,
                relYPercent = relY
            )
        }

        // No orange bookmark cluster found: check if normal white action icons are visible
        val state = when {
            overallWhiteRatio in STRIP_WHITE_MIN_RATIO..STRIP_WHITE_MAX_RATIO -> IconState.UNSAVED_WHITE
            else -> IconState.UNKNOWN
        }
        return DetectionResult(
            state = state,
            orangeRatio = overallOrangeRatio,
            whiteRatio = overallWhiteRatio,
            tapX = centerX,
            tapY = top + stripHeight * 0.5f
        )
    }

    /**
     * Checks a tight box right around the coordinates we just tapped to confirm the
     * Bookmark icon actually changed from orange to white.
     */
    fun analyzeTightBox(bitmap: Bitmap, box: Rect, fallbackX: Float, fallbackY: Float): DetectionResult {
        val left = box.left.coerceIn(0, bitmap.width - 1)
        val top = box.top.coerceIn(0, bitmap.height - 1)
        val right = box.right.coerceIn(left + 1, bitmap.width)
        val bottom = box.bottom.coerceIn(top + 1, bitmap.height)

        val step = 2
        val hsv = FloatArray(3)
        var total = 0
        var orangeCount = 0
        var whiteCount = 0

        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]
                if (h in ORANGE_HUE_MIN..ORANGE_HUE_MAX && s >= ORANGE_SAT_MIN && v >= ORANGE_VAL_MIN) {
                    orangeCount++
                } else if (s <= WHITE_SAT_MAX && v >= WHITE_VAL_MIN) {
                    whiteCount++
                }
                total++
                x += step
            }
            y += step
        }

        if (total == 0) {
            return DetectionResult(IconState.UNKNOWN, 0f, 0f, fallbackX, fallbackY)
        }

        val orangeRatio = orangeCount.toFloat() / total
        val whiteRatio = whiteCount.toFloat() / total
        val state = when {
            orangeRatio >= TIGHT_ORANGE_MIN_RATIO -> IconState.SAVED_ORANGE
            whiteRatio >= TIGHT_WHITE_MIN_RATIO -> IconState.UNSAVED_WHITE
            else -> IconState.UNKNOWN
        }
        return DetectionResult(state, orangeRatio, whiteRatio, fallbackX, fallbackY)
    }
}
