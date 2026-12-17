package com.ultravision.aitrader.models

data class ChartObservation(
    val id: String,
    val title: String,
    val detail: String,
    val isUncertain: Boolean = false
)

data class ChartDetectionResult(
    val chartLikelyVisible: Boolean,
    val isBlackOrProtected: Boolean,
    val frameHash: String,
    val meanLuminance: Float,
    val reason: String,
    val perceptualHash: Long = 0L,
    val lumaGrid: FloatArray = FloatArray(0),
    val rightEdgeSignature: FloatArray = FloatArray(0),
    val priceStripSignature: FloatArray = FloatArray(0)
)

data class ConnectionTestResult(
    val reachable: Boolean,
    val statusCode: Int?,
    val message: String,
    val latencyMs: Long,
    val usageSummary: String? = null,
    val dailyLimitReached: Boolean = false
)
