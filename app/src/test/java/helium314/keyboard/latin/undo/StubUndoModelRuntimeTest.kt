package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import kotlin.test.Test
import kotlin.test.assertFalse

/**
 * Trivial skeleton-stage test promised by issue 15's plan: the undo model
 * boundary compiles and its stub returns a placeholder decision. Full
 * behavior tests land with the undo core (issue 17).
 */
class StubUndoModelRuntimeTest {

    @Test
    fun stubIsNeverReadyAndNeverUndoes() {
        val runtime: UndoModelRuntime = StubUndoModelRuntime
        assertFalse(runtime.isReady)
        assertFalse(runtime.shouldUndo("teh", "the", "I went toteh store yesterday"))
    }
}