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

    /** Runtime whose async native unload is still in flight; a replacement
     *  must not preload until [UndoModelRuntime.awaitTeardown] on it returns. */
    @Volatile
    private var tearingDown: UndoModelRuntime? = null

    /** Last effective state requested by [update]; a deferred replacement
     *  is created only if this is still on when the old teardown finishes. */
    @Volatile
    private var desiredEnabled: Boolean = false

    /** [tearingDown] instance with a deferred replacement already scheduled. */
    @Volatile
    private var replacementPending: UndoModelRuntime? = null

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
     * and a replacement is created only after that teardown completes, so
     * the replacement's load cannot win the race against the old runtime's
     * queued native unload (the native mutex serializes calls but does not
     * order them). When the old teardown is still in flight, replacement
     * creation is deferred to a background thread: this method never blocks
     * its caller (the settings collector runs on the main thread) waiting
     * on the old worker. Returns null while a replacement is deferred.
     */
    @JvmStatic
    @JvmOverloads
    fun update(
        context: Context,
        autoCorrectionEnabled: Boolean,
        modelUndoEnabled: Boolean,
        create: (Context) -> UndoModelRuntime = UndoModelRuntimes::create,
    ): UndoModelRuntime? {
        desiredEnabled = autoCorrectionEnabled && modelUndoEnabled
        if (!desiredEnabled) {
            val old = runtime
            if (old != null) {
                runtime = null
                tearingDown = old
                UndoDebugLog.log(LlamaUndoModelRuntime.TAG, "model-undo disabled; unloading runtime")
                old.unload()
            }
            return null
        }
        runtime?.let { return it }
        tearingDown?.let { pending ->
            if (pending.hasPendingTeardown()) {
                // The old runtime's native unload is still queued on its
                // worker. A replacement preload must not start until it has
                // run, or the new load can succeed against the still-loaded
                // model and the queued unload then frees it underneath the
                // new runtime. Defer creation off the calling thread; the
                // deferred task re-checks [desiredEnabled] on completion,
                // so a disable during teardown creates nothing.
                if (replacementPending !== pending) {
                    replacementPending = pending
                    Thread {
                        pending.awaitTeardown()
                        if (tearingDown === pending) tearingDown = null
                        if (replacementPending === pending) replacementPending = null
                        if (desiredEnabled && runtime == null) {
                            val rt = create(context)
                            runtime = rt
                            rt.preload()
                        }
                    }.apply { isDaemon = true }.start()
                }
                return null
            }
            tearingDown = null
        }
        val rt = create(context)
        runtime = rt
        rt.preload()
        return rt
    }

    /** Drops the runtime without unloading (service teardown / test cleanup). */
    @JvmStatic
    fun reset() {
        runtime = null
        tearingDown = null
        desiredEnabled = false
        replacementPending = null
    }
}
