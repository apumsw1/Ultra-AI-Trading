package com.ultravision.aitrader.analysis

import com.ultravision.aitrader.models.ChartDetectionResult
import kotlin.math.abs

data class ChartChangeEvaluation(
    val meaningfulChartChange: Boolean,
    val newCandleDetected: Boolean,
    val priceMovementDetected: Boolean,
    val hammingDistance: Int,
    val gridDeltaRatio: Float,
    val rightEdgeDelta: Float,
    val priceStripDelta: Float,
    val reason: String
)

/**
 * Pure-Kotlin perceptual & local chart-structure comparator.
 * Evaluates perceptual dHash distance, coarse luma grid changes, right-edge candle column activity,
 * and price-axis strip deltas without triggering network requests on minor UI noise or blinking cursors.
 */
object LocalChartComparator {

    const val DHASH_COLS = 9
    const val DHASH_ROWS = 8
    const val DEFAULT_DHASH_THRESHOLD = 5
    const val DEFAULT_RIGHT_EDGE_CANDLE_THRESHOLD = 0.095f
    const val DEFAULT_PRICE_STRIP_THRESHOLD = 0.11f

    /**
     * Computes a 64-bit horizontal difference hash (dHash) from a 9x8 (72-element) grayscale matrix.
     */
    fun computeDHash64(luma9x8: FloatArray): Long {
        if (luma9x8.size < DHASH_COLS * DHASH_ROWS) return 0L
        var hash = 0L
        var bit = 0
        for (row in 0 until DHASH_ROWS) {
            val rowOffset = row * DHASH_COLS
            for (col in 0 until (DHASH_COLS - 1)) {
                val left = luma9x8[rowOffset + col]
                val right = luma9x8[rowOffset + col + 1]
                if (left > right) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int {
        return java.lang.Long.bitCount(a xor b)
    }

    fun meanAbsoluteDifference(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 1f
        var sum = 0f
        for (i in a.indices) {
            sum += abs(a[i] - b[i])
        }
        return sum / a.size.toFloat()
    }

    fun evaluateChange(
        previous: ChartDetectionResult?,
        current: ChartDetectionResult,
        changeThresholdPct: Int = 8
    ): ChartChangeEvaluation {
        if (previous == null) {
            return ChartChangeEvaluation(
                meaningfulChartChange = true,
                newCandleDetected = false,
                priceMovementDetected = false,
                hammingDistance = 64,
                gridDeltaRatio = 1f,
                rightEdgeDelta = 1f,
                priceStripDelta = 1f,
                reason = "Initial chart observation"
            )
        }

        if (previous.frameHash == current.frameHash) {
            return ChartChangeEvaluation(
                meaningfulChartChange = false,
                newCandleDetected = false,
                priceMovementDetected = false,
                hammingDistance = 0,
                gridDeltaRatio = 0f,
                rightEdgeDelta = 0f,
                priceStripDelta = 0f,
                reason = "Identical chart frame — skipped upload"
            )
        }

        val hamming = hammingDistance(previous.perceptualHash, current.perceptualHash)
        val gridDelta = if (previous.lumaGrid.isNotEmpty() && current.lumaGrid.isNotEmpty()) {
            meanAbsoluteDifference(previous.lumaGrid, current.lumaGrid)
        } else {
            // Fallback when synthetic test frames lack pixel grids
            if (previous.frameHash != current.frameHash) 1f else 0f
        }

        val rightEdgeDelta = if (
            previous.rightEdgeSignature.isNotEmpty() && current.rightEdgeSignature.isNotEmpty()
        ) {
            meanAbsoluteDifference(previous.rightEdgeSignature, current.rightEdgeSignature)
        } else {
            0f
        }

        val priceStripDelta = if (
            previous.priceStripSignature.isNotEmpty() && current.priceStripSignature.isNotEmpty()
        ) {
            meanAbsoluteDifference(previous.priceStripSignature, current.priceStripSignature)
        } else {
            0f
        }

        val normalizedGridThreshold = (changeThresholdPct.coerceIn(3, 25) / 100f)
        val dHashChanged = hamming >= DEFAULT_DHASH_THRESHOLD
        val gridChanged = gridDelta >= normalizedGridThreshold
        val newCandleDetected = rightEdgeDelta >= DEFAULT_RIGHT_EDGE_CANDLE_THRESHOLD
        val priceMoved = priceStripDelta >= DEFAULT_PRICE_STRIP_THRESHOLD

        val meaningful = dHashChanged || gridChanged || newCandleDetected || priceMoved

        val reason = when {
            newCandleDetected -> "New candle / right-edge bar activity detected"
            priceMoved -> "Price scale movement threshold crossed"
            dHashChanged || gridChanged -> "Meaningful chart movement detected"
            else -> "Minor UI noise ignored (dHash=$hamming, delta=${(gridDelta * 100).toInt()}%)"
        }

        return ChartChangeEvaluation(
            meaningfulChartChange = meaningful,
            newCandleDetected = newCandleDetected,
            priceMovementDetected = priceMoved,
            hammingDistance = hamming,
            gridDeltaRatio = gridDelta,
            rightEdgeDelta = rightEdgeDelta,
            priceStripDelta = priceStripDelta,
            reason = reason
        )
    }
}
