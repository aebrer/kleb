package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import helium314.keyboard.latin.utils.JniUtils

/**
 * The native inference seam of [LlamaUndoModelRuntime] (issue 16). Production
 * is [JniUndoNativeBridge]; tests substitute a fake so every Kotlin-side
 * behavior stays testable off-device.
 */
interface UndoNativeBridge {

    /** Non-null when the native runtime cannot be used (e.g. this ABI has no
     *  packaged llama.cpp libraries). Never null once loaded successfully. */
    val unavailableReason: String?

    /** Loads the model from [path]; returns cold-load wall-clock ms, or a
     *  negative value on failure. */
    fun loadModel(path: String, nCtx: Int, nThreads: Int): Double

    /** One two-choice evaluation. Returns the pipe-delimited result string the
     *  native side produces (parsed by [LlamaUndoModelRuntime]). */
    fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String

    fun unload()
}

/**
 * JNI bridge over kleb_undo_runtime.cpp, which resolves the vendored llama.cpp
 * API through the platform loader. Library loading follows [NativeLoadProbe]'s
 * pattern: never throws — an unloadable runtime (e.g. a non-arm64 ABI without
 * packaged libraries) is reported through [unavailableReason] instead.
 */
object JniUndoNativeBridge : UndoNativeBridge {

    private const val LIB_LLAMA = "llama"

    /** Error code the bridge itself reports when the runtime is unavailable
     *  (the native side uses 99 for "not loaded"; any non-zero means failure). */
    internal const val ERROR_NATIVE_UNAVAILABLE = 8

    override val unavailableReason: String? = runCatching {
        // The IME's own JNI library carries the runtime's native methods;
        // loading is idempotent. libllama.so and its ggml dependencies load
        // via the platform loader; the native side resolves them with dlopen.
        System.loadLibrary(JniUtils.JNI_LIB_NAME)
        System.loadLibrary(LIB_LLAMA)
    }.exceptionOrNull()?.let { "llama runtime not loadable: ${it.message}" }

    @JvmStatic
    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Double

    @JvmStatic
    external fun nativeCommit(prompt: String, candidateAppropriate: String, candidateUndo: String): String

    @JvmStatic
    external fun nativeUnload()

    override fun loadModel(path: String, nCtx: Int, nThreads: Int): Double =
        if (unavailableReason != null) -1.0 else nativeLoad(path, nCtx, nThreads)

    override fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String =
        if (unavailableReason != null) "0|0|0||0|0|$ERROR_NATIVE_UNAVAILABLE"
        else nativeCommit(prompt, candidateAppropriate, candidateUndo)

    override fun unload() {
        if (unavailableReason == null) nativeUnload()
    }
}