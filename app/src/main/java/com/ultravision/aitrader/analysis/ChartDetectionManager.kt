package com.ultravision.aitrader.analysis

import android.graphics.Bitmap
import android.graphics.Color
import com.ultravision.aitrader.models.ChartDetectionResult
import java.security.MessageDigest
import kotlin.math.abs

class ChartDetectionManager {

    /**
     * Evaluates a captured screen bitmap for:
     * 1) Protected/black screen detection (FLAG_SECURE produces uniform black frames)
     * 2) Visual chart likelihood (candlestick colors, contrast grid lines, edge transitions)
     * 3) Frame hash for duplicate-frame suppression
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

        // Sample central 80% region where trading charts appear
        val startX = (width * 0.08f).toInt()
        val endX = (width * 0.92f).toInt()
        val startY = (height * 0.12f).toInt()
        val endY = (height * 0.88f).toInt()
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

                // Typical candlestick/indicator hues (emerald/green or red/crimson or cyan/amber)
                val isGreenCandle = g > r + 25 && g > b + 15 && g > 80
                val isRedCandle = r > g + 25 && r > b + 15 && r > 90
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

        // Charts contain either colored candlesticks/lines or dense axis/grid contrast edges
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
            reason = reason
        )
    }

    companion object {
        fun computeSha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
