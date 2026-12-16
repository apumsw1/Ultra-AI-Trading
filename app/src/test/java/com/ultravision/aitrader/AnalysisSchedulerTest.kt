package com.ultravision.aitrader

import com.ultravision.aitrader.analysis.AnalysisScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisSchedulerTest {

    @Test
    fun `defaults to 5 second interval and stops cleanly`() = runTest {
        var runs = 0
        val ticks = mutableListOf<Int>()

        val scheduler = AnalysisScheduler(
            scope = this,
            initialIntervalSeconds = AnalysisScheduler.DEFAULT_INTERVAL_SECONDS,
            onCountdownTick = { ticks.add(it) },
            onRunAnalysis = { runs += 1 }
        )

        scheduler.start()
        runCurrent()
        assertEquals(1, runs)

        advanceTimeBy(5_100)
        runCurrent()
        assertEquals(2, runs)
        assertTrue(ticks.contains(5))
        assertTrue(ticks.contains(1))

        scheduler.stop()
        assertFalse(scheduler.isRunning())
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, runs)
    }

    @Test
    fun `pause halts scheduled analyses until resumed`() = runTest {
        var runs = 0
        val scheduler = AnalysisScheduler(
            scope = this,
            initialIntervalSeconds = 5,
            onCountdownTick = {},
            onRunAnalysis = { runs += 1 }
        )

        scheduler.start()
        runCurrent()
        assertEquals(1, runs)

        scheduler.pause()
        assertTrue(scheduler.isPaused())
        advanceTimeBy(12_000)
        runCurrent()
        assertEquals(1, runs)

        scheduler.resume()
        assertFalse(scheduler.isPaused())
        advanceTimeBy(5_500)
        runCurrent()
        assertEquals(2, runs)

        scheduler.stop()
    }
}
