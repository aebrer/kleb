package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The effective model-undo guard at keyboard start and on settings changes:
 * preload only when autocorrect AND the model-based undo preference are
 * enabled; disabling unloads and clears the reference; re-enabling reloads.
 */
@RunWith(RobolectricTestRunner::class)
class UndoBootTest {

    private class FakeRuntime : UndoModelRuntime {
        override var isReady: Boolean = false
        var preloadCalled = false
        var unloadCalled = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean = false
        override fun preload() {
            preloadCalled = true
        }
        override fun unload() {
            unloadCalled = true
            isReady = false
        }
    }

    @After
    fun cleanup() {
        UndoBoot.reset()
    }

    @Test
    fun guardSkipsPreloadWhenAutocorrectDisabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), false) { fake }
        assertNull(result)
        assertFalse(fake.preloadCalled)
    }

    @Test
    fun guardPreloadsWhenAutocorrectEnabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), true) { fake }
        assertSame(fake, result)
        assertTrue(fake.preloadCalled)
    }

    @Test
    fun guardSkipsPreloadWhenModelUndoDisabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), true, modelUndoEnabled = false) { fake }
        assertNull(result)
        assertFalse(fake.preloadCalled)
        assertNull(UndoBoot.runtime)
    }

    @Test
    fun disablingUnloadsAndClearsTheStaleReference() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        assertSame(fake, UndoBoot.runtime)
        val result = UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        assertNull(result)
        assertNull(UndoBoot.runtime)
        assertTrue(fake.unloadCalled)
    }

    @Test
    fun autocorrectOffUnloadsToo() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        UndoBoot.update(RuntimeEnvironment.getApplication(), false, true) { FakeRuntime() }
        assertNull(UndoBoot.runtime)
        assertTrue(fake.unloadCalled)
    }

    @Test
    fun reEnablingCreatesAndPreloadsAgain() {
        val first = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { first }
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        val second = FakeRuntime()
        val result = UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { second }
        assertSame(second, result)
        assertTrue(second.preloadCalled)
        assertFalse(second.unloadCalled)
    }

    /** Unload starts on a background thread and blocks until released,
     *  like the real runtime's queued native unload on its worker. */
    private class BlockingUnloadRuntime(
        private val events: MutableList<String>,
    ) : UndoModelRuntime {
        override var isReady: Boolean = true
        private val releaseUnload = CountDownLatch(1)
        private val unloadDone = CountDownLatch(1)
        val unloadStarted = AtomicBoolean(false)
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean = false
        override fun preload() {
            events.add("preload")
        }
        override fun unload() {
            isReady = false
            Thread {
                unloadStarted.set(true)
                releaseUnload.await(10, TimeUnit.SECONDS)
                events.add("unload-done")
                unloadDone.countDown()
            }.apply { isDaemon = true }.start()
        }
        override fun awaitTeardown() {
            unloadDone.await(10, TimeUnit.SECONDS)
        }
        override fun hasPendingTeardown(): Boolean = unloadDone.count > 0
        fun teardownDone(): Boolean = unloadDone.count == 0L
        fun release() = releaseUnload.countDown()
    }

    /** Records preload in the shared event list so ordering is assertable. */
    private class RecordingRuntime(
        private val events: MutableList<String>,
    ) : UndoModelRuntime {
        override var isReady: Boolean = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean = false
        override fun preload() {
            events.add("preload")
        }
    }

    private fun awaitCondition(deadlineMs: Long = 5000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + deadlineMs
        while (System.currentTimeMillis() < deadline && !condition()) Thread.sleep(10)
        return condition()
    }

    @Test
    fun reEnableWaitsForOldUnloadBeforePreloadingReplacement() {
        val events = mutableListOf<String>()
        val first = BlockingUnloadRuntime(events)
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { first }
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        assertTrue("unload never started", awaitCondition { first.unloadStarted.get() })
        events.clear() // drop the initial install's preload

        val second = RecordingRuntime(events)
        // The caller returns immediately (no main-thread block); the
        // replacement is deferred until the old teardown finishes.
        val result = UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { second }
        assertNull(result)
        assertNull(UndoBoot.runtime)
        assertFalse("replacement preloaded before old unload finished", "preload" in events)
        first.release()
        assertTrue("replacement never installed after teardown", awaitCondition { UndoBoot.runtime === second })
        assertTrue(events.indexOf("unload-done") >= 0 && events.indexOf("unload-done") < events.indexOf("preload"))
    }

    @Test
    fun disablingDuringPendingTeardownPreventsReplacement() {
        val events = mutableListOf<String>()
        val first = BlockingUnloadRuntime(events)
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { first }
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        assertTrue("unload never started", awaitCondition { first.unloadStarted.get() })
        events.clear() // drop the initial install's preload
        // Re-enable defers the replacement, then disable again before the
        // old teardown finishes: nothing may be created on completion.
        val second = RecordingRuntime(events)
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { second }
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        first.release()
        assertTrue("teardown never finished", awaitCondition { first.teardownDone() })
        Thread.sleep(200) // let the deferred task observe the disable
        assertNull(UndoBoot.runtime)
        assertFalse("preload" in events)
    }

    @Test
    fun repeatedEffectiveOnEmissionsKeepTheSameRuntime() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        assertSame(fake, UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { FakeRuntime() })
        assertTrue(fake.preloadCalled)
    }
}
