package com.ultravision.aitrader.analysis

import android.graphics.Bitmap
import android.graphics.Color
import com.ultravision.aitrader.models.ChartDetectionResult
import java.security.MessageDigest
import kotlin.math.abs

class ChartDetectionManager {

    /**
     * Evaluates a captured screen bitmap locally:
     * 1) Protected/black screen detection (FLAG_SECURE produces uniform black frames)
     * 2) Visual chart likelihood (candlestick colors, contrast grid lines, edge transitions)
     * 3) Frame SHA-256 + 64-bit dHash + 12x12 luma grid + right-edge candle & price-strip signatures
     */
    fun inspectFrame(bitmap: Bitmap, jpegBytes: ByteArray): ChartDetectionResult {
        val frameHash = computeSha256(jpegBytes)

        val width = bitmap.width
        val height = bitmap.height
        if (width < 64 || height < 64) {
            return ChartDetectionResult(
                chartLikelyVisible = false,
                isBlackOrProtected = true,
                frameHash = frameHash,
                meanLuminance = 0f,
                reason = "Captured frame resolution too small."
            )
        }

        val startX = (width * 0.04f).toInt()
        val endX = (width * 0.96f).toInt()
        val startY = (height * 0.06f).toInt()
        val endY = (height * 0.94f).toInt()
        val stepX = ((endX - startX) / 40).coerceAtLeast(4)
        val stepY = ((endY - startY) / 48).coerceAtLeast(4)

        var totalSamples = 0
        var luminanceSum = 0.0
        var nonBlackSamples = 0
        var bullishOrBearishPixels = 0
        var highContrastTransitions = 0
        var prevLuma = -1f

        var y = startY
        while (y < endY) {
            var x = startX
            while (x < endX) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f

                luminanceSum += luma
                totalSamples++
                if (luma > 0.03f) {
                    nonBlackSamples++
                }

                val isGreenCandle = g > r + 24 && g > b + 14 && g > 76
                val isRedCandle = r > g + 24 && r > b + 14 && r > 86
                if (isGreenCandle || isRedCandle) {
                    bullishOrBearishPixels++
                }

                if (prevLuma >= 0f && abs(luma - prevLuma) > 0.14f) {
                    highContrastTransitions++
                }
                prevLuma = luma
                x += stepX
            }
            prevLuma = -1f
            y += stepY
        }

        if (totalSamples == 0) {
            return ChartDetectionResult(
                chartLikelyVisible = false,
                isBlackOrProtected = true,
                frameHash = frameHash,
                meanLuminance = 0f,
                reason = "No readable pixels in captured frame."
            )
        }

        val meanLuminance = (luminanceSum / totalSamples).toFloat()
        val nonBlackRatio = nonBlackSamples.toFloat() / totalSamples
        val candleColorRatio = bullishOrBearishPixels.toFloat() / totalSamples
        val edgeRatio = highContrastTransitions.toFloat() / totalSamples

        if (nonBlackRatio < 0.04f || meanLuminance < 0.015f) {
            return ChartDetectionResult(
                chartLikelyVisible = false,
                isBlackOrProtected = true,
                frameHash = frameHash,
                meanLuminance = meanLuminance,
                reason = "Screen appears black or protected by app security policy."
            )
        }

        // Compute perceptual dHash (9x8), 12x12 luma grid, right-edge candle column & price-strip signatures
        val dHashMatrix = sampleRegionLumaGrid(
            bitmap = bitmap,
            leftPct = 0.03f,
            rightPct = 0.90f,
            topPct = 0.06f,
            bottomPct = 0.92f,
            cols = LocalChartComparator.DHASH_COLS,
            rows = LocalChartComparator.DHASH_ROWS
        )
        val perceptualHash = LocalChartComparator.computeDHash64(dHashMatrix)

        val lumaGrid = sampleRegionLumaGrid(
            bitmap = bitmap,
            leftPct = 0.03f,
            rightPct = 0.95f,
            topPct = 0.06f,
            bottomPct = 0.92f,
            cols = 12,
            rows = 12
        )

        val rightEdgeSignature = sampleRightEdgeCandleSignature(bitmap)
        val priceStripSignature = sampleRegionLumaGrid(
            bitmap = bitmap,
            leftPct = 0.86f,
            rightPct = 0.99f,
            topPct = 0.08f,
            bottomPct = 0.90f,
            cols = 2,
            rows = 16
        )

        val chartLikely = candleColorRatio >= 0.004f || edgeRatio >= 0.035f
        val reason = if (chartLikely) {
            "Chart structure detected"
        } else {
            "No clear trading chart structure detected on screen"
        }

        return ChartDetectionResult(
            chartLikelyVisible = chartLikely,
            isBlackOrProtected = false,
            frameHash = frameHash,
            meanLuminance = meanLuminance,
            reason = reason,
            perceptualHash = perceptualHash,
            lumaGrid = lumaGrid,
            rightEdgeSignature = rightEdgeSignature,
            priceStripSignature = priceStripSignature
        )
    }

    private fun sampleRegionLumaGrid(
        bitmap: Bitmap,
        leftPct: Float,
        rightPct: Float,
        topPct: Float,
        bottomPct: Float,
        cols: Int,
        rows: Int
    ): FloatArray {
        val result = FloatArray(cols * rows)
        val minX = (bitmap.width * leftPct).toInt().coerceIn(0, bitmap.width - 1)
        val maxX = (bitmap.width * rightPct).toInt().coerceIn(minX + 1, bitmap.width)
        val minY = (bitmap.height * topPct).toInt().coerceIn(0, bitmap.height - 1)
        val maxY = (bitmap.height * bottomPct).toInt().coerceIn(minY + 1, bitmap.height)

        val spanX = (maxX - minX).toFloat()
        val spanY = (maxY - minY).toFloat()

        for (r in 0 until rows) {
            val y = (minY + ((r + 0.5f) / rows) * spanY).toInt().coerceIn(0, bitmap.height - 1)
            for (c in 0 until cols) {
                val x = (minX + ((c + 0.5f) / cols) * spanX).toInt().coerceIn(0, bitmap.width - 1)
                val pixel = bitmap.getPixel(x, y)
                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)
                result[r * cols + c] = (0.299f * red + 0.587f * green + 0.114f * blue) / 255f
            }
        }
        return result
    }

    /**
     * Captures vertical candlestick density & polarity in the right-most active chart columns
     * (x: 68%..86% just left of the price axis) to detect newly printed candles or rapid wick changes.
     */
    private fun sampleRightEdgeCandleSignature(bitmap: Bitmap): FloatArray {
        val cols = 6
        val rows = 12
        val signature = FloatArray(cols * rows)
        val minX = (bitmap.width * 0.68f).toInt().coerceIn(0, bitmap.width - 1)
        val maxX = (bitmap.width * 0.86f).toInt().coerceIn(minX + 1, bitmap.width)
        val minY = (bitmap.height * 0.10f).toInt().coerceIn(0, bitmap.height - 1)
        val maxY = (bitmap.height * 0.88f).toInt().coerceIn(minY + 1, bitmap.height)

        val spanX = (maxX - minX).toFloat()
        val spanY = (maxY - minY).toFloat()

        for (r in 0 until rows) {
            val y = (minY + ((r + 0.5f) / rows) * spanY).toInt().coerceIn(0, bitmap.height - 1)
            for (c in 0 until cols) {
                val x = (minX + ((c + 0.5f) / cols) * spanX).toInt().coerceIn(0, bitmap.width - 1)
                val pixel = bitmap.getPixel(x, y)
                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)
                val luma = (0.299f * red + 0.587f * green + 0.114f * blue) / 255f
                val candleBias = ((green - red).coerceIn(-128, 128)) / 255f
                signature[r * cols + c] = (luma * 0.65f + (candleBias + 0.5f) * 0.35f).coerceIn(0f, 1f)
            }
        }
        return signature
    }

    companion object {
        fun computeSha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
