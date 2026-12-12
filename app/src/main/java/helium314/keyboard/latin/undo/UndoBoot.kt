package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import android.content.Context
import helium314.keyboard.latin.utils.Log

/**
 * Keyboard-start hook for the undo runtime (issue 16), called from
 * LatinIME.onCreate. Preloads the model on the runtime's worker when
 * autocorrect is enabled — the issue 9 guard: with autocorrect off there are
 * no swaps to judge, so no model is held resident. Never blocks the start
 * path; [LlamaUndoModelRuntime.preload] dispatches to the worker.
 */
object UndoBoot {

    /** The runtime for this IME instance; consumed by the undo core (issue 17). */
    @Volatile
    var runtime: UndoModelRuntime? = null
        private set

    /** Returns the preloaded runtime, or null when the guard skipped it. */
    @JvmStatic
    @JvmOverloads
    fun onImeStart(
        context: Context,
        autoCorrectionEnabledPerUserSettings: Boolean,
        create: (Context) -> UndoModelRuntime = UndoModelRuntimes::create,
    ): UndoModelRuntime? {
        if (!autoCorrectionEnabledPerUserSettings) {
            Log.i(LlamaUndoModelRuntime.TAG, "autocorrect disabled; undo model not preloaded")
            return null
        }
        val rt = create(context)
        runtime = rt
        rt.preload()
        return rt
    }
}