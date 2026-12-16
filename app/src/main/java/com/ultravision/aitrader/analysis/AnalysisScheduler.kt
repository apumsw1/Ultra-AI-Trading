package com.ultravision.aitrader.analysis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AnalysisScheduler(
    private val scope: CoroutineScope,
    initialIntervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
    private val onCountdownTick: (Int) -> Unit,
    private val onRunAnalysis: suspend (forceManual: Boolean) -> Unit
) {

    private val intervalSeconds = AtomicInteger(
        initialIntervalSeconds.coerceIn(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS)
    )
    private val paused = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private var schedulerJob: Job? = null

    fun start() {
        if (running.getAndSet(true)) return
        paused.set(false)
        schedulerJob = scope.launch {
            // Run immediate first check once projection starts
            if (isActive && !paused.get()) {
                onRunAnalysis(false)
            }

            while (isActive && running.get()) {
                val target = intervalSeconds.get()
                for (remaining in target downTo 1) {
                    if (!isActive || !running.get()) break
                    while (paused.get() && isActive && running.get()) {
                        delay(250L)
                    }
                    if (!isActive || !running.get()) break
                    onCountdownTick(remaining)
                    delay(1_000L)
                }

                if (!isActive || !running.get()) break
                if (!paused.get()) {
                    onCountdownTick(0)
                    onRunAnalysis(false)
                }
            }
        }
    }

    fun pause() {
        paused.set(true)
    }

    fun resume() {
        paused.set(false)
    }

    fun isPaused(): Boolean = paused.get()

    fun isRunning(): Boolean = running.get()

    fun updateInterval(seconds: Int) {
        intervalSeconds.set(seconds.coerceIn(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS))
    }

    fun triggerManualNow() {
        if (!running.get()) return
        scope.launch {
            onRunAnalysis(true)
        }
    }

    fun stop() {
        running.set(false)
        paused.set(false)
        schedulerJob?.cancel()
        schedulerJob = null
    }

    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 5
        const val MIN_INTERVAL_SECONDS = 3
        const val MAX_INTERVAL_SECONDS = 60
    }
}
