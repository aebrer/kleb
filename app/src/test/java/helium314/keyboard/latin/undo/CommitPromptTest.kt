package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The prompt shape is the liftable piece of the issue-8 prototype (validated on
 * the OnePlus 11): context + typed word + single suggested correction, asking
 * for a yes/no appropriateness answer.
 */
class CommitPromptTest {

    @Test
    fun promptCarriesContextTypedWordAndCorrection() {
        val prompt = CommitPrompt.build("I went to the", "stoor", "store")
        assertTrue(prompt.contains("Context: I went to the"))
        assertTrue(prompt.contains("Typed word: stoor"))
        assertTrue(prompt.contains("Suggested correction: store"))
        assertTrue(prompt.endsWith("Is the suggested correction appropriate in this context? Answer with yes or no."))
    }

    @Test
    fun promptToleratesMissingContext() {
        val prompt = CommitPrompt.build(null, "teh", null)
        assertTrue(prompt.contains("Context:"))
        assertTrue(prompt.contains("Typed word: teh"))
        assertTrue(prompt.contains("Suggested correction:"))
    }
}