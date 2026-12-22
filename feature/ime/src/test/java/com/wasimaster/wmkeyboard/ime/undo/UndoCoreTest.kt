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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    @Test
    fun precomputedSplitReachesTheModelVerbatim() {
        // The probe knows where the swap landed; a repeated word downstream
        // must not move the split. Re-deriving from the text would latch the
        // second "the" and bury the correction inside its own context.
        val runtime = FakeRuntime()
        val core = Core(
            runtime,
            outcome = UndoCore.ProbeOutcome.Context("I said the the", prefix = "I said ", suffix = " the"),
        )
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil(condition = { runtime.calls >= 1 })
        assertEquals(listOf(Triple("I said ", "store", " the")), runtime.lastArgs)
    }

    @Test
    fun missingSplitFallsBackToWindowReDerivation() {
        val runtime = FakeRuntime()
        val core = Core(runtime, outcome = UndoCore.ProbeOutcome.Context("I went to the store there"))
        core.core.onCorrectionCommitted("stoor", "store", "before ")
        core.core.onWordBoundary()
        drainUntil(condition = { runtime.calls >= 1 })
        assertEquals(listOf(Triple("I went to the ", "store", " there")), runtime.lastArgs)
    }

    @Test
    fun splitAroundWordCutsTheTailAtTheKnownPosition() {
        val window = "I went to the store there"
        val (prefix, suffix) = UndoCore.splitAroundWord(window, 14, 5, 128)
        assertEquals("I went to the ", prefix)
        assertEquals(" there", suffix)
    }

    @Test
    fun splitAroundWordKeepsTheSuffixOnARepeatedWord() {
        // Swapped word is the FIRST "the" (the engine's correction); the
        // user's own "the" after it is the suffix that exposes a wrong one.
        val window = "I said the the"
        val (prefix, suffix) = UndoCore.splitAroundWord(window, 7, 3, 128)
        assertEquals("I said ", prefix)
        assertEquals(" the", suffix)
    }

    @Test
    fun disabledDoesNotTrackOrCallTheModel() {
        val runtime = FakeRuntime()
        val cleared = mutableListOf<String>()
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> UndoCore.ProbeOutcome.Context("ctx") },
            revert = { _, _, _, _ -> true },
            clearMark = { t, _, _ -> cleared.add(t); true },
        )
        core.setEnabled(false)
        core.onCorrectionCommitted("stoor", "store", "before ")
        core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
        // Off-period mark cleanup is direct, not a verdict.
        assertEquals(listOf("stoor"), cleared)
    }

    @Test
    fun disablingClearsQueuedSwapsThroughMarkCleanup() {
        val runtime = FakeRuntime()
        val cleared = mutableListOf<String>()
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> UndoCore.ProbeOutcome.Context("ctx") },
            revert = { _, _, _, _ -> true },
            clearMark = { t, _, _ -> cleared.add(t); true },
        )
        core.onCorrectionCommitted("stoor", "store", "before ")
        core.onCorrectionCommitted("ot", "to", "before ")
        core.setEnabled(false)
        assertEquals(listOf("stoor", "ot"), cleared)
        // Nothing left to judge after re-enable: the queue was cleared.
        core.setEnabled(true)
        core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
    }

    @Test
    fun offPeriodSwapsAreNotRetainedForJudgmentAfterReEnable() {
        val runtime = FakeRuntime()
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> UndoCore.ProbeOutcome.Context("ctx") },
            revert = { _, _, _, _ -> true },
            clearMark = { _, _, _ -> true },
        )
        core.setEnabled(false)
        core.onCorrectionCommitted("stoor", "store", "before ")
        core.setEnabled(true)
        core.onWordBoundary()
        drainUntil({ runtime.calls >= 1 }, 300)
        assertEquals(0, runtime.calls)
        // A swap committed after re-enable judges normally.
        core.onCorrectionCommitted("stoor", "store", "before ")
        core.onWordBoundary()
        drainUntil(condition = { runtime.calls >= 1 })
        assertEquals(1, runtime.calls)
    }

    @Test
    fun inFlightVerdictIsIgnoredAfterDisable() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val runtime = object : UndoModelRuntime {
            override val isReady = true
            override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                return true
            }
        }
        var reverted = false
        val core = UndoCore(
            runtimeFor = { runtime },
            probe = { _, _, _ -> UndoCore.ProbeOutcome.Context("ctx") },
            revert = { _, _, _, _ -> reverted = true; true },
            clearMark = { _, _, _ -> true },
        )
        core.onCorrectionCommitted("stoor", "store", "before ")
        core.onWordBoundary()
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        // The verdict is still blocked in flight across off -> on. Re-commit
        // the identical swap after re-enabling so the pending lookup would
        // find a live entry: only the generation check (not !enabled, and
        // not the queue clear on disable) can drop the late verdict.
        core.setEnabled(false)
        core.setEnabled(true)
        core.onCorrectionCommitted("stoor", "store", "before ")
        release.countDown()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("late verdict must not revert after off -> on", false, reverted)
    }

    @Test
    fun splitAroundWordTruncatedSplitsTheBudgetAroundTheWord() {
        // The word fell out of the 10-char tail: the old path returned the
        // whole window as prefix and an empty suffix; the split must keep a
        // non-empty suffix so the judgment keeps what exposes a wrong swap.
        val window = "aaaa bbbb cccc store dddd eeee"
        val (prefix, suffix) = UndoCore.splitAroundWord(window, 15, 5, 10)
        assertTrue(prefix.isNotEmpty())
        assertTrue(suffix.isNotEmpty())
        assertTrue(prefix.length + 5 + suffix.length <= 10)
    }
}