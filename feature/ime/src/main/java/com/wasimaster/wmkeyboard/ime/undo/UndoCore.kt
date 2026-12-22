package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

/**
 * The automatic undo glue (kleb issue 17's core, on WMKeyboard's undo-chain
 * machinery): every committed autocorrect swap is recorded; at a word boundary
 * the oldest pending swap is judged in the background by the model runtime —
 * with the field text as context, so the words after the correction count —
 * and on a "wrong" verdict the typed word is restored through the service's
 * revert primitive; on "right" the correction's field mark is cleared.
 *
 * Trigger contract: a boundary alone is not enough — at least one more
 * character (a word, or punctuation ending the sentence) must land after the
 * swapped word before it is judged, so the context actually post-dates the
 * swap. A swap that leaves the field before judgment (user edited it away) is
 * dropped without touching text.
 *
 * Retry contract: a verdict that lands on an un-verifiable span (the user
 * edited around the word in the meantime) does NOT consume the entry — it
 * retries at later boundaries up to a cap, then gives up with a log. The
 * mark is never orphaned silently.
 *
 * Threading: [onCorrectionCommitted], [onWordBoundary] and [probe] are
 * main-thread; evaluation runs on this class's own executor (the runtime's
 * [UndoModelRuntime.shouldUndo] blocks its caller while the worker infers);
 * the verdict hops back to main for the rewrite. The typing path never blocks.
 */
class UndoCore(
    private val runtimeFor: () -> UndoModelRuntime?,
    private val probe: (typed: String, corrected: String, before: String?) -> ProbeOutcome,
    private val revert: (typed: String, corrected: String, undo: Boolean, before: String?) -> Boolean,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    /** Non-model mark cleanup used while disabled: clears the correction
     *  mark only — no judgment, no typed-word restoration. Null: no cleanup. */
    private val clearMark: ((typed: String, corrected: String, before: String?) -> Boolean)? = null,
) {

    /** What the field says about a pending swap at a word boundary. */
    sealed interface ProbeOutcome {
        /** Nothing landed after the swapped word yet: judge later. */
        object Defer : ProbeOutcome

        /** The swapped word is gone from the field: nothing left to judge. */
        object Gone : ProbeOutcome

        /** The field is ready: judge with this window as context. [prefix] and
         *  [suffix] are the split the probe computed at the swap position when
         *  it knows it; null falls back to re-deriving the split from [text]. */
        data class Context(
            val text: String,
            val prefix: String? = null,
            val suffix: String? = null,
        ) : ProbeOutcome
    }

    companion object {
        private const val TAG = "kleb-undo"

        /** Matches the service's undo-chain depth: further back than this is
         *  no one's business. */
        private const val MAX_PENDING = 5

        /** How many boundaries a verdict gets to land its rewrite before the
         *  entry is given up on (the mark is then left, logged). */
        private const val MAX_RETRIES = 2

        /**
         * Cuts the judgment window around the swapped word at a position the
         * caller already knows, instead of re-searching a truncated tail for
         * the word. Well-formed case: the word sits inside the tail — cut the
         * tail exactly there. Truncated case: the word fell out of the tail —
         * split the budget around the word so the suffix survives.
         */
        fun splitAroundWord(window: String, at: Int, correctedLen: Int, budget: Int): Pair<String, String> {
            require(at in 0..window.length - correctedLen) { "swap position outside window" }
            val tailStart = window.length - budget.coerceAtMost(window.length)
            if (at >= tailStart) {
                val tail = window.substring(tailStart)
                val atTail = at - tailStart
                return tail.substring(0, atTail) to tail.substring(atTail + correctedLen)
            }
            val half = (budget - correctedLen) / 2
            val prefix = window.substring(0, at).takeLast(half)
            val suffix = window.substring(at + correctedLen).take(budget - correctedLen - half)
            return prefix to suffix
        }


    }

    private class Pending(val typed: String, val corrected: String, val before: String?) {
        var retries = 0
    }

    private val pending = ArrayDeque<Pending>()
    /** Swaps committed while disabled: held only for non-model mark cleanup
     *  at the next boundary, never for judgment, and discarded on re-enable. */
    private val offQueue = ArrayDeque<Pending>()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kleb-undo-core").apply { isDaemon = true }
    }

    @Volatile
    private var evaluating = false

    /** Effective model-undo state (autocorrect && model preference). */
    @Volatile
    var enabled: Boolean = true
        private set

    /** Bumped on every enable/disable transition: verdicts evaluated under
     *  an older generation are dropped before they touch the field. */
    private var generation = 0

    /**
     * Main thread. Turns model judgment on or off. Disabling clears the
     * pending queue (draining marks through the non-model [clearMark] path)
     * and invalidates any in-flight verdict; enabling starts with a clean
     * queue — off-period swaps are never judged after re-enable.
     */
    fun setEnabled(enabled: Boolean) {
        if (enabled == this.enabled) return
        this.enabled = enabled
        generation++
        if (!enabled) {
            val drained = pending.toList()
            pending.clear()
            offQueue.clear()
            if (clearMark != null) {
                for (p in drained) clearMark(p.typed, p.corrected, p.before)
            }
            UndoDebugLog.log(TAG, "model-undo disabled; pending cleared (${drained.size} drained)")
        } else {
            pending.clear()
            offQueue.clear()
            UndoDebugLog.log(TAG, "model-undo enabled; starting with a clean queue")
        }
    }

    /** Main thread. Records one committed autocorrect swap for later judgment.
     *  [before] is the field text in front of the word at commit time — the
     *  anchor both verdict paths rewrite against, independent of whether the
     *  undo chip's own gate recorded the swap. */
    fun onCorrectionCommitted(typed: String, corrected: String?, before: String?) {
        if (corrected == null || corrected.equals(typed, ignoreCase = true)) return
        if (!enabled) {
            offQueue.addLast(Pending(typed, corrected, before))
            while (offQueue.size > MAX_PENDING) offQueue.removeFirst()
            return
        }
        UndoDebugLog.log(TAG, "tracked: \"$typed\" -> \"$corrected\" before=[$before]")
        pending.addLast(Pending(typed, corrected, before))
        while (pending.size > MAX_PENDING) pending.removeFirst()
    }

    /** Main thread, at a word boundary (space or punctuation commit). */
    fun onWordBoundary() {
        if (!enabled) {
            // Non-model cleanup only: clear the oldest off-period mark, no
            // probe, no model call, no typed-word restoration.
            val p = offQueue.removeFirstOrNull() ?: return
            clearMark?.invoke(p.typed, p.corrected, p.before)
            return
        }
        if (evaluating) return
        val p = pending.firstOrNull() ?: return
        val rt = runtimeFor()
        if (rt == null || !rt.isReady) {
            UndoDebugLog.log(TAG, "boundary: pending=\"${p.typed}\" -> \"${p.corrected}\" " +
                "runtime ready=${rt?.isReady} present=${rt != null}")
            return
        }
        if (!rt.isReady) return
        when (val outcome = probe(p.typed, p.corrected, p.before)) {
            ProbeOutcome.Defer -> {
                UndoDebugLog.log(TAG, "probe defer: \"${p.typed}\" -> \"${p.corrected}\"")
                return // the next word (or punctuation) has not landed yet
            }
            ProbeOutcome.Gone -> {
                pending.removeFirst()
                UndoDebugLog.log(TAG, "swap left the field before judgment: \"${p.typed}\" / \"${p.corrected}\"")
            }
            is ProbeOutcome.Context -> {
                evaluating = true
                val gen = generation
                executor.execute {
                    if (!enabled || gen != generation) {
                        // Disabled (or re-enabled) while queued: no model call.
                        mainHandler.post { evaluating = false }
                        return@execute
                    }
                    // Judgment is in-situ: the window with each candidate
                    // embedded at its swap position, suffix included (the
                    // words behind the swap are what expose a wrong one).
                    // The probe's own split wins when it has one: re-deriving
                    // from a truncated tail latches a repeated occurrence or
                    // drops the word out of the window entirely.
                    val (prefix, suffix) =
                        if (outcome.prefix != null && outcome.suffix != null) {
                            outcome.prefix to outcome.suffix
                        } else {
                            splitWindow(outcome.text, p.corrected)
                        }
                    val undo = try {
                        rt.shouldUndo(p.typed, p.corrected, prefix, suffix)
                    } catch (e: Throwable) {
                        UndoDebugLog.log(TAG, "undo evaluation failed", Log.ERROR, e)
                        false
                    }
                    UndoDebugLog.log(TAG, "eval: \"${p.typed}\" -> \"${p.corrected}\" verdict=$undo pre=[$prefix] post=[$suffix]")
                    mainHandler.post {
                        evaluating = false
                        if (!enabled || gen != generation) return@post // late verdict after disable: discard
                        val idx = pending.indexOfFirst { it.typed == p.typed && it.corrected == p.corrected }
                        if (idx < 0) return@post // retired meanwhile: user got there first
                        if (revert(p.typed, p.corrected, undo, p.before)) {
                            pending.removeAt(idx)
                            UndoDebugLog.log(
                                TAG,
                                if (undo) "undo: restored \"${p.typed}\" over correction \"${p.corrected}\""
                                else "mark cleared: \"${p.corrected}\" stands",
                            )
                        } else {
                            p.retries++
                            if (p.retries >= MAX_RETRIES) {
                                pending.removeAt(idx)
                                UndoDebugLog.log(
                                    TAG,
                                    "rewrite not verifiable after $MAX_RETRIES attempts, mark left: " +
                                        "\"${p.typed}\" / \"${p.corrected}\"",
                                    Log.WARN,
                                )
                            } else {
                                UndoDebugLog.log(
                                    TAG,
                                    "rewrite not verifiable, retry at a later boundary: \"${p.typed}\" / \"${p.corrected}\"",
                                    Log.WARN,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** Splits the judgment window around the swapped word: the corrected text
     *  appears in it at the swap position; the last word-boundary-matched
     *  occurrence is taken as that position. */
    private fun splitWindow(window: String, corrected: String): Pair<String, String> {
        var idx = window.lastIndexOf(corrected)
        while (idx > 0 && !isWordBoundary(window, idx, corrected.length)) {
            idx = window.lastIndexOf(corrected, idx - 1)
        }
        if (idx < 0) return window to ""
        return window.substring(0, idx) to window.substring(idx + corrected.length)
    }

    private fun isWordBoundary(text: String, idx: Int, len: Int): Boolean {
        val leftWord = idx > 0 && text[idx - 1].isLetterOrDigit()
        val end = idx + len
        val rightWord = end < text.length && text[end].isLetterOrDigit()
        return !leftWord && !rightWord
    }

    /** Main thread. Drops everything pending (field change, sentence end). */
    fun clearPending() {
        pending.clear()
    }
}