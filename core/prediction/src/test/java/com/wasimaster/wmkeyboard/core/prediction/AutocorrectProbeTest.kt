package com.wasimaster.wmkeyboard.core.prediction

/*
    SPDX-License-Identifier: MIT
*/

import com.wasimaster.wmkeyboard.core.transliteration.PhoneticIndex
import java.io.File

/**
 * Offline autocorrect probe (kleb issue 17 gate): runs candidate typed words
 * through the real [SuggestionEngine] correction decision with the bundled
 * seed bigrams and no downloaded dictionary — the same shape the device runs
 * with an empty shipped list — and records what the engine would actually
 * replace the word with.
 *
 * Candidate list and output path come from system properties
 * (kleb.probe.candidates / kleb.probe.out) so no probe data ever lives in the
 * repository. Each candidate line is `word<TAB>previousWord`. A line whose
 * engine decision is null is recorded as NONE.
 */
class AutocorrectProbeTest {

    @org.junit.Test
    fun probe() {
        // The build forwards empty strings for the probe properties; a bare
        // run must skip, not read a blank path.
        val candidates = System.getProperty("kleb.probe.candidates")?.takeIf { it.isNotBlank() } ?: return
        val outPath = System.getProperty("kleb.probe.out")?.takeIf { it.isNotBlank() } ?: return
        val tapMode = System.getProperty("kleb.probe.tapmode") ?: ""
        if (tapMode.isNotBlank()) {
            runTapMode(candidates, outPath)
            return
        }
        val membershipPaths = System.getProperty("kleb.probe.membership") ?: ""
        if (membershipPaths.isNotBlank()) {
            val tries = membershipPaths.split(",").map { MappedTrie.open(File(it)) }
            val sb = StringBuilder()
            for (line in File(candidates).readLines()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val word = line.split("\t")[0]
                val flags = tries.map { t -> if (t != null && t.contains(word)) "1" else "0" }
                sb.append(word).append('\t').append(flags.joinToString("")).append('\n')
            }
            File(outPath).writeText(sb.toString())
            return
        }
        val assets = File("../../app/src/main/assets")
        val seed = SeedBigrams.load(File(assets, "dictionaries/en_bigrams.txt").inputStream())
        val dictPath = System.getProperty("kleb.probe.dict") ?: ""
        val dictionary: WordSource = if (dictPath.isNotBlank()) {
            MappedTrie.open(File(dictPath)) ?: PackedTrie.EMPTY
        } else {
            PackedTrie.EMPTY
        }
        val lexiconPath = System.getProperty("kleb.probe.lexicon") ?: ""
        val engine = SuggestionEngine(
            dictionary = dictionary,
            bengaliIndex = PhoneticIndex.EMPTY,
            userLexicon = UserLexicon(if (lexiconPath.isNotBlank()) File(lexiconPath) else null),
            spellings = SpellingMap.EMPTY,
            seedBigrams = seed,
            mixConfidence = LanguageMixConfidence(),
        )
        val ngramsPath = System.getProperty("kleb.probe.ngrams") ?: ""
        if (ngramsPath.isNotBlank()) {
            val pack = MappedNgramPack.open(File(ngramsPath))
            if (pack != null) engine.ngramPack = NgramPack.of(listOf(pack))
        }
        val lines = StringBuilder()
        for (line in File(candidates).readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.split("\t")
            val word = parts[0]
            val previous = parts.getOrNull(1)
            val decision = engine.decideCorrection(
                word = word,
                touch = null,
                timingMultiplier = 1.0,
                previousWord = previous,
                keys = null,
                fastTyping = false,
                ownCapital = false,
            )
            lines.append(word).append('\t').append(decision.apply ?: "NONE")
                .append('\t').append(decision.offer ?: "NONE").append('\n')
        }
        File(outPath).writeText(lines.toString())
    }

    private fun runTapMode(candidates: String, outPath: String) {
        val assets = File("../../app/src/main/assets")
        val seed = SeedBigrams.load(File(assets, "dictionaries/en_bigrams.txt").inputStream())
        val dictPath = System.getProperty("kleb.probe.dict") ?: ""
        val dictionary: WordSource = if (dictPath.isNotBlank()) {
            MappedTrie.open(File(dictPath)) ?: PackedTrie.EMPTY
        } else {
            PackedTrie.EMPTY
        }
        val lexiconPath = System.getProperty("kleb.probe.lexicon") ?: ""
        val engine = SuggestionEngine(
            dictionary = dictionary,
            bengaliIndex = PhoneticIndex.EMPTY,
            userLexicon = UserLexicon(if (lexiconPath.isNotBlank()) File(lexiconPath) else null),
            spellings = SpellingMap.EMPTY,
            seedBigrams = seed,
            mixConfidence = LanguageMixConfidence(),
        )
        val ngramsPath = System.getProperty("kleb.probe.ngrams") ?: ""
        if (ngramsPath.isNotBlank()) {
            val pack = MappedNgramPack.open(File(ngramsPath))
            if (pack != null) engine.ngramPack = NgramPack.of(listOf(pack))
        }
        // Idealized staggered QWERTY in key-width units: rows offset 0 / 0.5 / 1.0,
        // pitch 1.0. The engine only needs one consistent center/tap space; the
        // rendered view's exact centers come from the same row geometry.
        // kleb.probe.geom="pitch,stagHome,stagBottom" overrides for sensitivity checks.
        val geomProp = System.getProperty("kleb.probe.geom") ?: ""
        val geom = (if (geomProp.isBlank()) "1.0,0.5,1.0" else geomProp).split(",").map { it.toFloat() }
        val pitch = geom[0]
        val rows: List<Pair<String, Float>> =
            listOf("qwertyuiop" to 0.0f, "asdfghjkl" to geom[1], "zxcvbnm" to geom[2])
        val centers = LinkedHashMap<Char, TouchPoint>()
        rows.forEachIndexed { r, pair ->
            pair.first.forEachIndexed { c, ch ->
                centers[ch] = TouchPoint(pair.second + c + 0.5f, (r * pitch + 0.5f))
            }
        }
        engine.touchModel = KeyTouchModel(centers.toMap(), sigma = KeyTouchModel.SIGMA)
        val sb = StringBuilder()
        var idx = 0L
        for (line in File(candidates).readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.split("\t")
            val word = parts[0]
            val previous = parts.getOrNull(1)
            val rnd = java.util.Random(1000 + idx)
            idx++
            val taps = ArrayList<TouchPoint?>()
            for (ch in word) {
                val c = centers[ch] ?: continue
                taps.add(TouchPoint(c.x + rnd.nextGaussian(0.0, 0.15).toFloat(),
                    c.y + rnd.nextGaussian(0.0, 0.15).toFloat()))
            }
            val decision = engine.decideCorrection(
                word = word,
                touch = taps,
                timingMultiplier = 1.0,
                previousWord = previous,
                keys = null,
                fastTyping = false,
                ownCapital = false,
            )
            sb.append(word).append('\t').append(decision.apply ?: "NONE")
                .append('\t').append(decision.offer ?: "NONE").append('\n')
        }
        File(outPath).writeText(sb.toString())
    }
}