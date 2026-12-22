package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.content.Context

/**
 * Keyboard-start hook for the undo runtime, called from the IME service's
 * onCreate and on every settings emission that may change the effective
 * model-undo state. Preloads the model on the runtime's worker only when
 * both global autocorrect and the model-based undo preference are on —
 * with either off there are no model judgments, so no model is held
 * resident. Never blocks the start path.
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
        modelUndoEnabled: Boolean = true,
        create: (Context) -> UndoModelRuntime = UndoModelRuntimes::create,
    ): UndoModelRuntime? {
        UndoDebugLog.init(context) // KLEB-DEBUG-LOG (remove with UndoDebugLog)
        return update(context, autoCorrectionEnabled, modelUndoEnabled, create)
    }

    /**
     * Reconciles [runtime] with the effective model-undo state
     * ([autoCorrectionEnabled] && [modelUndoEnabled]): creates and preloads
     * when effective-on and no runtime exists; unloads and clears the
     * reference when effective-off. Repeated toggles and service recreation
     * must not leave a stale runtime or two native owners racing — the
     * reference is cleared before the old runtime's worker teardown runs,
     * and the native side serializes load/commit/unload.
     */
    @JvmStatic
    @JvmOverloads
    fun update(
        context: Context,
        autoCorrectionEnabled: Boolean,
        modelUndoEnabled: Boolean,
        create: (Context) -> UndoModelRuntime = UndoModelRuntimes::create,
    ): UndoModelRuntime? {
        if (!autoCorrectionEnabled || !modelUndoEnabled) {
            val old = runtime
            if (old != null) {
                runtime = null
                UndoDebugLog.log(LlamaUndoModelRuntime.TAG, "model-undo disabled; unloading runtime")
                old.unload()
            }
            return null
        }
        runtime?.let { return it }
        val rt = create(context)
        runtime = rt
        rt.preload()
        return rt
    }

    /** Drops the runtime without unloading (service teardown / test cleanup). */
    @JvmStatic
    fun reset() {
        runtime = null
    }
}
