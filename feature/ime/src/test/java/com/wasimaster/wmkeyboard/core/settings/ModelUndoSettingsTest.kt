package com.wasimaster.wmkeyboard.core.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The Model-based undo switch through storage: on until set, round-trips,
 * and independent of global autocorrect and per-language autocorrect-off
 * settings (which never control it).
 */
@RunWith(RobolectricTestRunner::class)
class ModelUndoSettingsTest {

    private fun repository() = SettingsRepository(RuntimeEnvironment.getApplication())

    @Test
    fun `an unset switch reads as on`() = runBlocking {
        assertTrue(repository().settings.first().correction.modelUndoEnabled)
    }

    @Test
    fun `off and back on round-trip through storage`() = runBlocking {
        val repository = repository()
        val before = repository.settings.first()
        repository.setModelUndoEnabled(false)
        val off = repository.settings.first()
        assertFalse(off.correction.modelUndoEnabled)
        // Turning it off touches nothing else.
        assertEquals(before.correction.copy(modelUndoEnabled = false), off.correction)
        repository.setModelUndoEnabled(true)
        assertTrue(repository.settings.first().correction.modelUndoEnabled)
    }

    @Test
    fun `model undo is independent of global and per-language autocorrect`() = runBlocking {
        val repository = repository()
        repository.setModelUndoEnabled(false)
        repository.setAutocorrect(true)
        repository.setAutocorrectForLanguage("bn", enabled = false)
        val s = repository.settings.first()
        assertTrue(s.correction.enabled)
        assertEquals(setOf("bn"), s.correction.offLanguages)
        assertFalse(s.correction.modelUndoEnabled)
        // Per-language off does not read as a model-undo state change.
        repository.setAutocorrectForLanguage("bn", enabled = true)
        assertFalse(repository.settings.first().correction.modelUndoEnabled)
        repository.setModelUndoEnabled(true)
        assertTrue(repository.settings.first().correction.modelUndoEnabled)
    }

    @Test
    fun `changing autocorrect leaves the model switch alone`() = runBlocking {
        val repository = repository()
        repository.setModelUndoEnabled(false)
        repository.setAutocorrect(false)
        val s = repository.settings.first()
        assertFalse(s.correction.enabled)
        assertFalse(s.correction.modelUndoEnabled)
        repository.setAutocorrect(true)
        assertFalse(repository.settings.first().correction.modelUndoEnabled)
    }
}
