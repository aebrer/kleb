package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.util.Log
import java.io.File
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The default llama.cpp-backed [UndoModelRuntime]: bundles the default weights
 * (kleb issue 12 record), runs the CommitPrompt candidate judgment on a
 * dedicated background worker, and keeps the model resident for the IME's
 * lifetime (the validated shape from issue 8's prototype measurements).
 *
 * Threading contract: every native call — load and inference — runs on this
 * runtime's single worker thread; [shouldUndo] marshals to that worker and
 * blocks the caller for the result. Callers must therefore sit off the
 * typing/suggestion path — [UndoCore] schedules evaluations from its own
 * executor. The typing path never calls [shouldUndo].
 *
 * Failure contract: load or evaluation failures are logged explicitly and
 * degrade to "no undo" (the swap stands). Nothing degrades silently.
 */
class LlamaUndoModelRuntime(
    private val bridge: UndoNativeBridge,
    private val weightsDir: File,
    private val assetOpener: (String) -> InputStream,
    private val expectedModelBytes: Long = EXPECTED_MODEL_BYTES,
    private val expectedAdapterBytes: Long = EXPECTED_ADAPTER_BYTES,
    // KLEB-DEBUG-LOG (remove with UndoDebugLog after debugging)
    private val log: (String) -> Unit = { UndoDebugLog.log(TAG, it) },
) : UndoModelRuntime {

    companion object {
        const val TAG = "kleb-undo"

        /** kleb issue 12 decision record (README, "Default-weights licensing"). */
        const val MODEL_FILE_NAME = "Qwen3-0.6B-Q4_K_M.gguf"
        const val ASSET_NAME = "models/$MODEL_FILE_NAME"
        const val EXPECTED_MODEL_BYTES = 396_705_472L

        /** The judgment adapter (ADR 0001): LoRA over the base, trained on
         *  Drew's confirmed swap judgments; committed to the repo and bundled. */
        const val ADAPTER_FILE_NAME = "lora-06b-final.gguf"
        const val ADAPTER_ASSET_NAME = "models/$ADAPTER_FILE_NAME"
        const val EXPECTED_ADAPTER_BYTES = 40_397_568L

        /** The prototype-validated shape (issue 8, measured on the OnePlus 11).
         *  Throughput tuning is deferred (issue 9). */
        const val N_CTX = 512
        const val N_THREADS = 4

        /** The two answer candidates; each must tokenize to a single token
         *  (issue 16 contract, enforced natively). "no" undoes, "yes" stands. */
        const val CANDIDATE_APPROPRIATE = "yes"
        const val CANDIDATE_UNDO = "no"

        const val WORKER_THREAD_NAME = "kleb-undo-worker"

        // Smoke pair: a representative annoying-replacement shape. One run per
        // successful preload — the on-device validation entry point.
        private const val SMOKE_CONTEXT = "I went to the"
        private const val SMOKE_TYPED_WORD = "stoor"
        private const val SMOKE_CORRECTION = "store"
    }

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, WORKER_THREAD_NAME).apply { isDaemon = true }
    }

    @Volatile
    override var isReady: Boolean = false
        private set

    /** Bumped by [unload]; queued preload/inference work from an older
     *  generation is discarded instead of loading or judging after disable. */
    private val generation = AtomicInteger(0)

    /** Dispatches extraction + model load to the worker; never blocks the caller. */
    override fun preload() {
        val gen = generation.get()
        worker.execute {
            if (generation.get() != gen) return@execute // unloaded while queued
            try {
                val reason = bridge.unavailableReason
                if (reason != null) {
                    log("native runtime unavailable, model not loaded: $reason")
                    return@execute
                }
                val path = extract(ASSET_NAME, MODEL_FILE_NAME, expectedModelBytes)
                val adapterPath = extract(ADAPTER_ASSET_NAME, ADAPTER_FILE_NAME, expectedAdapterBytes)
                if (generation.get() != gen) return@execute // unloaded mid-extract
                val coldMs = bridge.loadModel(path, N_CTX, N_THREADS, adapterPath)
                if (coldMs < 0) {
                    log("model load failed (cold load returned $coldMs)")
                    return@execute
                }
                if (generation.get() != gen) {
                    // Unloaded while loading: release what just loaded, no smoke.
                    bridge.unload()
                    return@execute
                }
                isReady = true
                log("model loaded (cold %.0f ms, n_ctx=%d, n_threads=%d)".format(coldMs, N_CTX, N_THREADS))
                if (generation.get() == gen) runSmokeInference()
            } catch (e: Throwable) {
                log("preload failed: $e")
            }
        }
    }

    /** Completed by the worker task enqueued by the latest [unload]. */
    @Volatile
    private var unloadDone: java.util.concurrent.CountDownLatch? = null

    /**
     * Marks not ready immediately, invalidates queued preload/inference, and
     * unloads natively on the worker — serialized with load/inference. The
     * native side additionally serializes load/commit/unload with a mutex,
     * but the mutex does not order a replacement load before this unload;
     * callers that replace this runtime must [awaitTeardown] first.
     */
    override fun unload() {
        generation.incrementAndGet()
        isReady = false
        val done = java.util.concurrent.CountDownLatch(1)
        unloadDone = done
        worker.execute {
            try {
                bridge.unload()
            } catch (e: Throwable) {
                log("unload failed: $e")
            } finally {
                done.countDown()
            }
        }
    }

    override fun awaitTeardown() {
        // Never wait on ourselves: the worker runs the teardown task.
        if (Thread.currentThread().name == WORKER_THREAD_NAME) return
        unloadDone?.await()
    }

    override fun hasPendingTeardown(): Boolean {
        val done = unloadDone
        return done != null && done.count > 0
    }

    /**
     * Runs one evaluation on the worker and blocks the caller for the verdict.
     * Off the typing path by contract (see class KDoc). Returns false — no
     * undo — when the runtime is not ready or the evaluation fails; failures
     * are logged explicitly.
     */
    override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean {
        if (!isReady) return false
        val gen = generation.get()
        return try {
            worker.submit(Callable {
                // Unloaded while this was queued: never commit after disable.
                if (!isReady || generation.get() != gen) false
                else evaluate(typedWord, suggestedCorrection, prefix, suffix)
            }).get()
        } catch (e: Exception) {
            log("undo evaluation failed: $e")
            false
        }
    }

    private fun marginOf(pAppropriate: Double): Double {
        val p = pAppropriate.coerceIn(1e-9, 1.0 - 1e-9)
        return Math.log((1.0 - p) / p)
    }

    private fun evaluate(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean {
        val prompt = CommitPrompt.build(CommitPrompt.context(prefix, suffix), typedWord, suggestedCorrection)
        val raw = bridge.commit(prompt, CANDIDATE_APPROPRIATE, CANDIDATE_UNDO)
        val result = parseCommitResult(raw)
        if (result == null || result.error != 0) {
            log("undo evaluation failed: $raw")
            return false // fail-safe: the swap stands
        }
        log("judge: typed=$typedWord corr=$suggestedCorrection verdict=${result.verdict} " +
            "prompt=${result.promptTokens}tok/${"%.0f".format(result.promptMs)}ms " +
            "total=${"%.0f".format(result.totalMs)}ms p_approp=${result.pAppropriate} " +
            "margin=${"%.2f".format(marginOf(result.pAppropriate))}")
        if (result.verdict != CANDIDATE_APPROPRIATE && result.verdict != CANDIDATE_UNDO) {
            log("undo evaluation returned unexpected verdict: $raw")
            return false
        }
        return result.verdict == CANDIDATE_UNDO
    }

    internal data class CommitResult(
        val promptTokens: Int,
        val promptMs: Double,
        val totalMs: Double,
        val verdict: String,
        val pAppropriate: Double,
        val pUndo: Double,
        val error: Int,
    )

    internal fun parseCommitResult(raw: String): CommitResult? {
        val parts = raw.split("|")
        if (parts.size != 7) return null
        return try {
            CommitResult(
                promptTokens = parts[0].toInt(),
                promptMs = parts[1].toDouble(),
                totalMs = parts[2].toDouble(),
                verdict = parts[3],
                pAppropriate = parts[4].toDouble(),
                pUndo = parts[5].toDouble(),
                error = parts[6].toInt(),
            )
        } catch (e: NumberFormatException) {
            null
        }
    }

    /**
     * Copies a bundled asset to [weightsDir] on first use (llama.cpp needs a
     * real file path to mmap). Idempotent: an existing file of the expected
     * size is kept. Writes to a temporary file first so an interrupted copy
     * can never leave a half-file that passes the size check.
     */
    private fun extract(assetName: String, fileName: String, expectedBytes: Long): String {
        if (!weightsDir.isDirectory && !weightsDir.mkdirs() && !weightsDir.isDirectory) {
            error("cannot create weights dir ${weightsDir.absolutePath}")
        }
        val target = File(weightsDir, fileName)
        if (target.isFile && target.length() == expectedBytes) {
            return target.absolutePath // already extracted
        }
        val tmp = File(weightsDir, "$fileName.part")
        assetOpener(assetName).use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        if (tmp.length() != expectedBytes) {
            tmp.delete()
            error("extracted $fileName size mismatch: ${tmp.length()} != $expectedBytes")
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            error("cannot move extracted $fileName into place")
        }
        return target.absolutePath
    }

    /** End-to-end proof after load: one full judgment, logged for logcat. */
    private fun runSmokeInference() {
        val raw = bridge.commit(
            CommitPrompt.build(SMOKE_CONTEXT, SMOKE_TYPED_WORD, SMOKE_CORRECTION),
            CANDIDATE_APPROPRIATE, CANDIDATE_UNDO,
        )
        val result = parseCommitResult(raw)
        log("smoke inference: " + (result?.let { "verdict=${it.verdict} prompt=${it.promptTokens}tok/${"%.0f".format(it.promptMs)}ms total=${"%.0f".format(it.totalMs)}ms" } ?: raw))
    }
}
