package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import helium314.keyboard.latin.utils.JniUtils

/**
 * Skeleton proof that kleb's native plumbing works (issue 15, deliverable 4):
 * loads the packaged llama.cpp runtime library and probes for its public API
 * from native code. Replaced by the real model runtime in issue 16 — no
 * inference or undo behavior is wired yet. Nothing in the skeleton calls this;
 * it exists so the NDK wiring can be verified on a device ahead of the
 * runtime work.
 */
object NativeLoadProbe {

    private const val LIB_LLAMA = "llama"

    /**
     * @return a human-readable probe result. Never throws: load failures are
     *         reported as strings (e.g. the library is not packaged for this
     *         ABI, or the device is below the library's API floor).
     */
    fun probe(): String = runCatching {
        // The IME's own JNI library carries nativeProbe(); loading is idempotent.
        System.loadLibrary(JniUtils.JNI_LIB_NAME)
        // Loads libllama.so and its ggml dependencies via the platform loader.
        System.loadLibrary(LIB_LLAMA)
        nativeProbe()
    }.getOrElse { "llama runtime not loadable: ${it.message}" }

    private external fun nativeProbe(): String
}