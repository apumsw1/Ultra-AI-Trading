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
    val reason: String
)

data class ConnectionTestResult(
    val reachable: Boolean,
    val statusCode: Int?,
    val message: String,
    val latencyMs: Long
)
