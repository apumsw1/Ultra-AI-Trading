package com.ultravision.aitrader.models

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

enum class TrendDirection {
    BULLISH,
    BEARISH,
    NEUTRAL;

    companion object {
        fun fromRaw(raw: String?): TrendDirection {
            return when (raw?.trim()?.uppercase()) {
                "BULLISH", "UP", "UPTREND" -> BULLISH
                "BEARISH", "DOWN", "DOWNTREND" -> BEARISH
                else -> NEUTRAL
            }
        }
    }
}

data class DailyUsageInfo(
    val utcDay: String,
    val resetAtUtc: String,
    val requestsToday: Int,
    val dailyRequestCap: Int,
    val estimatedNeuronsToday: Int,
    val dailyNeuronBudget: Int,
    val isEstimated: Boolean,
    val globalEnforced: Boolean
)

data class AnalysisResult(
    val success: Boolean,
    val timestamp: String,
    val asset: String,
    val timeframe: String,
    val currentPrice: String,
    val trend: TrendDirection,
    val trendStrength: String,
    val confidence: Int,
    val support: List<String>,
    val resistance: List<String>,
    val observations: List<String>,
    val breakoutPossibility: String,
    val pullbackPossibility: String,
    val candlestickPatterns: List<String>,
    val momentum: String,
    val volatility: String,
    val movingAverages: String,
    val rsiMacd: String,
    val bullishScenario: String,
    val bearishScenario: String,
    val invalidatingConditions: String,
    val riskWarning: String,
    val reasoningSummary: String,
    val insufficientInformation: Boolean,
    val statusMessage: String = "",
    val usageInfo: DailyUsageInfo? = null
) {
    companion object {
        const val INSUFFICIENT_INFO_TEXT = "Insufficient visual information."

        fun insufficient(timestamp: String, reason: String = INSUFFICIENT_INFO_TEXT): AnalysisResult {
            return AnalysisResult(
                success = true,
                timestamp = timestamp,
                asset = "UNKNOWN",
                timeframe = "UNKNOWN",
                currentPrice = "UNREADABLE",
                trend = TrendDirection.NEUTRAL,
                trendStrength = "Uncertain",
                confidence = 0,
                support = emptyList(),
                resistance = emptyList(),
                observations = listOf(reason),
                breakoutPossibility = "Uncertain — chart details not clearly readable",
                pullbackPossibility = "Uncertain — chart details not clearly readable",
                candlestickPatterns = emptyList(),
                momentum = "Unknown",
                volatility = "Unknown",
                movingAverages = "Not readable",
                rsiMacd = "Not visible",
                bullishScenario = "Awaiting clearer price structure.",
                bearishScenario = "Awaiting clearer price structure.",
                invalidatingConditions = "Insufficient visual data for reliable invalidation levels.",
                riskWarning = "Insufficient visual information. Do not act on unclear chart frames.",
                reasoningSummary = reason,
                insufficientInformation = true,
                statusMessage = INSUFFICIENT_INFO_TEXT
            )
        }
    }
}

data class AnalysisRequestPayload(
    val imageBase64: String,
    val mimeType: String = "image/jpeg",
    val capturedAt: String,
    val frameHash: String? = null,
    val frameWidth: Int,
    val frameHeight: Int,
    val clientVersion: String
)

object AnalysisResponseParser {
    private val gson = Gson()

    fun parseAndValidate(rawJson: String, fallbackTimestamp: String): Result<AnalysisResult> {
        return try {
            val rootElement: JsonElement = JsonParser.parseString(rawJson)
            if (!rootElement.isJsonObject) {
                return Result.failure(IllegalArgumentException("AI backend returned non-object JSON."))
            }
            val obj = rootElement.asJsonObject
            if (!obj.has("success")) {
                return Result.failure(IllegalArgumentException("Missing 'success' field in AI response."))
            }
            val success = obj.get("success").asBoolean
            if (!success) {
                val errMsg = obj.optString("error", "Backend reported unsuccessful analysis.")
                return Result.failure(IllegalStateException(errMsg))
            }

            val timestamp = obj.optString("timestamp", fallbackTimestamp).ifBlank { fallbackTimestamp }
            val insufficient = obj.optBoolean("insufficientInformation", false)
            val confidence = obj.optInt("confidence", 0).coerceIn(0, 100)

            val asset = obj.optString("asset", "UNKNOWN").ifBlank { "UNKNOWN" }
            val timeframe = obj.optString("timeframe", "UNKNOWN").ifBlank { "UNKNOWN" }
            val currentPrice = obj.optString("currentPrice", "UNREADABLE").ifBlank { "UNREADABLE" }
            val trend = TrendDirection.fromRaw(obj.optString("trend", "NEUTRAL"))
            val trendStrength = obj.optString("trendStrength", if (insufficient) "Uncertain" else "Moderate")
            val support = obj.optStringList("support")
            val resistance = obj.optStringList("resistance")
            val observations = obj.optStringList("observations")
            val breakoutPossibility = obj.optString("breakoutPossibility", "Not established")
            val pullbackPossibility = obj.optString("pullbackPossibility", "Not established")
            val candlestickPatterns = obj.optStringList("candlestickPatterns")
            val momentum = obj.optString("momentum", "Unknown")
            val volatility = obj.optString("volatility", "Unknown")
            val movingAverages = obj.optString("movingAverages", "Not identifiable")
            val rsiMacd = obj.optString("rsiMacd", "Not visible")
            val bullishScenario = obj.optString("bullishScenario", "")
            val bearishScenario = obj.optString("bearishScenario", "")
            val invalidatingConditions = obj.optString(
                "invalidatingConditions",
                "Price break beyond identified structural support/resistance invalidates setup."
            )
            val riskWarning = obj.optString(
                "riskWarning",
                "Visual analysis is probabilistic, not financial advice or a guaranteed outcome."
            )
            val reasoningSummary = obj.optString(
                "reasoningSummary",
                observations.firstOrNull() ?: if (insufficient) AnalysisResult.INSUFFICIENT_INFO_TEXT else ""
            )
            val usageInfo = parseUsageInfo(obj.get("usage"))

            if (insufficient && observations.isEmpty()) {
                return Result.success(AnalysisResult.insufficient(timestamp).copy(usageInfo = usageInfo))
            }

            Result.success(
                AnalysisResult(
                    success = true,
                    timestamp = timestamp,
                    asset = asset,
                    timeframe = timeframe,
                    currentPrice = currentPrice,
                    trend = trend,
                    trendStrength = trendStrength,
                    confidence = confidence,
                    support = support,
                    resistance = resistance,
                    observations = if (observations.isEmpty() && insufficient) {
                        listOf(AnalysisResult.INSUFFICIENT_INFO_TEXT)
                    } else {
                        observations
                    },
                    breakoutPossibility = breakoutPossibility,
                    pullbackPossibility = pullbackPossibility,
                    candlestickPatterns = candlestickPatterns,
                    momentum = momentum,
                    volatility = volatility,
                    movingAverages = movingAverages,
                    rsiMacd = rsiMacd,
                    bullishScenario = bullishScenario.ifBlank {
                        if (insufficient) "Insufficient visual information." else "No bullish scenario provided."
                    },
                    bearishScenario = bearishScenario.ifBlank {
                        if (insufficient) "Insufficient visual information." else "No bearish scenario provided."
                    },
                    invalidatingConditions = invalidatingConditions,
                    riskWarning = riskWarning,
                    reasoningSummary = reasoningSummary.ifBlank { AnalysisResult.INSUFFICIENT_INFO_TEXT },
                    insufficientInformation = insufficient,
                    statusMessage = if (insufficient) AnalysisResult.INSUFFICIENT_INFO_TEXT else "Analysis updated",
                    usageInfo = usageInfo
                )
            )
        } catch (ex: Exception) {
            Result.failure(IllegalArgumentException("Invalid AI response payload: ${ex.message}", ex))
        }
    }

    fun parseUsageInfo(el: JsonElement?): DailyUsageInfo? {
        if (el == null || !el.isJsonObject) return null
        val obj = el.asJsonObject
        return runCatching {
            DailyUsageInfo(
                utcDay = obj.optString("utcDay", ""),
                resetAtUtc = obj.optString("resetAtUtc", ""),
                requestsToday = obj.optInt("requestsToday", 0),
                dailyRequestCap = obj.optInt("dailyRequestCap", 180),
                estimatedNeuronsToday = obj.optInt("estimatedNeuronsToday", 0),
                dailyNeuronBudget = obj.optInt("dailyNeuronBudget", 9000),
                isEstimated = obj.optBoolean("isEstimated", true),
                globalEnforced = obj.optBoolean("globalEnforced", false)
            )
        }.getOrNull()
    }

    fun toJson(result: AnalysisResult): String = gson.toJson(result)

    private fun JsonObject.optString(key: String, default: String): String {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asString }.getOrDefault(default)
    }

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asBoolean }.getOrDefault(default)
    }

    private fun JsonObject.optInt(key: String, default: Int): Int {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asInt }.getOrDefault(default)
    }

    private fun JsonObject.optStringList(key: String): List<String> {
        val el = get(key) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            if (item.isJsonNull) null else runCatching { item.asString.trim() }.getOrNull()
        }.filter { it.isNotEmpty() }
    }
}
