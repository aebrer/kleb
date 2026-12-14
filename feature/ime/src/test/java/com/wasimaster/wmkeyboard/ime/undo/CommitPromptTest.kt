package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The prompt shape is the liftable piece of the issue-8 prototype (validated
 * on the OnePlus 11, committed in e11713c): context + typed word + single
 * suggested correction, asking for a yes/no appropriateness answer. The
 * contract is an asset (AGENTS.md): it does not change without a decision.
 */
class CommitPromptTest {

    @Test
    fun promptCarriesContextTypedWordAndCorrection() {
        val prompt = CommitPrompt.build("I went to the", "stoor", "store")
        assertEquals(
            "Context: I went to the\n" +
                "Typed word: stoor\n" +
                "Suggested correction: store\n" +
                "Is the suggested correction appropriate in this context? Answer with yes or no.",
            prompt,
        )
    }

    @Test
    fun promptToleratesMissingContext() {
        val prompt = CommitPrompt.build(null, "teh", null)
        assertEquals(
            "Context: \n" +
                "Typed word: teh\n" +
                "Suggested correction: \n" +
                "Is the suggested correction appropriate in this context? Answer with yes or no.",
            prompt,
        )
    }

    @Test
    fun contextJoinsPrefixAndSuffixAndCollapsesWhitespace() {
        assertEquals("much I can show just", CommitPrompt.context("much I can show ", " just"))
        assertEquals("much I can show", CommitPrompt.context("much I can show ", ""))
        assertEquals("just", CommitPrompt.context("", " just"))
    }
}