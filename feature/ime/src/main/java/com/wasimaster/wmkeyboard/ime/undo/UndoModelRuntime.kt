package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

/**
 * Boundary between kleb's undo layer and the on-device model runtime.
 *
 * The undo layer judges autocorrect's swaps — whether replacing a typed word
 * with its suggested correction was wrong — and restores the typed word when
 * it was. The judgment runs on the System 1 decision model, after the swap,
 * as surrounding context arrives; it never blocks the typing path. Inference
 * and the calibrated verdict bar are native (llama.cpp,
 * kleb_undo_runtime.cpp); the Kotlin side builds the prompt and maps the
 * verdict.
 *
 * The default implementation ([LlamaUndoModelRuntime]) runs inference on a
 * dedicated background worker and preloads its weights at keyboard start,
 * guarded by autocorrect being enabled.
 */
interface UndoModelRuntime {

    /** Whether the runtime and its weights are ready to evaluate. */
    val isReady: Boolean

    /**
     * Judge one completed autocorrect swap: was replacing [typedWord] with
     * [suggestedCorrection] wrong, given the field window around it
     * ([prefix] in front, [suffix] behind)?
     *
     * @return true if the undo layer should restore the typed word.
     */
    fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean

    /**
     * Begins loading the runtime and its weights on the runtime's own worker;
     * never blocks the caller. Default: no-op for runtimes without a model
     * lifecycle.
     */
    fun preload() {}

    /**
     * Releases the loaded model. Implementations mark themselves not ready
     * immediately and run native teardown on their own worker, serialized
     * with load/inference. Default: no-op for runtimes without a model
     * lifecycle.
     */
    fun unload() {}

    /**
     * Blocks until the teardown enqueued by the most recent [unload] has
     * run on the runtime's worker. [UndoBoot] awaits this before creating
     * a replacement runtime, so a replacement preload can never race the
     * old runtime's native unload. No-op when no unload is pending.
     */
    fun awaitTeardown() {}

    /**
     * Whether teardown enqueued by the most recent [unload] is still
     * running. [UndoBoot] uses this to defer replacement creation off the
     * calling thread instead of blocking it. Default: no pending teardown.
     */
    fun hasPendingTeardown(): Boolean = false
}