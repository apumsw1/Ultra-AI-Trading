package com.ultravision.aitrader.network

import android.util.Log
import com.google.gson.JsonParser
import com.ultravision.aitrader.models.AnalysisRequestPayload
import com.ultravision.aitrader.models.AnalysisResponseParser
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ConnectionTestResult
import com.ultravision.aitrader.settings.AppSettings
import com.ultravision.aitrader.settings.AppSettingsData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.SocketTimeoutException

class QuotaExhaustedException(message: String) : IOException(message)

/**
 * Raised when POST /api/analyze rejects request validation (HTTP 400/413/415).
 * Proves Cloudflare Worker is reachable; must NOT mark Cloud AI as Offline.
 */
class AnalysisValidationException(message: String) : IOException(message)

class AnalysisRepository(
    private val apiProvider: (String) -> AnalysisApi,
    private val maxTransientRetries: Int = 1
) {

    suspend fun submitFrameForAnalysis(
        baseUrl: String,
        payload: AnalysisRequestPayload
    ): Result<AnalysisResult> {
        val resolvedUrl = baseUrl.trim().ifBlank { AppSettingsData.DEFAULT_BACKEND_URL }
        if (!AppSettings.isValidWorkerUrl(resolvedUrl)) {
            Log.w(TAG, "Blocked analyze call due to invalid Worker URL: $resolvedUrl")
            return Result.failure(
                IOException("Invalid Cloudflare Worker URL. Expected ${AppSettingsData.DEFAULT_BACKEND_URL}.")
            )
        }

        if (payload.imageBase64.isBlank()) {
            Log.w(TAG, "Skipped POST /api/analyze because imageBase64 is blank")
            return Result.failure(AnalysisValidationException("Missing imageBase64 payload."))
        }

        var attempt = 0
        while (true) {
            try {
                val api = apiProvider(resolvedUrl)
                val response = api.analyzeChart(payload)
                val bodyString = response.body()?.string() ?: response.errorBody()?.string().orEmpty()

                if (!response.isSuccessful) {
                    val code = response.code()
                    val parsedError = extractErrorDetails(bodyString)
                    val retryable = code == 502 || code == 503 || code == 504
                    if (retryable && attempt < maxTransientRetries) {
                        attempt++
                        Log.w(TAG, "Retrying POST /api/analyze after HTTP $code (attempt $attempt)")
                        delay(450L * attempt)
                        continue
                    }

                    if (code == 429 && parsedError.quotaExhausted) {
                        Log.w(TAG, "Cloudflare daily quota exhausted (HTTP 429): ${parsedError.message}")
                        return Result.failure(
                            QuotaExhaustedException(
                                parsedError.message
                                    ?: "Cloudflare Workers AI daily free quota (10,000 Neurons/day) exhausted. Deferred until 00:00 UTC reset."
                            )
                        )
                    }

                    // HTTP 400/413/415 from /api/analyze means Worker IS online and validated payload
                    if (code == 400 || code == 413 || code == 415) {
                        val validationMsg = parsedError.message ?: when (code) {
                            413 -> "Cropped screenshot exceeded Worker upload size limit."
                            415 -> "Unsupported image MIME type for chart analysis."
                            else -> "Chart analysis validation error (HTTP 400)."
                        }
                        Log.w(TAG, "POST /api/analyze validation response HTTP $code (Worker ONLINE): $validationMsg")
                        return Result.failure(AnalysisValidationException(validationMsg))
                    }

                    val msg = when (code) {
                        401, 403 -> "Worker rejected request ($code). Check optional App Auth Token in Settings."
                        404 -> "Worker endpoint /api/analyze not found (404). Verify Worker URL."
                        429 -> parsedError.message ?: "Worker rate limit reached. Waiting for cooldown."
                        in 500..599 -> parsedError.message ?: "Cloudflare Worker error ($code)."
                        else -> parsedError.message ?: "HTTP $code from analysis Worker."
                    }
                    Log.e(TAG, "POST /api/analyze failed HTTP $code: $msg")
                    return Result.failure(IOException(msg))
                }

                if (bodyString.isBlank()) {
                    Log.e(TAG, "Empty HTTP 200 body from POST /api/analyze")
                    return Result.failure(IllegalStateException("Empty response from AI backend."))
                }

                return AnalysisResponseParser.parseAndValidate(bodyString, payload.capturedAt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ste: SocketTimeoutException) {
                if (attempt < maxTransientRetries) {
                    attempt++
                    Log.w(TAG, "POST /api/analyze timed out; retrying attempt $attempt")
                    delay(450L * attempt)
                    continue
                }
                Log.e(TAG, "POST /api/analyze socket timeout: ${ste.message}")
                return Result.failure(IOException("Request timed out waiting for Workers AI analysis."))
            } catch (io: IOException) {
                Log.e(TAG, "POST /api/analyze network error: ${io.message}")
                return Result.failure(IOException("Network unavailable: ${io.message ?: "Unable to reach Worker"}", io))
            } catch (ex: Exception) {
                Log.e(TAG, "POST /api/analyze unexpected error: ${ex.message}", ex)
                return Result.failure(ex)
            }
        }
    }

    /**
     * Checks Cloudflare Worker health exclusively via GET /api/health.
     * Treats HTTP 200 with JSON ok:true as ONLINE.
     */
    suspend fun testConnection(baseUrl: String): ConnectionTestResult {
        val resolvedUrl = baseUrl.trim().ifBlank { AppSettingsData.DEFAULT_BACKEND_URL }
        if (!AppSettings.isValidWorkerUrl(resolvedUrl)) {
            Log.w(TAG, "Health check skipped — invalid Worker URL: $resolvedUrl")
            return ConnectionTestResult(
                reachable = false,
                statusCode = null,
                message = "Enter a valid Cloudflare Worker HTTPS URL (e.g. ${AppSettingsData.DEFAULT_BACKEND_URL}).",
                latencyMs = 1L
            )
        }

        val started = System.currentTimeMillis()
        return try {
            val api = apiProvider(resolvedUrl)
            val response = api.checkHealth()
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1)
            val code = response.code()
            val body = response.body()?.string() ?: response.errorBody()?.string().orEmpty()

            if (code == 200 && response.isSuccessful) {
                val parsed = parseHealthPayload(body)
                if (parsed != null && parsed.ok) {
                    Log.i(
                        TAG,
                        "GET /api/health ONLINE (${latency}ms) model=${parsed.model} ai=${parsed.providerConfigured} d1=${parsed.d1Configured}"
                    )
                    ConnectionTestResult(
                        reachable = true,
                        statusCode = code,
                        message = "ONLINE (${latency}ms)${parsed.summary}",
                        latencyMs = latency,
                        usageSummary = parsed.usageSummary,
                        dailyLimitReached = parsed.dailyLimitReached
                    )
                } else {
                    Log.w(TAG, "GET /api/health returned HTTP 200 but ok!=true: $body")
                    ConnectionTestResult(
                        reachable = false,
                        statusCode = code,
                        message = "Health check returned ok=false or invalid JSON.",
                        latencyMs = latency
                    )
                }
            } else {
                Log.w(TAG, "GET /api/health failed with HTTP $code: $body")
                ConnectionTestResult(
                    reachable = false,
                    statusCode = code,
                    message = "Worker health check failed (HTTP $code)${if (body.isNotBlank()) ": $body" else ""}",
                    latencyMs = latency
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ste: SocketTimeoutException) {
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1)
            Log.e(TAG, "GET /api/health timed out after ${latency}ms: ${ste.message}")
            ConnectionTestResult(
                reachable = false,
                statusCode = null,
                message = "Health check timed out connecting to Cloudflare Worker.",
                latencyMs = latency
            )
        } catch (ex: Exception) {
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1)
            Log.e(TAG, "GET /api/health failed after ${latency}ms: ${ex.message}")
            ConnectionTestResult(
                reachable = false,
                statusCode = null,
                message = ex.message ?: "Failed to connect to Worker",
                latencyMs = latency
            )
        }
    }

    private data class ErrorDetails(val message: String?, val quotaExhausted: Boolean)

    private data class ParsedHealth(
        val ok: Boolean,
        val model: String,
        val providerConfigured: Boolean,
        val d1Configured: Boolean,
        val summary: String,
        val usageSummary: String?,
        val dailyLimitReached: Boolean
    )

    private fun extractErrorDetails(body: String): ErrorDetails {
        if (body.isBlank()) return ErrorDetails(null, false)
        return runCatching {
            val obj = JsonParser.parseString(body).asJsonObject
            val msg = obj.get("error")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
            val flag = obj.get("quotaExhausted")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val inferred = msg?.let {
                it.contains("quota", ignoreCase = true) ||
                    it.contains("neuron", ignoreCase = true) ||
                    it.contains("budget", ignoreCase = true) ||
                    it.contains("00:00 UTC", ignoreCase = true)
            } ?: false
            ErrorDetails(msg, flag || inferred)
        }.getOrDefault(ErrorDetails(null, false))
    }

    private fun parseHealthPayload(body: String): ParsedHealth? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = JsonParser.parseString(body).asJsonObject
            val ok = obj.get("ok")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val model = obj.get("model")?.takeIf { !it.isJsonNull }?.asString ?: ""
            val providerOk = obj.get("providerConfigured")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val d1Ok = obj.get("d1Configured")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val authRequired = obj.get("authRequired")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val dailyObj = obj.getAsJsonObject("dailyUsage")

            var usageSummaryText: String? = null
            var limitReached = false
            val usageNote = if (dailyObj != null) {
                val neurons = dailyObj.get("estimatedNeuronsToday")?.asInt ?: 0
                val budget = dailyObj.get("dailyNeuronBudget")?.asInt ?: 9000
                val reqs = dailyObj.get("requestsToday")?.asInt ?: 0
                val cap = dailyObj.get("dailyRequestCap")?.asInt ?: 180
                val isEst = dailyObj.get("isEstimated")?.asBoolean ?: true
                val global = dailyObj.get("globalEnforced")?.asBoolean ?: false
                val prefix = if (isEst) "Est." else "Exact"
                val scope = if (global) "global D1" else "worker instance"
                limitReached = neurons >= budget || reqs >= cap
                usageSummaryText = "$prefix $neurons / $budget Neurons today ($reqs/$cap reqs · $scope · resets 00:00 UTC)"
                " · $prefix $neurons/$budget Neurons ($reqs/$cap reqs, $scope)"
            } else {
                ""
            }

            val authNote = if (authRequired) " · Bearer auth enabled" else " · Open mode (no auth required)"
            val d1Note = if (d1Ok) " · D1 active" else ""
            val summary = if (!providerOk) {
                " · Workers AI ($model) — Setup needed: [ai] binding missing"
            } else {
                " · Workers AI ($model)$d1Note$authNote$usageNote"
            }

            ParsedHealth(
                ok = ok,
                model = model,
                providerConfigured = providerOk,
                d1Configured = d1Ok,
                summary = summary,
                usageSummary = usageSummaryText,
                dailyLimitReached = limitReached
            )
        }.getOrNull()
    }

    companion object {
        private const val TAG = "UltraAiNetwork"
    }
}
