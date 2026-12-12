package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

/**
 * Boundary between kleb's undo layer and the on-device model runtime.
 *
 * The undo layer judges autocorrect's swaps — whether replacing a typed word
 * with its suggested correction was wrong — and restores the typed word when
 * it was. The judgment runs on the System 1 decision model, after the swap,
 * as surrounding context arrives; it never blocks the typing path. Per the
 * runtime-placement decision, inference is native and the decision logic stays
 * in Kotlin. This interface is the seam the native runtime implements
 * (issue 16); the undo core (issue 17) and the undo UX (issue 18) build on it.
 *
 * The default implementation ([LlamaUndoModelRuntime], issue 16) runs
 * inference on a dedicated background worker and preloads its weights at
 * keyboard start, guarded by autocorrect being enabled (issue 9).
 */
interface UndoModelRuntime {

    /** Whether the runtime and its weights are ready to evaluate. */
    val isReady: Boolean

    /**
     * Judge one completed autocorrect swap: was replacing [typedWord] with
     * [suggestedCorrection] wrong, given the surrounding [context]?
     *
     * @return true if the undo layer should restore the typed word.
     */
    fun shouldUndo(typedWord: String, suggestedCorrection: String, context: String): Boolean

    /**
     * Begins loading the runtime and its weights on the runtime's own worker;
     * never blocks the caller. Default: no-op for runtimes without a model
     * lifecycle.
     */
    fun preload() {}
}