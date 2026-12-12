package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import java.io.ByteArrayInputStream
import java.io.File
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Issue 16 runtime behavior, with a fake native bridge: weights extraction,
 * worker confinement, verdict mapping, failure degradation, and the guard
 * paths. The native inference itself is validated on-device (OP11).
 */
class LlamaUndoModelRuntimeTest {

    private class FakeBridge(
        var loadResult: Double = 100.0,
        var commitResult: String = "32|10.00|45.00|no|0.1000|0.9000|0",
        var unavailable: String? = null,
    ) : UndoNativeBridge {
        override val unavailableReason: String? get() = unavailable
        val loadedPaths = mutableListOf<String>()
        val loadThreads = mutableListOf<String>()
        val commitThreads = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        var commitCount = 0

        override fun loadModel(path: String, nCtx: Int, nThreads: Int): Double {
            loadedPaths.add(path)
            loadThreads.add(Thread.currentThread().name)
            return loadResult
        }

        override fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String {
            prompts.add(prompt)
            commitThreads.add(Thread.currentThread().name)
            commitCount++
            return commitResult
        }

        override fun unload() {}
    }

    private val logs = Collections.synchronizedList(mutableListOf<String>())
    private var tempDir: File? = null
    private var assetOpens = 0
    private var assetBytes = 8

    private fun runtime(
        bridge: FakeBridge = FakeBridge(),
        expectedBytes: Int = 8,
        assetSize: Int = expectedBytes,
        smokeOnLoad: Boolean = false,
    ): LlamaUndoModelRuntime {
        assetBytes = assetSize
        val dir = File.createTempFile("kleb-weights", "").apply { delete(); mkdirs() }
        tempDir = dir
        return LlamaUndoModelRuntime(
            bridge = bridge,
            weightsDir = dir,
            assetOpener = { assetOpens++; ByteArrayInputStream(ByteArray(assetBytes)) },
            expectedModelBytes = expectedBytes.toLong(),
            smokeOnLoad = smokeOnLoad,
            log = { logs.add(it) },
        )
    }

    @AfterTest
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
        assertTrue(awaitUntil { rt.isReady }, "runtime never became ready; logs: $logs")
        return rt
    }

    @Test
    fun preloadExtractsWeightsAndLoadsOnWorker() {
        val bridge = FakeBridge()
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { rt.isReady }, "logs: $logs")

        val weightsDir = tempDir!!
        val extracted = File(weightsDir, LlamaUndoModelRuntime.MODEL_FILE_NAME)
        assertTrue(extracted.isFile)
        assertEquals(8, extracted.length())
        assertEquals(listOf(extracted.absolutePath), bridge.loadedPaths)
        // Confinement: the load ran on the runtime's worker, not the caller.
        assertEquals(listOf(LlamaUndoModelRuntime.WORKER_THREAD_NAME), bridge.loadThreads)
        assertTrue(logs.any { it.startsWith("model loaded") })
    }

    @Test
    fun preloadIsIdempotentOnExtraction() {
        val bridge = FakeBridge()
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { rt.isReady })
        rt.preload() // second call: extraction must be skipped, not redone
        assertTrue(awaitUntil { bridge.loadThreads.size >= 2 })
        assertEquals(1, assetOpens, "weights asset should be opened exactly once")
    }

    @Test
    fun loadFailureKeepsRuntimeNotReadyAndLogsExplicitly() {
        val bridge = FakeBridge(loadResult = -1.0)
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { logs.any { it.contains("model load failed") } }, "logs: $logs")
        assertFalse(rt.isReady)
    }

    @Test
    fun unavailableNativeRuntimeIsReportedExplicitly() {
        val bridge = FakeBridge(unavailable = "no packaged libraries for this ABI")
        val rt = runtime(bridge)
        rt.preload()
        assertTrue(awaitUntil { logs.any { it.contains("native runtime unavailable") } }, "logs: $logs")
        assertFalse(rt.isReady)
        assertEquals(0, bridge.loadedPaths.size)
        // Evaluation without a ready runtime never touches the bridge.
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))
        assertEquals(0, bridge.commitCount)
    }

    @Test
    fun extractionSizeMismatchFailsLoudly() {
        val bridge = FakeBridge()
        val rt = runtime(bridge, expectedBytes = 16, assetSize = 8) // asset short of the expected size
        rt.preload()
        assertTrue(awaitUntil { logs.any { it.contains("size mismatch") } }, "logs: $logs")
        assertFalse(rt.isReady)
        assertEquals(0, bridge.loadedPaths.size)
    }

    @Test
    fun shouldUndoMapsVerdictsAndDegradesExplicitly() {
        val bridge = FakeBridge()
        val rt = readyRuntime(bridge)

        bridge.commitResult = "32|10.00|45.00|no|0.1000|0.9000|0"
        assertTrue(rt.shouldUndo("stoor", "store", "I went to the"))

        bridge.commitResult = "32|10.00|45.00|yes|0.9000|0.1000|0"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))

        // Native error (candidate not a single token, etc.): no undo, logged.
        bridge.commitResult = "0|0.00|0.00||0.0000|0.0000|6"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))
        assertTrue(logs.any { it.contains("undo evaluation failed") })

        // Malformed result: same fail-safe path.
        logs.clear()
        bridge.commitResult = "garbage"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))
        assertTrue(logs.any { it.contains("undo evaluation failed") })

        // Unexpected verdict token: fail-safe, logged.
        logs.clear()
        bridge.commitResult = "32|10.00|45.00|maybe|0.5000|0.5000|0"
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))
        assertTrue(logs.any { it.contains("unexpected verdict") })

        // Confinement: every inference ran on the worker thread.
        assertTrue(bridge.commitThreads.isNotEmpty())
        assertTrue(bridge.commitThreads.all { it == LlamaUndoModelRuntime.WORKER_THREAD_NAME })
    }

    @Test
    fun shouldUndoWhenNotReadyNeverCommits() {
        val bridge = FakeBridge()
        val rt = runtime(bridge) // never preloaded
        assertFalse(rt.shouldUndo("stoor", "store", "I went to the"))
        assertEquals(0, bridge.commitCount)
    }

    @Test
    fun smokeInferenceRunsOneFullEvaluationInDebug() {
        val bridge = FakeBridge()
        val rt = runtime(bridge, smokeOnLoad = true)
        rt.preload()
        assertTrue(awaitUntil { rt.isReady })
        assertTrue(awaitUntil { bridge.commitCount >= 1 })
        assertEquals(1, bridge.commitCount)
        assertTrue(bridge.prompts.single().contains("Typed word: stoor"))
        assertTrue(logs.any { it.startsWith("smoke inference:") })
    }

    @Test
    fun parseCommitResultHandlesHappyPathAndMalformed() {
        val ok = parseCommitResult("32|10.50|45.25|no|0.1000|0.9000|0")
        assertEquals(32, ok?.promptTokens)
        assertEquals(10.5, ok?.promptMs)
        assertEquals(45.25, ok?.totalMs)
        assertEquals("no", ok?.verdict)
        assertEquals(0.1, ok?.pAppropriate)
        assertEquals(0.9, ok?.pUndo)
        assertEquals(0, ok?.error)

        assertNull(parseCommitResult("garbage"))
        assertNull(parseCommitResult("1|2|3|no|0.5|0.5"))
        assertNull(parseCommitResult("1|2|3|no|x|0.5|0"))
    }
}