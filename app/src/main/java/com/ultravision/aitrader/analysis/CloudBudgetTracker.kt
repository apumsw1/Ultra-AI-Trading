package com.ultravision.aitrader.analysis

import com.ultravision.aitrader.capture.CloudAiStatus
import com.ultravision.aitrader.models.DailyUsageInfo
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

sealed interface CloudGateDecision {
    data class Allowed(val triggerReason: String) : CloudGateDecision
    data class Blocked(
        val cloudStatus: CloudAiStatus,
        val reason: String,
        val nextEligibleEpochMs: Long?
    ) : CloudGateDecision
}

/**
 * Coordinates smart Cloud AI triggers, minimum cooldown (default 30s), periodic fallback refresh,
 * error backoff (preventing retry storms), and UTC-day conservative Neuron budget tracking.
 */
class CloudBudgetTracker(
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val defaultNeuronBudget: Int = DEFAULT_NEURON_BUDGET,
    private val defaultRequestCap: Int = DEFAULT_REQUEST_CAP,
    private val defaultNeuronsPerCall: Int = DEFAULT_ESTIMATED_NEURONS_PER_CALL
) {
    private var utcDayKey: String = currentUtcDay(nowMillis())
    private var requestsToday: Int = 0
    private var estimatedNeuronsToday: Int = 0
    private var neuronBudget: Int = defaultNeuronBudget
    private var requestCap: Int = defaultRequestCap
    private var serverGlobalEnforced: Boolean = false
    private var serverIsEstimated: Boolean = true
    private var serverExhaustedUntilUtcDay: String? = null

    private var lastCloudAttemptMs: Long = 0L
    private var lastCloudSuccessMs: Long = 0L
    private var consecutiveFailures: Int = 0
    private var errorBackoffUntilMs: Long = 0L

    @Synchronized
    fun evaluateCloudTrigger(
        forceManual: Boolean,
        workerUrlValid: Boolean,
        cooldownSeconds: Int,
        periodicIntervalSeconds: Int,
        changeEval: ChartChangeEvaluation
    ): CloudGateDecision {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)

        if (!workerUrlValid) {
            return CloudGateDecision.Blocked(
                cloudStatus = CloudAiStatus.UNAVAILABLE,
                reason = "Worker URL not configured. Add your Cloudflare Worker HTTPS URL in Settings.",
                nextEligibleEpochMs = null
            )
        }

        if (isDailyBudgetExhaustedInternal(now)) {
            return CloudGateDecision.Blocked(
                cloudStatus = CloudAiStatus.DAILY_LIMIT,
                reason = "Daily AI budget reached ($estimatedNeuronsToday/$neuronBudget est. Neurons). Resets 00:00 UTC.",
                nextEligibleEpochMs = nextUtcMidnightMs(now)
            )
        }

        if (forceManual) {
            return CloudGateDecision.Allowed("Manual Analyze Now requested")
        }

        if (errorBackoffUntilMs > now) {
            val remainingSec = ceil((errorBackoffUntilMs - now) / 1000.0).toInt().coerceAtLeast(1)
            return CloudGateDecision.Blocked(
                cloudStatus = CloudAiStatus.UNAVAILABLE,
                reason = "Cloud AI backoff active (${remainingSec}s remaining) — local 5s monitoring continues",
                nextEligibleEpochMs = errorBackoffUntilMs
            )
        }

        val cooldownMs = cooldownSeconds.coerceAtLeast(1) * 1000L
        val cooldownReadyAt = lastCloudAttemptMs + cooldownMs
        if (lastCloudAttemptMs > 0L && now < cooldownReadyAt) {
            val remainingSec = ceil((cooldownReadyAt - now) / 1000.0).toInt().coerceAtLeast(1)
            return CloudGateDecision.Blocked(
                cloudStatus = CloudAiStatus.COOLDOWN,
                reason = "Cloud cooldown active (${remainingSec}s left) — monitoring locally",
                nextEligibleEpochMs = cooldownReadyAt
            )
        }

        val periodicMs = periodicIntervalSeconds.coerceAtLeast(cooldownSeconds) * 1000L
        val periodicReached = lastCloudSuccessMs == 0L || (now - lastCloudSuccessMs) >= periodicMs

        return when {
            changeEval.newCandleDetected -> CloudGateDecision.Allowed(changeEval.reason)
            changeEval.priceMovementDetected -> CloudGateDecision.Allowed(changeEval.reason)
            changeEval.meaningfulChartChange -> CloudGateDecision.Allowed(changeEval.reason)
            periodicReached -> CloudGateDecision.Allowed("Periodic chart refresh interval reached")
            else -> {
                val nextPeriodicAt = lastCloudSuccessMs + periodicMs
                CloudGateDecision.Blocked(
                    cloudStatus = CloudAiStatus.READY,
                    reason = "${changeEval.reason} — reused last analysis",
                    nextEligibleEpochMs = nextPeriodicAt
                )
            }
        }
    }

    @Synchronized
    fun recordAttemptStarted() {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        lastCloudAttemptMs = now
    }

    @Synchronized
    fun recordSuccess(usageInfo: DailyUsageInfo?) {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        lastCloudSuccessMs = now
        consecutiveFailures = 0
        errorBackoffUntilMs = 0L

        if (usageInfo != null && usageInfo.utcDay == utcDayKey) {
            requestsToday = maxOf(requestsToday, usageInfo.requestsToday)
            estimatedNeuronsToday = maxOf(estimatedNeuronsToday, usageInfo.estimatedNeuronsToday)
            neuronBudget = usageInfo.dailyNeuronBudget.coerceAtLeast(100)
            requestCap = usageInfo.dailyRequestCap.coerceAtLeast(1)
            serverGlobalEnforced = usageInfo.globalEnforced
            serverIsEstimated = usageInfo.isEstimated
        } else {
            requestsToday += 1
            estimatedNeuronsToday += defaultNeuronsPerCall
        }
    }

    @Synchronized
    fun recordQuotaExhausted() {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        serverExhaustedUntilUtcDay = utcDayKey
        if (estimatedNeuronsToday < neuronBudget) {
            estimatedNeuronsToday = neuronBudget
        }
        consecutiveFailures = 0
        errorBackoffUntilMs = 0L
    }

    @Synchronized
    fun recordTransientOrNetworkFailure(cooldownSeconds: Int) {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(5)
        val baseSec = cooldownSeconds.coerceAtLeast(10)
        val multiplier = 1 shl (consecutiveFailures - 1).coerceAtMost(3)
        val backoffSec = (baseSec * multiplier).coerceAtMost(300)
        errorBackoffUntilMs = now + backoffSec * 1000L
    }

    @Synchronized
    fun isDailyBudgetExhausted(): Boolean {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        return isDailyBudgetExhaustedInternal(now)
    }

    @Synchronized
    fun getUsageSummaryText(): String {
        val now = nowMillis()
        rollOverIfNewUtcDay(now)
        val prefix = if (serverIsEstimated) "Est." else "Exact"
        val scope = if (serverGlobalEnforced) "shared KV" else "local est."
        return "$prefix $estimatedNeuronsToday / $neuronBudget Neurons today ($requestsToday reqs · $scope · resets 00:00 UTC)"
    }

    @Synchronized
    fun getLastSuccessEpochMs(): Long = lastCloudSuccessMs

    @Synchronized
    fun resetForSession() {
        lastCloudAttemptMs = 0L
        lastCloudSuccessMs = 0L
        consecutiveFailures = 0
        errorBackoffUntilMs = 0L
    }

    private fun isDailyBudgetExhaustedInternal(now: Long): Boolean {
        val today = currentUtcDay(now)
        if (serverExhaustedUntilUtcDay == today) return true
        return estimatedNeuronsToday >= neuronBudget || requestsToday >= requestCap
    }

    private fun rollOverIfNewUtcDay(now: Long) {
        val today = currentUtcDay(now)
        if (utcDayKey != today) {
            utcDayKey = today
            requestsToday = 0
            estimatedNeuronsToday = 0
            serverExhaustedUntilUtcDay = null
            errorBackoffUntilMs = 0L
            consecutiveFailures = 0
        }
    }

    companion object {
        const val DEFAULT_NEURON_BUDGET = 9000
        const val DEFAULT_REQUEST_CAP = 180
        const val DEFAULT_ESTIMATED_NEURONS_PER_CALL = 250

        fun currentUtcDay(epochMs: Long): String {
            return DateTimeFormatter.ISO_LOCAL_DATE
                .withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochMilli(epochMs))
        }

        fun nextUtcMidnightMs(epochMs: Long): Long {
            val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneOffset.UTC)
            val nextMidnight = zdt.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC)
            return nextMidnight.toInstant().toEpochMilli()
        }
    }
}
