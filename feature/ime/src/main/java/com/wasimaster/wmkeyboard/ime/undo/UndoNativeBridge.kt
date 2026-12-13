package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

/**
 * The native inference seam of [LlamaUndoModelRuntime]. Production is
 * [JniUndoNativeBridge]; tests substitute a fake so every Kotlin-side
 * behavior stays testable off-device.
 */
interface UndoNativeBridge {

    /** Non-null when the native runtime cannot be used (e.g. this ABI has no
     *  packaged llama.cpp libraries). */
    val unavailableReason: String?

    /** Loads the model from [path] with the judgment adapter at [loraPath];
     *  returns cold-load wall-clock ms, or a negative value on failure. */
    fun loadModel(path: String, nCtx: Int, nThreads: Int, loraPath: String): Double

    /** One two-choice evaluation: the native side prefills the prompt once and
     *  returns the pipe-delimited result string the two single-token candidates
     *  decided (parsed by [LlamaUndoModelRuntime]). */
    fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String

    fun unload()
}

/**
 * JNI bridge over kleb_undo_runtime.cpp, which resolves the vendored llama.cpp
 * API through the platform loader. Library loading never throws — an
 * unloadable runtime (e.g. a non-arm64 ABI without packaged libraries) is
 * reported through [unavailableReason] instead.
 */
object JniUndoNativeBridge : UndoNativeBridge {

    private const val LIB_LLAMA = "llama"
    private const val LIB_KLEB_UNDO = "kleb_undo"

    /** Error code the bridge itself reports when the runtime is unavailable
     *  (the native side uses 99 for "not loaded"; any non-zero means failure). */
    internal const val ERROR_NATIVE_UNAVAILABLE = 8

    override val unavailableReason: String? = runCatching {
        // libllama.so and its ggml dependencies load via the platform loader;
        // the native side then resolves them with dlopen/dlsym. libkleb_undo
        // carries the JNI methods and is not linked against llama, so llama
        // must be loaded first.
        System.loadLibrary(LIB_LLAMA)
        System.loadLibrary(LIB_KLEB_UNDO)
    }.exceptionOrNull()?.let { "llama runtime not loadable: ${it.message}" }

    @JvmStatic
    external fun nativeLoad(path: String, lora: String, nCtx: Int, nThreads: Int): Double

    @JvmStatic
    external fun nativeCommit(prompt: String, candA: String, candB: String): String

    @JvmStatic
    external fun nativeUnload()

    override fun loadModel(path: String, nCtx: Int, nThreads: Int, loraPath: String): Double =
        if (unavailableReason != null) -1.0 else nativeLoad(path, loraPath, nCtx, nThreads)

    override fun commit(prompt: String, candidateAppropriate: String, candidateUndo: String): String =
        if (unavailableReason != null) "0|0|0||0|0|$ERROR_NATIVE_UNAVAILABLE"
        else nativeCommit(prompt, candidateAppropriate, candidateUndo)

    override fun unload() {
        if (unavailableReason == null) nativeUnload()
    }
}