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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Model-based undo off, autocorrect on: ordinary corrections still occur,
 * the model layer is disabled (no judgment queue, no automatic revert),
 * off-period marks take the non-model cleanup path, and manual chip undo
 * still works. Modeled on [UndoChipChainTest]'s harness.
 */
@RunWith(RobolectricTestRunner::class)
class ModelUndoServiceTest {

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
                settings = KeyboardSettings(
                    learnFromTyping = false,
                    correction = AutocorrectSettings(enabled = true, modelUndoEnabled = false),
                    suggestionStrip = SuggestionStripSettings(undoChipObviousness = 1f),
                ),
                fieldNoSuggestions = false,
            ),
        )
        setModelUndoEnabled(service, false)
        return service
    }

    private fun setModelUndoEnabled(service: WMKeyboardService, enabled: Boolean) {
        val undoField = WMKeyboardService::class.java.getDeclaredField("klebUndo")
        undoField.isAccessible = true
        val core = undoField.get(service)
        core.javaClass.getMethod("setEnabled", java.lang.Boolean.TYPE).invoke(core, enabled)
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

    @Test
    fun `autocorrect still runs and manual chip undo works with model undo off`() {
        val editor = RecordingEditor()
        val service = keyboard(editor)
        assertFalse(coreEnabled(service))

        typeWords(service, "teh adn")
        // Corrections happened despite the model layer being off...
        assertEquals("the and ", editor.text.toString())
        assertEquals(listOf("teh", "adn"), chain(service))
        // ...and no automatic revert fired: the corrections stand.
        assertEquals("the and ", editor.text.toString())

        // Manual chip undo still restores the typed words.
        tapUndo(service)
        assertEquals("the adn ", editor.text.toString())
        tapUndo(service)
        assertEquals("teh adn ", editor.text.toString())
    }

    @Test
    fun `re-enabling model undo leaves autocorrect unchanged`() {
        val editor = RecordingEditor()
        val service = keyboard(editor)
        setModelUndoEnabled(service, true)
        assertEquals(true, coreEnabled(service))
        typeWords(service, "teh")
        assertEquals("the ", editor.text.toString())
        assertEquals(listOf("teh"), chain(service))
    }
}
