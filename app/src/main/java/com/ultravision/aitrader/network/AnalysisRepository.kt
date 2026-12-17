package com.ultravision.aitrader.network

import com.google.gson.JsonParser
import com.ultravision.aitrader.models.AnalysisRequestPayload
import com.ultravision.aitrader.models.AnalysisResponseParser
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ConnectionTestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.SocketTimeoutException

class QuotaExhaustedException(message: String) : IOException(message)

class AnalysisRepository(
    private val apiProvider: (String) -> AnalysisApi,
    private val maxTransientRetries: Int = 1
) {

    suspend fun submitFrameForAnalysis(
        baseUrl: String,
        payload: AnalysisRequestPayload
    ): Result<AnalysisResult> {
        var attempt = 0
        while (true) {
            try {
                val api = apiProvider(baseUrl)
                val response = api.analyzeChart(payload)
                val bodyString = response.body()?.string() ?: response.errorBody()?.string().orEmpty()

                if (!response.isSuccessful) {
                    val code = response.code()
                    val parsedError = extractErrorDetails(bodyString)
                    val retryable = code == 502 || code == 503 || code == 504
                    if (retryable && attempt < maxTransientRetries) {
                        attempt++
                        delay(450L * attempt)
                        continue
                    }

                    if (code == 429 && parsedError.quotaExhausted) {
                        return Result.failure(
                            QuotaExhaustedException(
                                parsedError.message
                                    ?: "Cloudflare Workers AI daily free quota (10,000 Neurons/day) exhausted. Paused until 00:00 UTC reset."
                            )
                        )
                    }

                    val msg = when (code) {
                        401, 403 -> "Authentication rejected ($code). Check App Auth Token."
                        413 -> "Screenshot upload exceeded backend size limit."
                        429 -> parsedError.message ?: "Request throttled. Waiting for next interval."
                        in 500..599 -> parsedError.message ?: "Backend server error ($code)."
                        else -> parsedError.message ?: "HTTP $code from analysis backend."
                    }
                    return Result.failure(IOException(msg))
                }

                if (bodyString.isBlank()) {
                    return Result.failure(IllegalStateException("Empty response from AI backend."))
                }

                return AnalysisResponseParser.parseAndValidate(bodyString, payload.capturedAt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SocketTimeoutException) {
                if (attempt < maxTransientRetries) {
                    attempt++
                    delay(450L * attempt)
                    continue
                }
                return Result.failure(IOException("Request timed out waiting for Workers AI analysis."))
            } catch (io: IOException) {
                return Result.failure(IOException("Network error: ${io.message ?: "Unable to reach backend"}", io))
            } catch (ex: Exception) {
                return Result.failure(ex)
            }
        }
    }

    suspend fun testConnection(baseUrl: String): ConnectionTestResult {
        val started = System.currentTimeMillis()
        return try {
            val api = apiProvider(baseUrl)
            val response = api.checkHealth()
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1)
            val code = response.code()
            val body = response.body()?.string() ?: response.errorBody()?.string().orEmpty()
            if (response.isSuccessful) {
                val healthSummary = parseHealthSummary(body)
                ConnectionTestResult(
                    reachable = true,
                    statusCode = code,
                    message = "Connected (${latency}ms)$healthSummary",
                    latencyMs = latency
                )
            } else {
                ConnectionTestResult(
                    reachable = false,
                    statusCode = code,
                    message = "Backend responded with HTTP $code${if (body.isNotBlank()) ": $body" else ""}",
                    latencyMs = latency
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1)
            ConnectionTestResult(
                reachable = false,
                statusCode = null,
                message = ex.message ?: "Failed to connect to backend",
                latencyMs = latency
            )
        }
    }

    private data class ErrorDetails(val message: String?, val quotaExhausted: Boolean)

    private fun extractErrorDetails(body: String): ErrorDetails {
        if (body.isBlank()) return ErrorDetails(null, false)
        return runCatching {
            val obj = JsonParser.parseString(body).asJsonObject
            val msg = obj.get("error")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
            val flag = obj.get("quotaExhausted")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val inferred = msg?.let {
                it.contains("quota", ignoreCase = true) ||
                    it.contains("neuron", ignoreCase = true) ||
                    it.contains("00:00 UTC", ignoreCase = true)
            } ?: false
            ErrorDetails(msg, flag || inferred)
        }.getOrDefault(ErrorDetails(null, false))
    }

    private fun parseHealthSummary(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            val obj = JsonParser.parseString(body).asJsonObject
            val model = obj.get("model")?.asString ?: ""
            val providerOk = obj.get("providerConfigured")?.asBoolean ?: false
            val authOk = obj.get("authConfigured")?.asBoolean ?: false
            val dailyObj = obj.getAsJsonObject("dailyUsage")
            val usageNote = if (dailyObj != null) {
                val used = dailyObj.get("requestsToday")?.asInt ?: 0
                val cap = dailyObj.get("dailyRequestCap")?.asInt ?: 180
                " · $used/$cap today"
            } else {
                ""
            }
            val warn = buildList {
                if (!providerOk) add("[ai] binding missing")
                if (!authOk) add("APP_AUTH_TOKEN missing")
            }.joinToString(", ")
            if (warn.isEmpty()) " · Workers AI ($model)$usageNote" else " · Workers AI ($model) — Setup needed: $warn"
        }.getOrDefault("")
    }
}
