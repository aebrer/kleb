package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * The default llama.cpp-backed [UndoModelRuntime] (issue 16): bundles the
 * default weights (issue 12 record), runs the two-choice evaluation on a
 * dedicated background worker, and keeps the model resident for the IME's
 * lifetime (the validated shape from issue 8's prototype measurements).
 *
 * Threading contract (issue 9): every native call — load and inference — runs
 * on this runtime's single worker thread; [shouldUndo] marshals to that worker
 * and blocks the caller for the result. Callers must therefore sit off the
 * typing/suggestion path — the undo core (issue 17) schedules evaluations from
 * its own background context. The typing path never calls [shouldUndo].
 *
 * Failure contract: load or evaluation failures are logged explicitly and
 * degrade to "no undo" (the swap stands; fail-safe, per issue 17's philosophy).
 * Nothing degrades silently.
 */
class LlamaUndoModelRuntime(
    private val bridge: UndoNativeBridge,
    private val weightsDir: File,
    private val assetOpener: (String) -> InputStream,
    private val expectedModelBytes: Long = EXPECTED_MODEL_BYTES,
    private val smokeOnLoad: Boolean = BuildConfig.DEBUG,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) : UndoModelRuntime {

    companion object {
        const val TAG = "kleb-undo"

        /** Issue 12 decision record (README, "Default-weights licensing"). */
        const val MODEL_FILE_NAME = "Qwen3-0.6B-Q4_K_M.gguf"
        const val ASSET_NAME = "models/$MODEL_FILE_NAME"
        const val EXPECTED_MODEL_BYTES = 396_705_472L

        /** The prototype-validated shape (issue 8, measured on the OnePlus 11).
         *  Throughput tuning is deferred (issue 9). */
        const val N_CTX = 512
        const val N_THREADS = 4

        /** The two answer candidates; each must tokenize to a single token. */
        const val CANDIDATE_APPROPRIATE = "yes"
        const val CANDIDATE_UNDO = "no"

        const val WORKER_THREAD_NAME = "kleb-undo-worker"

        // Debug smoke pair: a representative annoying-replacement shape.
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

    /** Dispatches extraction + model load to the worker; never blocks the caller. */
    override fun preload() {
        worker.execute {
            try {
                val reason = bridge.unavailableReason
                if (reason != null) {
                    log("native runtime unavailable, model not loaded: $reason")
                    return@execute
                }
                val path = extractWeights()
                val coldMs = bridge.loadModel(path, N_CTX, N_THREADS)
                if (coldMs < 0) {
                    log("model load failed (cold load returned $coldMs)")
                    return@execute
                }
                isReady = true
                log("model loaded (cold %.0f ms, n_ctx=%d, n_threads=%d)".format(coldMs, N_CTX, N_THREADS))
                if (smokeOnLoad) runSmokeInference()
            } catch (e: Throwable) {
                log("preload failed: $e")
            }
        }
    }

    /**
     * Runs one evaluation on the worker and blocks the caller for the verdict.
     * Off the typing path by contract (see class KDoc). Returns false — no
     * undo — when the runtime is not ready or the evaluation fails; failures
     * are logged explicitly.
     */
    override fun shouldUndo(typedWord: String, suggestedCorrection: String, context: String): Boolean {
        if (!isReady) return false
        return try {
            worker.submit(Callable { evaluate(typedWord, suggestedCorrection, context) }).get()
        } catch (e: Exception) {
            log("undo evaluation failed: $e")
            false
        }
    }

    private fun evaluate(typedWord: String, suggestedCorrection: String, context: String): Boolean {
        val prompt = CommitPrompt.build(context, typedWord, suggestedCorrection)
        val raw = bridge.commit(prompt, CANDIDATE_APPROPRIATE, CANDIDATE_UNDO)
        val result = parseCommitResult(raw)
        if (result == null || result.error != 0) {
            log("undo evaluation failed: $raw")
            return false // fail-safe: the swap stands
        }
        if (result.verdict != CANDIDATE_APPROPRIATE && result.verdict != CANDIDATE_UNDO) {
            log("undo evaluation returned unexpected verdict: $raw")
            return false
        }
        return result.verdict == CANDIDATE_UNDO
    }

    /**
     * Copies the bundled weights asset to [weightsDir] on first use (llama.cpp
     * needs a real file path to mmap). Idempotent: an existing file of the
     * expected size is kept. Writes to a temporary file first so an interrupted
     * copy can never leave a half-file that passes the size check.
     */
    private fun extractWeights(): String {
        if (!weightsDir.isDirectory && !weightsDir.mkdirs() && !weightsDir.isDirectory) {
            error("cannot create weights dir ${weightsDir.absolutePath}")
        }
        val target = File(weightsDir, MODEL_FILE_NAME)
        if (target.isFile && target.length() == expectedModelBytes) {
            return target.absolutePath // already extracted
        }
        val tmp = File(weightsDir, "$MODEL_FILE_NAME.part")
        assetOpener(ASSET_NAME).use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        if (tmp.length() != expectedModelBytes) {
            tmp.delete()
            error("extracted weights size mismatch: ${tmp.length()} != $expectedModelBytes")
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            error("cannot move extracted weights into place")
        }
        return target.absolutePath
    }

    /** Debug-only end-to-end proof: one full inference through the runtime,
     *  logged for logcat. The deterministic entry point for on-device
     *  validation (issue 16 acceptance). */
    private fun runSmokeInference() {
        val raw = bridge.commit(
            CommitPrompt.build(SMOKE_CONTEXT, SMOKE_TYPED_WORD, SMOKE_CORRECTION),
            CANDIDATE_APPROPRIATE, CANDIDATE_UNDO,
        )
        log("smoke inference: $raw")
    }
}

/** One parsed native commit result: "promptTokens|promptMs|totalMs|verdict|pA|pB|err". */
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