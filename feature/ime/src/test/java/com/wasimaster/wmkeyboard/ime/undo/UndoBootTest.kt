package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The autocorrect guard at keyboard start: preload only when autocorrect is
 * enabled (no swaps to judge when it is off, so no model resident).
 */
@RunWith(RobolectricTestRunner::class)
class UndoBootTest {

    private class FakeRuntime : UndoModelRuntime {
        override var isReady: Boolean = false
        var preloadCalled = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean = false
        override fun preload() {
            preloadCalled = true
        }
    }

    @Test
    fun guardSkipsPreloadWhenAutocorrectDisabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), false) { fake }
        assertNull(result)
        assertFalse(fake.preloadCalled)
    }

    @Test
    fun guardPreloadsWhenAutocorrectEnabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), true) { fake }
        assertSame(fake, result)
        assertTrue(fake.preloadCalled)
    }
}