package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Collections

/**
 * kleb issue 16 runtime behavior, with a fake native bridge: weights and
 * adapter extraction, worker confinement, the issue-16 two-candidate verdict
 * mapping, failure degradation, and the guard paths. The native two-candidate
 * decision itself is validated on-device.
 */
class LlamaUndoModelRuntimeTest {

    private class FakeBridge(
        var loadResult: Double = 100.0,
        var result: String = "12|1.00|2.00|no|0.10|0.90|0",
        var unavailable: String? = null,
    ) : UndoNativeBridge {
        override val unavailableReason: String? get() = unavailable
        val loadedPaths = mutableListOf<String>()
        val loadedLoraPaths = mutableListOf<String>()
        val loadThreads = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        val commitThreads = mutableListOf<String>()
        var commitCount = 0
        var unloadCount = 0
        val unloadThreads = mutableListOf<String>()
        var loadLatch: java.util.concurrent.CountDownLatch? = null
        var unloadLatch: java.util.concurrent.CountDownLatch? = null
        var commitLatch: java.util.concurrent.CountDownLatch? = null

        override fun loadModel(path: String, nCtx: Int, nThreads: Int, loraPath: String): Double {
            loadedPaths.add(path)
            loadedLoraPaths.add(loraPath)
            loadThreads.add(Thread.currentThread().name)
            loadLatch?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return loadResult
        }

        override fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String {
            prompts.add(prompt)
            commitThreads.add(Thread.currentThread().name)
            commitCount++
            commitLatch?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return result
        }

        override fun unload() {
            unloadCount++
            unloadThreads.add(Thread.currentThread().name)
            unloadLatch?.await(10, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    private val logs = Collections.synchronizedList(mutableListOf<String>())
    private var tempDir: File? = null
    private var assetOpens = 0
    private var assetBytes = 8

    private fun runtime(
        bridge: FakeBridge = FakeBridge(),
        expectedBytes: Int = 8,
        assetSize: Int = expectedBytes,
    ): LlamaUndoModelRuntime {
        assetBytes = assetSize
        val dir = File.createTempFile("kleb-weights", "").apply { delete(); mkdirs() }
        tempDir = dir
        return LlamaUndoModelRuntime(
            bridge = bridge,
            weightsDir = dir,
            assetOpener = { assetOpens++; ByteArrayInputStream(ByteArray(assetBytes)) },
            expectedModelBytes = expectedBytes.toLong(),
            expectedAdapterBytes = expectedBytes.toLong(),
            log = { logs.add(it) },
        )
    }

    @After
    fun cleanup() {
        tempDir?.deleteRecursively()
    }

    private fun awaitUntil(timeoutMs: Long = 5000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private fun readyRuntime(bridge: FakeBridge = FakeBridge()): LlamaUndoModelRuntime {
        val rt = runtime(bridge)
        rt.preload()
        assertTrue("runtime never became ready; logs: $logs", awaitUntil { rt.isReady })
        return rt
    }

    @Test
    fun preloadExtractsWeightsAndAdapterAndLoadsOnWorker() {
        val bridge = FakeBridge()
        val rt = runtime(bridge)
        rt.preload()
        assertTrue("logs: $logs", awaitUntil { rt.isReady })

        val extracted = File(tempDir!!, LlamaUndoModelRuntime.MODEL_FILE_NAME)
        assertTrue(extracted.isFile)
        assertEquals(8L, extracted.length())
        val adapter = File(tempDir!!, LlamaUndoModelRuntime.ADAPTER_FILE_NAME)
        assertTrue("adapter was not extracted: $adapter", adapter.isFile)
        assertEquals(listOf(extracted.absolutePath), bridge.loadedPaths)
        assertEquals(listOf(adapter.absolutePath), bridge.loadedLoraPaths)
        // Confinement: the load ran on the runtime's worker, not the caller.
        assertEquals(listOf(LlamaUndoModelRuntime.WORKER_THREAD_NAME), bridge.loadThreads)
        assertTrue("logs: $logs", logs.any { it.startsWith("model loaded") })
        // The smoke line lands after isReady flips (the load finishes before
        // the probe runs): wait for it instead of racing it.
        assertTrue("logs: $logs", awaitUntil { logs.any { it.startsWith("smoke inference: verdict=") } })
    }

    @Test
    fun preloadIsIdempotentOnExtraction() {
        val bridge = FakeBridge()
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { rt.isReady })
        rt.preload() // second call: extraction must be skipped, not redone
        assertTrue(awaitUntil { bridge.loadThreads.size >= 2 })
        assertEquals("both assets should be opened exactly once each", 2, assetOpens)
    }

    @Test
    fun loadFailureKeepsRuntimeNotReadyAndLogsExplicitly() {
        val bridge = FakeBridge(loadResult = -1.0)
        val rt = runtime(bridge)
        rt.preload()
        assertTrue("logs: $logs", awaitUntil { logs.any { it.contains("model load failed") } })
        assertFalse(rt.isReady)
    }

    @Test
    fun unavailableNativeRuntimeIsReportedExplicitly() {
        val bridge = FakeBridge(unavailable = "no packaged libraries for this ABI")
        val rt = runtime(bridge)
        rt.preload()
        assertTrue("logs: $logs", awaitUntil { logs.any { it.contains("native runtime unavailable") } })
        assertFalse(rt.isReady)
        assertEquals(0, bridge.loadedPaths.size)
        // Evaluation without a ready runtime never touches the bridge.
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))
        assertEquals(0, bridge.commitCount)
    }

    @Test
    fun extractionSizeMismatchFailsLoudly() {
        val bridge = FakeBridge()
        val rt = runtime(bridge, expectedBytes = 16, assetSize = 8) // asset short of the expected size
        rt.preload()
        assertTrue("logs: $logs", awaitUntil { logs.any { it.contains("size mismatch") } })
        assertFalse(rt.isReady)
        assertEquals(0, bridge.loadedPaths.size)
    }

    @Test
    fun shouldUndoMapsVerdictsAndDegradesExplicitly() {
        val bridge = FakeBridge()
        val rt = readyRuntime(bridge)
        logs.clear()

        // The judge says undo.
        bridge.result = "12|1.00|2.00|no|0.10|0.90|0"
        assertTrue(rt.shouldUndo("stoor", "store", "I went to the ", ""))

        // The judge says the swap stands.
        bridge.result = "12|1.00|2.00|yes|0.90|0.10|0"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))

        // Native failure: no undo, logged.
        logs.clear()
        bridge.result = "0|0.00|0.00||0.00|0.00|7"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))
        assertTrue(logs.any { it.contains("undo evaluation failed") })

        // An unexpected verdict: same fail-safe path.
        logs.clear()
        bridge.result = "12|1.00|2.00|maybe|0.50|0.50|0"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))
        assertTrue(logs.any { it.contains("unexpected verdict") })

        // The prompt is the issue-16 template: context, typed word, correction.
        val prompt = bridge.prompts.last()
        assertTrue(prompt.contains("Context: I went to the"))
        assertTrue(prompt.contains("Typed word: stoor"))
        assertTrue(prompt.contains("Suggested correction: store"))
        assertTrue(prompt.endsWith("Is the suggested correction appropriate in this context? Answer with yes or no."))

        // Confinement: every judgment ran on the worker thread.
        assertTrue(bridge.commitThreads.isNotEmpty())
        assertTrue(bridge.commitThreads.all { it == LlamaUndoModelRuntime.WORKER_THREAD_NAME })
    }

    @Test
    fun unloadClearsReadinessPreventsCommitsAndPermitsReload() {
        val bridge = FakeBridge()
        val rt = readyRuntime(bridge)
        rt.unload()
        assertFalse(rt.isReady)
        assertTrue("unload never reached the bridge", awaitUntil { bridge.unloadCount >= 1 })
        assertEquals(listOf(LlamaUndoModelRuntime.WORKER_THREAD_NAME), bridge.unloadThreads)
        val before = bridge.commitCount
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))
        assertEquals(before, bridge.commitCount)
        rt.preload()
        assertTrue("reload never became ready; logs: $logs", awaitUntil { rt.isReady })
        assertEquals(2, bridge.loadedPaths.size)
    }

    @Test
    fun unloadDuringPendingLoadPreventsSmokeAndKeepsNotReady() {
        val bridge = FakeBridge()
        val latch = java.util.concurrent.CountDownLatch(1)
        bridge.loadLatch = latch
        val rt = runtime(bridge)
        rt.preload()
        // Load is blocked inside the bridge; disable while it is pending.
        assertTrue(awaitUntil { bridge.loadThreads.isNotEmpty() })
        rt.unload()
        assertFalse(rt.isReady)
        latch.countDown()
        assertTrue("unload after pending load never ran", awaitUntil { bridge.unloadCount >= 1 })
        assertFalse(rt.isReady)
        assertEquals("no smoke inference may run after disable", 0, bridge.commitCount)
    }

    @Test
    fun queuedPreloadAfterUnloadNeverLoadsOrSmokes() {
        // First preload occupies the worker (blocked in loadModel); the
        // second preload is still queued when unload() runs. Its start-of-task
        // generation check must discard it: no second load, no smoke.
        val bridge = FakeBridge()
        val latch = java.util.concurrent.CountDownLatch(1)
        bridge.loadLatch = latch
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { bridge.loadThreads.isNotEmpty() })
        rt.preload() // queued behind the blocked load, never started
        rt.unload()
        latch.countDown()
        assertTrue("unload after queued preload never ran", awaitUntil { bridge.unloadCount >= 1 })
        // Give the queued preload task a chance to (wrongly) run.
        Thread.sleep(200)
        assertEquals("queued preload must not load a second time", 1, bridge.loadedPaths.size)
        assertFalse(rt.isReady)
        assertEquals("no smoke inference may run after disable", 0, bridge.commitCount)
    }

    @Test
    fun queuedShouldUndoAfterUnloadNeverCommits() {
        val bridge = FakeBridge()
        val rt = readyRuntime(bridge)
        val smokeCommits = bridge.commitCount
        val latch = java.util.concurrent.CountDownLatch(1)
        bridge.commitLatch = latch
        // First evaluation occupies the worker, blocked in commit.
        var firstResult: Boolean? = null
        val first = Thread {
            firstResult = rt.shouldUndo("stoor", "store", "I went to the ", "")
        }.apply { isDaemon = true }
        first.start()
        assertTrue(awaitUntil { bridge.commitCount > smokeCommits })
        // Second evaluation queues behind the blocked commit, then unload.
        var secondResult: Boolean? = null
        val second = Thread {
            secondResult = rt.shouldUndo("stoor", "store", "I went to the ", "")
        }.apply { isDaemon = true }
        second.start()
        Thread.sleep(300) // let the second Callable queue behind the blocked commit
        rt.unload()
        latch.countDown()
        first.join(5000)
        second.join(5000)
        assertEquals("first (pre-unload) evaluation keeps its verdict", true, firstResult)
        assertEquals("queued evaluation after unload must not commit", false, secondResult)
        assertEquals("only the pre-unload evaluation may commit", smokeCommits + 1, bridge.commitCount)
        assertTrue(awaitUntil { bridge.unloadCount >= 1 })
    }

    @Test
    fun awaitTeardownBlocksUntilUnloadRuns() {
        val bridge = FakeBridge()
        val rt = readyRuntime(bridge)
        val latch = java.util.concurrent.CountDownLatch(1)
        bridge.unloadLatch = latch
        rt.unload()
        assertTrue(awaitUntil { bridge.unloadCount >= 1 }) // unload running, blocked
        var awaited = false
        val waiter = Thread { rt.awaitTeardown(); awaited = true }.apply { isDaemon = true }
        waiter.start()
        Thread.sleep(300)
        assertFalse("awaitTeardown returned before unload finished", awaited)
        latch.countDown()
        waiter.join(5000)
        assertTrue("awaitTeardown never returned", awaited)
    }

    @Test
    fun shouldUndoWhenNotReadyNeverCommits() {
        val bridge = FakeBridge()
        val rt = runtime(bridge) // never preloaded
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the ", ""))
        assertEquals(0, bridge.commitCount)
    }
}