package com.ultravision.aitrader.network

import com.ultravision.aitrader.models.AnalysisRequestPayload
import com.ultravision.aitrader.models.AnalysisResponseParser
import com.ultravision.aitrader.models.AnalysisResult
import com.ultravision.aitrader.models.ConnectionTestResult
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

class AnalysisRepository(
    private val apiProvider: (String) -> AnalysisApi
) {

    suspend fun submitFrameForAnalysis(
        baseUrl: String,
        payload: AnalysisRequestPayload
    ): Result<AnalysisResult> {
        return try {
            val api = apiProvider(baseUrl)
            val response = api.analyzeChart(payload)
            val bodyString = response.body()?.string() ?: response.errorBody()?.string().orEmpty()

            if (!response.isSuccessful) {
                val msg = when (response.code()) {
                    401, 403 -> "Authentication rejected (${response.code()}). Check App Auth Token."
                    413 -> "Screenshot upload exceeded backend size limit."
                    429 -> "Rate limit reached. Waiting for next interval."
                    in 500..599 -> "Backend server error (${response.code()})."
                    else -> "HTTP ${response.code()} from analysis backend."
                }
                return Result.failure(IOException(msg))
            }

            if (bodyString.isBlank()) {
                return Result.failure(IllegalStateException("Empty response from AI backend."))
            }

            AnalysisResponseParser.parseAndValidate(bodyString, payload.capturedAt)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: SocketTimeoutException) {
            Result.failure(IOException("Request timed out waiting for AI analysis."))
        } catch (io: IOException) {
            Result.failure(IOException("Network error: ${io.message ?: "Unable to reach backend"}", io))
        } catch (ex: Exception) {
            Result.failure(ex)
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
                ConnectionTestResult(
                    reachable = true,
                    statusCode = code,
                    message = "Connected to backend (${latency}ms)",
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
}
