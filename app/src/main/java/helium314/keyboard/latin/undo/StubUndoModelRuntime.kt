package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

/**
 * Placeholder stub for [UndoModelRuntime] — the skeleton stage of issue 15.
 * Has no behavior: never ready, never undoes. The native runtime (issue 16)
 * replaces it; the undo core (issue 17) decides when to consult a runtime.
 */
object StubUndoModelRuntime : UndoModelRuntime {

    override val isReady: Boolean = false

    override fun shouldUndo(typedWord: String, suggestedCorrection: String, context: String): Boolean = false
}