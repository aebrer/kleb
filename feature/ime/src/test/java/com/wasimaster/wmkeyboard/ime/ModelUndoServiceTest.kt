package com.wasimaster.wmkeyboard.ime

import com.wasimaster.wmkeyboard.core.layout.Key
import com.wasimaster.wmkeyboard.core.layout.KeyAction
import com.wasimaster.wmkeyboard.core.prediction.SuggestionEngine
import com.wasimaster.wmkeyboard.core.prediction.Trie
import com.wasimaster.wmkeyboard.core.prediction.UserLexicon
import com.wasimaster.wmkeyboard.core.settings.AutocorrectSettings
import com.wasimaster.wmkeyboard.core.settings.KeyboardSettings
import com.wasimaster.wmkeyboard.core.settings.SuggestionStripSettings
import com.wasimaster.wmkeyboard.core.transliteration.BengaliPhoneticIndex
import com.wasimaster.wmkeyboard.ime.undo.UndoBoot
import com.wasimaster.wmkeyboard.ime.undo.UndoModelRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import android.os.Looper

/**
 * Model-based undo off, autocorrect on: ordinary corrections still occur,
 * the model layer is disabled (no runtime, no judgment, no automatic
 * revert), and manual chip undo still works. Re-enabling through the same
 * production seam restores model judgment. The seam is
 * [WMKeyboardService.reconcileModelUndo] — the collector's handler — not a
 * reflective `setEnabled` call, so the effective-state derivation
 * (`autocorrect && modelUndoEnabled`) and the `UndoBoot.update` wiring are
 * what these tests exercise. Modeled on [UndoChipChainTest]'s harness.
 */
@RunWith(RobolectricTestRunner::class)
class ModelUndoServiceTest {

    private class FakeRuntime(
        var verdict: Boolean = true,
    ) : UndoModelRuntime {
        override var isReady: Boolean = false
        var calls = 0
        var preloadCalled = false
        var unloadCalled = false
        override fun shouldUndo(typedWord: String, suggestedCorrection: String, prefix: String, suffix: String): Boolean {
            calls++
            return verdict
        }
        override fun preload() {
            preloadCalled = true
            isReady = true
        }
        override fun unload() {
            unloadCalled = true
            isReady = false
        }
    }

    private fun settings(modelUndoEnabled: Boolean) = KeyboardSettings(
        learnFromTyping = false,
        correction = AutocorrectSettings(enabled = true, modelUndoEnabled = modelUndoEnabled),
        suggestionStrip = SuggestionStripSettings(undoChipObviousness = 1f),
    )

    private fun engine() = SuggestionEngine(
        Trie().apply {
            insert("the", 9000)
            insert("and", 8000)
            insert("cat", 6000)
            insert("sat", 5000)
            insert("on", 7000)
            insert("a", 7500)
            insert("mat", 4000)
        },
        BengaliPhoneticIndex(emptyList()),
        UserLexicon(null),
    )

    private fun keyboard(editor: RecordingEditor): GlideKeyboard {
        val service = GlideKeyboard(editor)
        plantPersonalStores(service)
        val field = WMKeyboardService::class.java.getDeclaredField("suggestionEngine")
        field.isAccessible = true
        field.set(service, engine())
        seedState(
            service,
            glideReadyState(
                settings = settings(modelUndoEnabled = false),
                fieldNoSuggestions = false,
            ),
        )
        return service
    }

    private fun coreEnabled(service: WMKeyboardService): Boolean {
        val undoField = WMKeyboardService::class.java.getDeclaredField("klebUndo")
        undoField.isAccessible = true
        val core = undoField.get(service)
        val enabledField = core.javaClass.getDeclaredField("enabled")
        enabledField.isAccessible = true
        return enabledField.getBoolean(core)
    }

    private fun typeWords(service: GlideKeyboard, words: String) {
        for (word in words.split(' ')) {
            for (key in word) service.onKey(Key(label = key.toString()))
            service.onKey(Key(label = "space", action = KeyAction.Space))
        }
    }

    private fun chain(service: GlideKeyboard): List<String> {
        val field = WMKeyboardService::class.java.getDeclaredField("undoChain")
        field.isAccessible = true
        return (field.get(service) as Collection<*>).map { entry ->
            val typed = entry!!.javaClass.getDeclaredField("typed")
            typed.isAccessible = true
            typed.get(entry) as String
        }
    }

    private fun tapUndo(service: GlideKeyboard) {
        seedState(service, service.uiState.value.copy(undoChips = UndoChips(correctionUndo = chain(service).lastOrNull())))
        service.onRevisionSuggestionTapped()
    }

    private fun waitForText(editor: RecordingEditor, expected: String, timeoutMs: Long = 3000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && editor.text.toString() != expected) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(expected, editor.text.toString())
    }

    @After
    fun cleanup() {
        UndoBoot.reset()
    }

    @Test
    fun `autocorrect still runs and manual chip undo works with model undo off`() {
        val editor = RecordingEditor()
        val service = keyboard(editor)
        var createCalls = 0
        val fake = FakeRuntime()
        // Production seam, autocorrect on + model undo off: no runtime is
        // created and the core is disabled.
        service.reconcileModelUndo(settings(modelUndoEnabled = false)) { createCalls++; fake }
        assertFalse(coreEnabled(service))
        assertNull(UndoBoot.runtime)
        assertEquals(0, createCalls)

        typeWords(service, "teh adn")
        // Corrections happened despite the model layer being off...
        assertEquals("the and ", editor.text.toString())
        assertEquals(listOf("teh", "adn"), chain(service))
        // ...and no automatic revert fired: the corrections stand, the
        // model was never consulted, and no runtime was installed.
        assertEquals("the and ", editor.text.toString())
        assertEquals(0, fake.calls)
        assertNull(UndoBoot.runtime)

        // Manual chip undo still restores the typed words.
        tapUndo(service)
        assertEquals("the adn ", editor.text.toString())
        tapUndo(service)
        assertEquals("teh adn ", editor.text.toString())
    }

    private fun backspace(service: GlideKeyboard) =
        service.onKey(Key(label = "⌫", action = KeyAction.Delete))

    @Test
    fun `off-period marks are cleared without the model and Backspace undo still works`() {
        val editor = RecordingEditor()
        val service = keyboard(editor)
        val fake = FakeRuntime()
        service.reconcileModelUndo(settings(modelUndoEnabled = false)) { fake }
        assertFalse(coreEnabled(service))

        // One corrected word while off: autocorrect commits "the ", then the
        // disabled boundary drains it through the non-model clearMark path,
        // whose only field effect is re-committing the word itself
        // (deleteSurroundingText + commitText) — observable in commits.
        typeWords(service, "teh")
        assertEquals("the ", editor.text.toString())
        assertTrue(
            "non-model mark cleanup did not re-commit the word; commits=${editor.commits}",
            editor.commits.count { it == "the" } >= 2,
        )
        assertEquals(0, fake.calls)
        assertNull(UndoBoot.runtime)

        // Backspace undo of the correction still works with the model off.
        backspace(service)
        backspace(service)
        assertEquals("teh", editor.text.toString())
    }

    @Test
    fun `re-enabling through the settings seam restores model judgment`() {
        val editor = RecordingEditor()
        val service = keyboard(editor)
        val fake = FakeRuntime(verdict = true)
        // Off first: autocorrect runs, model layer disabled.
        service.reconcileModelUndo(settings(modelUndoEnabled = false)) { fake }
        assertFalse(coreEnabled(service))
        assertNull(UndoBoot.runtime)

        // Re-enable via the same seam, autocorrect setting unchanged: the
        // runtime is installed and preloaded, the core flips on.
        service.reconcileModelUndo(settings(modelUndoEnabled = true)) { fake }
        assertTrue(coreEnabled(service))
        assertSame(fake, UndoBoot.runtime)
        assertTrue(fake.preloadCalled)
        assertTrue(service.uiState.value.settings.correction.enabled)

        // A new swap is judged by the model; the "undo" verdict restores
        // the typed word automatically at the next boundary.
        typeWords(service, "teh adn")
        waitForText(editor, "teh and ")
        assertEquals(1, fake.calls)
    }
}
