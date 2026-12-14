package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.content.Context
import android.util.Log

/**
 * Keyboard-start hook for the undo runtime, called from the IME service's
 * onCreate. Preloads the model on the runtime's worker when autocorrect is
 * enabled — with autocorrect off there are no swaps to judge, so no model is
 * held resident. Never blocks the start path.
 */
object UndoBoot {

    /** The runtime for this IME instance; consumed by [UndoCore]. */
    @Volatile
    var runtime: UndoModelRuntime? = null
        private set

    /** Returns the preloaded runtime, or null when the guard skipped it. */
    @JvmStatic
    @JvmOverloads
    fun onImeStart(
        context: Context,
        autoCorrectionEnabled: Boolean,
        create: (Context) -> UndoModelRuntime = UndoModelRuntimes::create,
    ): UndoModelRuntime? {
        UndoDebugLog.init(context) // KLEB-DEBUG-LOG (remove with UndoDebugLog)
        if (!autoCorrectionEnabled) {
            UndoDebugLog.log(LlamaUndoModelRuntime.TAG, "autocorrect disabled; undo model not preloaded")
            return null
        }
        val rt = create(context)
        runtime = rt
        rt.preload()
        return rt
    }
}