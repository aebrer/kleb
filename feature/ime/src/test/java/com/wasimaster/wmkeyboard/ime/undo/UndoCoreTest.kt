package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import android.os.Looper
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Collections

/**
 * The automatic undo glue: swap tracking, the boundary trigger contract
 * (defer until something lands after the swapped word; gone if it left the
 * field), background judgment, retry on un-verifiable rewrites, and the
 * verdict application. Robolectric drives the main looper so the verdict hop
 * back to main runs deterministically.
 */
@RunWith(RobolectricTestRunner::class)
class UndoCoreTest {

    private class FakeRuntime(
        var ready: Boolean = true,
        var verdict: Boolean = true,
        var calls: Int = 0,
    ) : UndoModelRuntime {
        override val isReady: Boolean get() = ready
        val lastArgs = mutableListOf<Triple<String, String, String>>()
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean {
            calls++
            lastArgs.add(Triple(prefix, suggestedCorrection, suffix))
            return verdict
        }
    }

    private class Core(
        runtime: FakeRuntime,
        var outcome: UndoCore.ProbeOutcome = UndoCore.ProbeOutcome.Context("some context"),
        revertImpl: (String, String, Boolean, String?) -> Boolean = { _, _, _, _ -> true },
    ) {
        val reverted = Collections.synchronizedList(mutableListOf<Triple<String, String, Boolean>>())
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> outcome },
            revert = { t, c, u, _ -> revertImpl(t, c, u, null).also { if (it) reverted.add(Triple(t, c, u)) } },
        )
    }

    private fun drainUntil(condition: () -> Boolean, timeoutMs: Long = 3000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun recordsSwapsAndRevertsOnYesVerdict() {
        val runtime = FakeRuntime()
        val core = Core(runtime)
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil(condition = { core.reverted.isNotEmpty() })
        assertEquals(listOf(Triple("stoor", "store", true)), core.reverted)
        assertEquals(1, runtime.calls)
    }

    @Test
    fun noUndoVerdictClearsTheMark() {
        val runtime = FakeRuntime(verdict = false)
        val core = Core(runtime)
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil(condition = { core.reverted.isNotEmpty() })
        assertEquals(listOf(Triple("stoor", "store", false)), core.reverted)
    }

    @Test
    fun deferMeansNoJudgmentYet() {
        val runtime = FakeRuntime()
        val core = Core(runtime, outcome = UndoCore.ProbeOutcome.Defer)
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
        // Later boundary with context lands: now it judges.
        core.outcome = UndoCore.ProbeOutcome.Context("stoor store there")
        core.core.onWordBoundary()
        drainUntil(condition = { runtime.calls >= 1 })
        assertEquals(1, runtime.calls)
    }

    @Test
    fun goneDropsTheSwapWithoutJudgment() {
        val runtime = FakeRuntime()
        val core = Core(runtime, outcome = UndoCore.ProbeOutcome.Gone)
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
        assertTrue(core.reverted.isEmpty())
    }

    @Test
    fun unVerifiableRewriteRetriesThenGivesUp() {
        val runtime = FakeRuntime(verdict = false)
        var attempts = 0
        val core = Core(runtime, revertImpl = { _, _, _, _ -> attempts++; attempts > 1 })
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        // boundary 1: attempt fails (retries=1, kept)
        core.core.onWordBoundary()
        drainUntil(condition = { attempts >= 1 })
        // boundary 2: attempt succeeds (kept entry finally rewrites)
        core.core.onWordBoundary()
        drainUntil(condition = { attempts >= 2 })
        assertEquals(2, attempts)
        assertEquals(1, core.reverted.size)

        // A swap that never verifies is given up on after the cap: 1 + MAX_RETRIES.
        val runtime2 = FakeRuntime(verdict = false)
        var attempts2 = 0
        val core2 = Core(runtime2, revertImpl = { _, _, _, _ -> attempts2++; false })
        core2.core.onCorrectionCommitted("ot", "to", "before ")
        for (expected in 1..2) {
            core2.core.onWordBoundary()
            drainUntil(condition = { attempts2 >= expected })
        }
        assertEquals(2, attempts2)
        assertEquals(0, core2.reverted.size)
        // A third boundary has no entry left to judge.
        core2.core.onWordBoundary()
        Thread.sleep(50)
        assertEquals(2, attempts2)
    }

    @Test
    fun caseInsensitiveNoOpSwapsAreNotRecorded() {
        val runtime = FakeRuntime()
        var calls = 0
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> UndoCore.ProbeOutcome.Context("ctx") },
            revert = { _, _, _, _ -> calls++; true },
        )
        core.onCorrectionCommitted("Store", "store", "before ")
        core.onCorrectionCommitted("stoor", null, "before ")
        core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
        assertEquals(0, calls)
    }
}