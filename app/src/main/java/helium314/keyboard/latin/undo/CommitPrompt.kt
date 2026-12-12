package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

/**
 * The prompt template for one undo decision (issue 16), lifted from the
 * wayfinder prototype's liftable prompt builder (branch prototype/op11-latency,
 * validated on the OnePlus 11 under issue 8). The decision is always typed word
 * vs the single suggested correction, with the surrounding context — the undo
 * layer's whole job (GLOSSARY.md). The two answer candidates ("yes"/"no") must
 * each tokenize to a single token; the native runtime enforces that contract.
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
}