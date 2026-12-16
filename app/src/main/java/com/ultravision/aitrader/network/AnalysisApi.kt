package com.ultravision.aitrader.network

import com.ultravision.aitrader.models.AnalysisRequestPayload
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface AnalysisApi {
    @POST("api/analyze")
    suspend fun analyzeChart(@Body payload: AnalysisRequestPayload): Response<ResponseBody>

    @GET("api/health")
    suspend fun checkHealth(): Response<ResponseBody>
}
