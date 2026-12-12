package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith

/**
 * The issue 9 guard at keyboard start: preload only when autocorrect is
 * enabled (no swaps to judge when it is off, so no model resident).
 */
@RunWith(RobolectricTestRunner::class)
class UndoBootTest {

    private class FakeRuntime : UndoModelRuntime {
        override var isReady: Boolean = false
        var preloadCalled = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, context: String): Boolean = false
        override fun preload() {
            preloadCalled = true
        }
    }

    @Test
    fun guardSkipsPreloadWhenAutocorrectDisabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(ApplicationProvider.getApplicationContext(), false) { fake }
        assertNull(result)
        assertFalse(fake.preloadCalled)
    }

    @Test
    fun guardPreloadsWhenAutocorrectEnabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(ApplicationProvider.getApplicationContext(), true) { fake }
        assertSame(fake, result)
        assertTrue(fake.preloadCalled)
    }
}