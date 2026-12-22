package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The effective model-undo guard at keyboard start and on settings changes:
 * preload only when autocorrect AND the model-based undo preference are
 * enabled; disabling unloads and clears the reference; re-enabling reloads.
 */
@RunWith(RobolectricTestRunner::class)
class UndoBootTest {

    private class FakeRuntime : UndoModelRuntime {
        override var isReady: Boolean = false
        var preloadCalled = false
        var unloadCalled = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean = false
        override fun preload() {
            preloadCalled = true
        }
        override fun unload() {
            unloadCalled = true
            isReady = false
        }
    }

    @After
    fun cleanup() {
        UndoBoot.reset()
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

    @Test
    fun guardSkipsPreloadWhenModelUndoDisabled() {
        val fake = FakeRuntime()
        val result = UndoBoot.onImeStart(RuntimeEnvironment.getApplication(), true, modelUndoEnabled = false) { fake }
        assertNull(result)
        assertFalse(fake.preloadCalled)
        assertNull(UndoBoot.runtime)
    }

    @Test
    fun disablingUnloadsAndClearsTheStaleReference() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        assertSame(fake, UndoBoot.runtime)
        val result = UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        assertNull(result)
        assertNull(UndoBoot.runtime)
        assertTrue(fake.unloadCalled)
    }

    @Test
    fun autocorrectOffUnloadsToo() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        UndoBoot.update(RuntimeEnvironment.getApplication(), false, true) { FakeRuntime() }
        assertNull(UndoBoot.runtime)
        assertTrue(fake.unloadCalled)
    }

    @Test
    fun reEnablingCreatesAndPreloadsAgain() {
        val first = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { first }
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, false) { FakeRuntime() }
        val second = FakeRuntime()
        val result = UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { second }
        assertSame(second, result)
        assertTrue(second.preloadCalled)
        assertFalse(second.unloadCalled)
    }

    @Test
    fun repeatedEffectiveOnEmissionsKeepTheSameRuntime() {
        val fake = FakeRuntime()
        UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { fake }
        assertSame(fake, UndoBoot.update(RuntimeEnvironment.getApplication(), true, true) { FakeRuntime() })
        assertTrue(fake.preloadCalled)
    }
}
