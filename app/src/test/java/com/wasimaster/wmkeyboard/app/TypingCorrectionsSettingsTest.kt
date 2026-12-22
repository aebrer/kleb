package com.wasimaster.wmkeyboard.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Model-based undo row (kleb issue 18): a plain-JVM source gate, like
 * the other settings-assistant gate tests, rather than a new Robolectric
 * suite. The row must be visibly gated on global autocorrect (actual
 * visibility, not dependsOn greying), persist through its own setter, and
 * be discoverable via search and icon registry.
 */
class TypingCorrectionsSettingsTest {

    private fun read(path: String): String {
        val file = File(path)
        assertTrue("source not found: ${file.absolutePath}", file.isFile)
        return file.readText()
    }

    @Test
    fun `model undo row is visible only while autocorrect is on`() {
        val screen = read("src/main/java/com/wasimaster/wmkeyboard/app/TypingSettingsScreens.kt")
        assertTrue(
            "model undo row must use actual visibility on autocorrectOn, not dependsOn greying",
            Regex("""item\(\s*visible\s*=\s*autocorrectOn,\s*waitsOnSetting\s*=\s*false""").containsMatchIn(screen) &&
                "R.string.typing_model_undo_title" in screen,
        )
    }

    @Test
    fun `model undo row persists through its own setter and reads its own field`() {
        val screen = read("src/main/java/com/wasimaster/wmkeyboard/app/TypingSettingsScreens.kt")
        assertTrue("setModelUndoEnabled" in screen)
        assertTrue("it.correction.modelUndoEnabled" in screen)
        assertTrue("SettingsDefaults.correction.modelUndoEnabled" in screen)
    }

    @Test
    fun `model undo strings, search entry and icon are registered`() {
        val strings = read("src/main/res/values/strings_typing.xml")
        for (name in listOf("typing_model_undo_title", "typing_model_undo_subtitle", "typing_model_undo_info")) {
            assertTrue("missing string $name", """name="$name""" in strings)
        }
        val search = read("src/main/java/com/wasimaster/wmkeyboard/app/SettingsSearch.kt")
        assertTrue("search entry missing", "R.string.typing_model_undo_title" in search)
        val icons = read("src/main/java/com/wasimaster/wmkeyboard/app/SettingsRowIcons.kt")
        assertTrue("icon entry missing", "put(R.string.typing_model_undo_title)" in icons)
    }

    @Test
    fun `model undo defaults on and is independent in the settings model`() {
        val repository = listOf(
            "../core/settings/src/main/java/com/wasimaster/wmkeyboard/core/settings/SettingsRepository.kt",
            "core/settings/src/main/java/com/wasimaster/wmkeyboard/core/settings/SettingsRepository.kt",
        ).firstNotNullOfOrNull { path -> File(path).takeIf { it.isFile }?.readText() }
            ?: error("SettingsRepository.kt not found from ${File(".").absolutePath}")
        assertTrue("default must be true", "val modelUndoEnabled: Boolean = true" in repository)
        assertTrue("setter missing", "fun setModelUndoEnabled" in repository)
        assertTrue("read path missing", "MODEL_UNDO_ENABLED" in repository)
    }
}
