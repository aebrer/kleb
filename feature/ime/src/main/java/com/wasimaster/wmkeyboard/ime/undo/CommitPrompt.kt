package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

/**
 * The prompt template for one undo decision (issue 16), lifted from the
 * wayfinder prototype's liftable prompt builder (branch prototype/op11-latency,
 * validated on the OnePlus 11 under issue 8; committed in e11713c). The
 * decision is always typed word vs the single suggested correction, with the
 * surrounding context — the undo layer's whole job (GLOSSARY.md).
 *
 * The two answer candidates ("yes"/"no") must each tokenize to a single
 * token; the native runtime enforces that contract (kur_one_token, error 6).
 * Verdict polarity: "yes" = the correction is appropriate = the swap stands;
 * "no" = undo the swap.
 *
 * Context assembly (matches the training data builder, bit for bit): the
 * field window around the swap with the typed word removed — prefix and
 * suffix joined, whitespace runs collapsed to single spaces, trimmed. The
 * typed word and the correction travel on their own prompt lines, never
 * inside the context.
 */
object CommitPrompt {

    fun build(context: String?, typedWord: String?, suggestedCorrection: String?): String {
        val sb = StringBuilder(256)
        sb.append("Context: ").append(context?.trim() ?: "").append('\n')
        sb.append("Typed word: ").append(typedWord?.trim() ?: "").append('\n')
        sb.append("Suggested correction: ").append(suggestedCorrection?.trim() ?: "").append('\n')
        sb.append("Is the suggested correction appropriate in this context? Answer with yes or no.")
        return sb.toString()
    }

    /** The context line: prefix and suffix joined, whitespace collapsed. */
    fun context(prefix: String, suffix: String): String =
        (prefix + suffix).replace(Regex("\\s+"), " ").trim()
}