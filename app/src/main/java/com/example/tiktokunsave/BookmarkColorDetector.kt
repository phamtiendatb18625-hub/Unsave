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
    // Tight HSV range for TikTok's vivid golden-yellow Bookmark icon (#FACE15 -> H≈49°, S≈0.92, V≈0.98)
    // Rejects skin tones, wood, warm walls, sunset orange, faded yellow, and green-yellow.
    private const val ORANGE_HUE_MIN = 35f
    private const val ORANGE_HUE_MAX = 58f
    private const val ORANGE_SAT_MIN = 0.68f
    private const val ORANGE_VAL_MIN = 0.72f

    // Unsaved bookmark is white / light grey
    private const val WHITE_SAT_MAX = 0.22f
    private const val WHITE_VAL_MIN = 0.65f

    // For a tight verification box right around the tapped bookmark icon
    private const val TIGHT_ORANGE_MIN_RATIO = 0.04f
    private const val TIGHT_WHITE_MIN_RATIO = 0.035f

    // For the tall vertical strip scanning the right-hand action bar
    private const val STRIP_WHITE_MIN_RATIO = 0.025f
    private const val STRIP_WHITE_MAX_RATIO = 0.55f // Above this is likely a bright white dialog/CAPTCHA

    // Isolation check: real bookmark sits cleanly isolated against the video, not inside a yellow wall/shirt
    private const val MAX_HALO_ORANGE_RATIO = 0.16f

    /**
     * Scans a tall vertical strip along TikTok's right action bar to locate the orange/yellow
     * Bookmark icon even when its vertical position shifts between videos.
     *
     * Uses 4 checks to avoid mis-tapping yellow video backgrounds:
     * 1. Tight vivid HSV matching #FACE15
     * 2. Compact icon-sized bounding box and aspect ratio (height/width)
     * 3. Solid upper fill + left-right horizontal symmetry (bookmark silhouette)
     * 4. Outer halo isolation check (rejects clusters surrounded by yellow background)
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
        val sampledCols = ((right - left) + step - 1) / step
        val sampledRows = ((bottom - top) + step - 1) / step
        val orangeMask = BooleanArray(sampledRows * sampledCols)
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
            var cIdx = 0
            var x = left
            val rowOffset = rIdx * sampledCols
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]

                if (h in ORANGE_HUE_MIN..ORANGE_HUE_MAX && s >= ORANGE_SAT_MIN && v >= ORANGE_VAL_MIN) {
                    orangeMask[rowOffset + cIdx] = true
                    totalOrange++
                    rowOrangeCount[rIdx]++
                    rowSumX[rIdx] += x
                    if (x < rowMinX[rIdx]) rowMinX[rIdx] = x
                    if (x > rowMaxX[rIdx]) rowMaxX[rIdx] = x
                } else if (s <= WHITE_SAT_MAX && v >= WHITE_VAL_MIN) {
                    totalWhite++
                }
                totalSampled++
                cIdx++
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

        // Expected TikTok bookmark icon size bounds (adaptive to screen density)
        val minRowPixels = (3 * density / step).toInt().coerceAtLeast(2)
        val minClusterSizePx = (16f * density).coerceAtLeast(22f)
        val maxClusterSizePx = (48f * density).coerceAtLeast(80f)
        val minClusterPixels = ((minClusterSizePx / step) * minRowPixels * 1.1f).toInt().coerceAtLeast(16)
        val maxGapRows = (3f * density / step).toInt().coerceAtLeast(2)
        val haloPadPx = (6f * density).toInt().coerceAtLeast(6)

        data class Cluster(
            val score: Float,
            val tapX: Float,
            val tapY: Float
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
            val aspectRatio = if (widthPx > 0) heightPx.toFloat() / widthPx else 0f

            // Check 1: reasonable icon dimensions & bookmark-like aspect ratio (slightly taller than wide)
            if (cPixels < minClusterPixels ||
                heightPx < minClusterSizePx || heightPx > maxClusterSizePx ||
                widthPx < (minClusterSizePx * 0.72f) || widthPx > maxClusterSizePx ||
                aspectRatio !in 0.78f..1.65f
            ) {
                continue
            }

            // Check 2: solid fill density (real filled bookmark ≈ 0.65–0.85)
            val bboxSampledArea = ((heightPx.toFloat() / step) * (widthPx.toFloat() / step)).coerceAtLeast(1f)
            val fillDensity = cPixels.toFloat() / bboxSampledArea
            if (fillDensity < 0.40f) {
                continue
            }

            val startCol = ((cMinX - left) / step).coerceIn(0, sampledCols - 1)
            val endCol = ((cMaxX - left) / step).coerceIn(startCol, sampledCols - 1)
            val midRow = (startRow + lastActiveRow) / 2

            // Check 3: solid upper half + horizontal symmetry (left half ≈ right half)
            var topFilled = 0
            var topTotal = 0
            var leftFilled = 0
            var rightFilled = 0
            val midCol = (startCol + endCol) / 2

            for (r in startRow..lastActiveRow) {
                val rOff = r * sampledCols
                for (c in startCol..endCol) {
                    val isO = orangeMask[rOff + c]
                    if (r <= midRow) {
                        topTotal++
                        if (isO) topFilled++
                    }
                    if (isO) {
                        if (c < midCol) leftFilled++
                        else if (c > midCol) rightFilled++
                    }
                }
            }
            val topHalfFill = if (topTotal > 0) topFilled.toFloat() / topTotal else 0f
            val symDiff = if (leftFilled + rightFilled > 0) {
                abs(leftFilled - rightFilled).toFloat() / (leftFilled + rightFilled)
            } else 1f
            if (topHalfFill < 0.55f || symDiff > 0.35f) {
                continue
            }

            // Check 4: outer halo isolation check (sample full bitmap around bbox so edges outside strip count too!)
            val bLeft = cMinX
            val bTop = top + startRow * step
            val bRight = (cMaxX + step).coerceAtMost(bitmap.width)
            val bBottom = (top + (lastActiveRow + 1) * step).coerceAtMost(bitmap.height)
            val hLeft = (bLeft - haloPadPx).coerceAtLeast(0)
            val hTop = (bTop - haloPadPx).coerceAtLeast(0)
            val hRight = (bRight + haloPadPx).coerceAtMost(bitmap.width)
            val hBottom = (bBottom + haloPadPx).coerceAtMost(bitmap.height)

            var haloTotal = 0
            var haloOrange = 0
            var hy = hTop
            while (hy < hBottom) {
                var hx = hLeft
                while (hx < hRight) {
                    val insideCluster = hx in bLeft until bRight && hy in bTop until bBottom
                    if (!insideCluster) {
                        val px = bitmap.getPixel(hx, hy)
                        Color.colorToHSV(px, hsv)
                        if (hsv[0] in ORANGE_HUE_MIN..ORANGE_HUE_MAX &&
                            hsv[1] >= ORANGE_SAT_MIN &&
                            hsv[2] >= ORANGE_VAL_MIN
                        ) {
                            haloOrange++
                        }
                        haloTotal++
                    }
                    hx += step
                }
                hy += step
            }
            val haloOrangeRatio = if (haloTotal > 0) haloOrange.toFloat() / haloTotal else 0f
            if (haloOrangeRatio > MAX_HALO_ORANGE_RATIO) {
                continue
            }

            val tapX = cSumX.toFloat() / cPixels
            val tapY = cSumY.toFloat() / cPixels
            val centerPenalty = (abs(tapX - centerX) / stripWidth).coerceIn(0f, 1f)
            val isolationBonus = 1f - haloOrangeRatio
            val score = cPixels * fillDensity * (1f - symDiff * 0.5f) * isolationBonus * (1.2f - centerPenalty * 0.6f)
            if (best == null || score > best.score) {
                best = Cluster(score, tapX, tapY)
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
