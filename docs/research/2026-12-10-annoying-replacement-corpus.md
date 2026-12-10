# Ticket #3 research: building a (typed word, annoying replacement, context) corpus at scale

## Summary

- **The synthesis core is directly executable with HeliBoard-ecosystem assets**: the `aosp-dictionaries` wordlists carry per-word frequency + bigram context; I demonstrated on them that rare-valid/popular-replacement pairs at edit distance 1 exist in volume (147 pairs in en_CA, 133 in legacy en_US under stated thresholds) — these are exactly kleb's "annoying replacement" candidate pairs.
- **Context material**: same wordlists carry bigram (prev-word) stats; full sentences come from the corpora the ecosystem itself uses (Leipzig Wortschatz, news corpora per `scripts/examples.py`).
- **Typo-inversion side** (false-veto eval): real typo corpora exist — GitHub Typo Corpus (350k+ edits, 15+ langs), Mitton 1985 misspelling list (42k pairs), and reproducible corruption tooling (SAGE SBSC/Augmentex MIT; fdemelo French-news recipe MIT).
- **The README's cited paper (arXiv:2011.06642, Li/Liu/Huang EMNLP 2020 Findings) is a full synthesis recipe**: gold sentences (11B Word Benchmark) + natural misspelling lists + synthetic char noise + an 80/20 held-out misspelling-pattern split + F0.5 metric with explicit TP/FP/FN/TN definitions.
- **No public "autocorrect complaint" corpus found.** Closest evidence: Auto-Cucumber HCI user study (controlled failure rates 10/20/30%, frustration/NASA-TLX) — qualitative, not a dataset. HeliBoard has an `onRevertAutoCorrect` hook that could seed opt-in user telemetry.
- **Licensing caveats**: Leipzig's own terms are CC BY-NC while the dictionaries repo claims CC BY 4.0 for source lists; GitHub Typo Corpus inherits per-repo GitHub terms; the EMNLP 2020 repo bundling the Mitton/Belinkov lists has no license file. Adaptation-recipe decisions belong to ticket #10.
- Eval design evidence supports a two-set metric: catch-rate on valid-but-rare synthetic triples vs false-veto rate on real-typo corpora, with precision-weighted F0.5 as the prior-art metric shape.

## Findings

### 1. Raw material in the HeliBoard ecosystem (verified by cloning to /tmp/HeliBoard, 2026-12-10)

**Bundled dictionaries.** HeliBoard ships 18 default `.dict` files in `app/src/main/assets/dicts/` (main_en-US.dict 2.9 MB, main_de.dict 1.6 MB, main_ru, main_fr, main_es, …; listing via `ls`). `CONTRIBUTING.md` §Dictionaries states: "No new dictionaries will be added to this app. Please submit dictionaries and the wordlist to the dictionaries repository" → codeberg.org/Helium314/aosp-dictionaries.

**The aosp-dictionaries repo** (codeberg.org/Helium314/aosp-dictionaries; 1.7 GiB, 100% Python, per Codeberg page) contains:
- `dictionaries/*.dict` — compiled AOSP-format dictionaries; README table gives per-language word counts, "Next-Word Data" yes/no, and source license. Examples: English (US) legacy `main_en_us.dict` 160,715 words, next-word data yes; `main_en_US__experimental.dict` 279,960 words, next-word yes, "source lists under CC BY 4.0"; German `main_de.dict` 1,343,314 words, next-word yes.
- `wordlists/*.combined` — the editable wordlists (see format below), e.g. `main_en_CA__experimental.combined` 5.3 MB / 178,863 words (counted locally), `main_en_US.combined` 15.2 MB, `main_de.combined` 38 MB.
- `scripts/examples.py` — the build pipeline: Hunspell dictionaries via `spylls`/`phunspell` + sentence files (comments cite `wortschatz.uni-leipzig.de` and `eng_news_2020_100K-sentences.txt`) → wordlist with counts + bigrams → `dicttool_aosp.jar` (from remi0s/aosp-dictionary-tools, Apache-2.0 per GitHub API) compiles `.dict`.
- `.source` files record provenance: e.g. `main_en_CA__experimental.source`: "created using wordlist.py and wordlist_combined.py, using word lists available at https://wortschatz.uni-leipzig.de/en/download/ … license: source lists under CC BY 4.0".

**The `.combined` wordlist format** (read directly from `main_en_CA__experimental.combined`):
```
dictionary=main:en_ca,locale=en_CA,description=wordlist for en_CA,date=1743956402,version=18
 word=the,f=254
  bigram=same,f=1
  bigram=first,f=2
```
i.e. word + frequency `f` + per-word `bigram=<prev word>,f=<count-rank>` entries. This is both the vocabulary/frequency source and the context source for synthesis. Frequency is byte-compressed: en_CA f range 15–254 (median 26); legacy en_US f range 0–222 (median 47; 86,329 of 160,715 words at f≤50; 481,875 bigram entries — all counted locally).

**HeliBoard's own tooling mirrors this format.** `app/src/main/java/helium314/keyboard/latin/makedict/CombinedFormatUtils.java` defines tags `word`, `f`, `bigram`, `ngram`, `prev_word`, `historicalInfo` (timestamp:level:count), `possibly_offensive`, `not_a_word`; `NgramProperty.java` + `Ver4DictEncoder.java` (`addNgramEntry`, line ~85) compile bigram entries into n-gram data. Test resources include real examples: `app/src/test/resources/somelist.combined` (an en_CA experimental wordlist) and `history_export.combined` (user-history n-gram format: `ngram=thirds,f=247,historicalInfo=…` with `prev_word[0]=hello` lines).

**Where the replacement decision lives** (re-verified): `AutoCorrectionUtils.suggestionExceedsThreshold` (Java) — whitelist short-circuit, `isAppropriateForAutoCorrection` flag, normalized-score threshold, and the upstream TODO "when the normalized score of the first suggestion is nearly equals to the normalized score of the second suggestion, behave less aggressive"; native twin `app/src/main/jni/src/utils/autocorrection_threshold_utils.cpp` documents the score formula (Damerau-Levenshtein edit distance, `MAX_INITIAL_SCORE=255`, `TYPED_LETTER_MULTIPLIER=2`, `FULL_WORD_MULTIPLIER=2`). `SuggestedWordInfo.kt`: `KIND_TYPED=0`, `KIND_CORRECTION=1`, `KIND_WHITELIST=3`, `KIND_BLACKLIST=4`, `KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION=0x10000000`. `StatsUtils.onRevertAutoCorrect()` exists (line 45) — a revert/undo signal hook.

**Implication for corpus building**: the decision layer consumes (typed word, single suggestion, edit distance, frequency, n-gram context). A synthetic corpus that mirrors these exact input shapes (word + f + prev-word context from `.combined`; decision-relevant edit-distance neighbors) is native to the fork.

### 2. Synthesis methods for (valid rare word, popular replacement, context) triples

**(a) Frequency-ranked dictionary swaps — demonstrated directly.** Using `main_en_CA__experimental.combined` (178,863 words): 84,183 words with f≤20 and len≥6; of those, **147 have an edit-distance-1 (Damerau: substitution/insertion/deletion/transposition) neighbor with f≥150**. Examples found: `corning`(15)→`morning`(152), `tatter`(15)→`matter`(161), `bettor`(15)→`better`(170), `careen`(15)→`career`(156), `lefter`(15)→`letter`(154), `noshing`(15)→`nothing`(155), `committer`(15)→`committee`(160). Same experiment on legacy en_US (f≤50, len≥6, 81,001 rare words): **133 pairs**, e.g. `mounded`→`founded`, `tittle`→`title`, `carter`→`career`, `eversion`→`version`, `liming`→`living`, `tarried`→`married`, `worming`→`working`, `calved`→`called`, `dumber`→`number`. These are precisely GLOSSARY's "annoying replacement" candidates: valid-but-rare typed word → more popular replacement within the edit-distance neighborhood HeliBoard's own threshold logic considers. (All numbers from my local runs on the downloaded wordlists, 2026-12-10.)

**(b) Context sampling.** Two sources, both first-party to the ecosystem:
- Bigram stats inside `.combined` wordlists give (word, prev-word, count) — 481,875 bigram entries in legacy en_US alone.
- Sentence corpora: `scripts/examples.py` comments name Leipzig Wortschatz ("really useful source of sentences / fragments") and Wiktionary frequency lists; example_2 uses `eng_news_2020_100K-sentences.txt`. A worked end-to-end recipe exists outside the ecosystem: **fdemelo/spelling-correction-french-news** (HuggingFace, license MIT, verified via HF API): Leipzig French news sentences → word-level corruption (concatenation of word pairs, neighboring-letter swap, insertion, deletion, AZERTY-keyboard-neighbor replacement) → (corrupt, correct) pairs, with `scripts/get_data.py` + `scripts/generate_dataset.py` included. kleb needs the inversion (keep the rare word correct; sample contexts where its popular confusable appears), but the corpus-fetch + corruption scaffolding is demonstrated.

**(c) Typo-inversion / noise-model corpora** (for the complement side — real typos autocorrect should fix):
- **Li et al. 2020 (arXiv:2011.06642, "Context-aware Stand-alone Neural Spelling Correction", EMNLP 2020 Findings; code github.com/jacklxc/StandAloneSpellingCorrection, cloned)**: dataset = 11-Billion-Word-Benchmark gold sentences (Chelba et al. 2013), 50k-word vocabulary, OOV sentences deleted, split 17,971,548 train / 5,985 dev / 5,862 test sentences; words replaced with misspellings from a merged natural list (Mitton 1985 + Belinkov & Bisk 2017); per-sentence replacement count m = max(⌊αn⌋, 1), α ~ N(0, 0.2); **dev/test use only 80% of the misspelling list so test contains unseen misspelling patterns**; plus synthetic char-level noise (Belinkov & Bisk methods: swap, middle random, fully random, keyboard type) and a "random generate" method. Real-word misspellings ≈28% of dev/test misspellings.
- The repo bundles the raw lists: `dataset_creation/missp.dat.txt` (42,269 lines; Mitton 1985 `$correct`/`incorrect` pairs), `en.natural.txt` (13,551 words with natural misspellings, e.g. `millionaire millionare millionnaire milionaire…`), `en.key.txt` (26-line QWERTY adjacency map), `train_replacement.json` (word→misspelling lists).
- **SAGE** (github.com/ai-forever/sage, MIT badge in README, cloned): `SBSCCorruptor` — statistic-based spelling corruption that learns confusion matrices + position stats from a reference (source, correction) dataset and corrupts new text (`sage/spelling_corruption/sbsc/sbsc.py`); `WordAugCorruptor` (Augmentex) — word-level augmentation with `min_aug/max_aug/unit_prob`. Off-the-shelf, parameterized corruption tooling.
- **scRNN noise model** (Sakaguchi et al. 2017, arXiv:1608.02214, verified via ar5iv): jumble (internal transposition), delete, insert noise on Penn Treebank sentences; first/last chars preserved; words ≤3 chars and numbers excluded; model sees previous 2 words (BPTT β=3) — a concrete precedent for the context window size.

**(d) Real complaints corpora.** No standard public dataset found (searched HF API for "autocorrect", "typo", "text entry keyboard"; web searches). Options with evidence:
- **Auto-Cucumber** (Alharbi et al., SFU VVISE, pdf at vvise.iat.sfu.ca/user/data/papers/autocucumber.pdf, text extracted locally): mixed-methods user study; autocorrect failures induced at controlled rates (optimal, 10%, 20%, 30%); failure operationally defined as "an inputted word does not match the word in the presented text"; frustration measured via think-aloud + NASA-TLX. Not a corpus, but quantifies user impact per failure rate — useful for eval framing.
- **Opt-in user telemetry**: HeliBoard already tracks `StatsUtils.onRevertAutoCorrect()` (verified in source). The history-dictionary format (`history_export.combined`: ngram entries with prev-word context + `historicalInfo=timestamp:level:count`) shows how user-derived n-gram data is stored in this lineage. (The README marks pre-release conditioning on human-fixed corrections as out of MVP scope; noted here only as an at-scale source option.)
- Reddit/Twitter complaint scraping: no first-party dataset found; ToS/licensing of user content would need per-source review (not investigated further).

### 3. Existing public datasets (usable as-is or adapted)

| Dataset | What it gives | Language | License (verified) | Source |
|---|---|---|---|---|
| HeliBoard/aosp-dictionaries wordlists (`.combined`) | vocab + frequency + bigram context; build pipeline | ~100+ locales; en_US/en_CA/en_GB/de et al. | repo-level per-language table; experimental lists "source lists under CC BY 4.0" (Leipzig-sourced) | codeberg.org/Helium314/aosp-dictionaries (README, `.source` files) |
| GitHub Typo Corpus | 350k+ real typo edits w/ src→tgt text; `prob_typo`/`is_typo`/`ppl` for eng/cmn-hans/jpn; JSONL | 15+ languages | underlying commits follow their repos' terms; collection under GitHub AUP | github.com/mhagiwara/github-typo-corpus (README, cloned); paper arXiv:1911.12893 / LREC 2020 |
| Mitton 1985 misspelling list | 42,269 natural misspelling pairs (`$correct`/incorrect) | English | **no license file** in the bundling repo (jacklxc/StandAloneSpellingCorrection, GitHub API: license None); original host "Corpora of misspellings for download" (Mitton 1985) | bundled at dataset_creation/missp.dat.txt |
| Belinkov & Bisk noise lists/methods | 13,551-word natural misspelling list; synthetic noise methods (swap/middle-random/fully-random/keyboard) | English | paper arXiv:1711.02173 (ICLR 2018); no standalone code repo found (ybelinkov/syn-noise → 404) | bundled en.natural.txt / en.key.txt in the repo above |
| Shah & de Melo 2020 "Correcting the Autocorrect" | stats-based typo generation from small annotated set → injected into larger corpora; English detection/correction datasets; targets real-word ("atomic") errors needing context | English | LREC 2020 paper (aclanthology.org/2020.lrec-1.856); datasets not located as a public release | ACL Anthology abstract (fetched) |
| fdemelo/spelling-correction-french-news | Leipzig sentences → 5 corruption transforms → (corrupt, correct) pairs; generation scripts included | French | MIT (HF API) | huggingface.co/datasets/fdemelo/spelling-correction-french-news (README fetched) |
| SAGE (SBSC + Augmentex) | corruption tooling parameterized by reference-corpus error statistics | Russian-first, multi-lang | MIT (README badge) | github.com/ai-forever/sage (cloned) |
| simonko912/autocorrect-16M | synthetic misspellings (nearest-key, double-tap, missing char, 2-swap, numbers, random insert) over 100k words; ~2.4 GB | English | Apache-2.0 (HF API); very low adoption (32 downloads) | huggingface.co/datasets/simonko912/autocorrect-16M |
| BEA-2019 GEC (W&I+LOCNESS) | annotated learner/native English errors (grammar-leaning) | English | HF card license "other" (bea2019st/wi_locness) | aclanthology.org/W19-4406 |
| ERRANT | toolkit to auto-extract/classify errors from parallel original/corrected sentences | English (+extensions) | MIT (GitHub API) | github.com/chrisjbryant/errant |

Not found / not verifiable: a dedicated "autocorrect complaint" corpus; MASIV Finnish (searches returned nothing confirmable); "NoSpending" UGN dataset (search returned nothing relevant).

### 4. Eval-set design — evidence for an operational definition and metrics

- **Operational definition candidates** (all grounded in verified sources):
  1. GLOSSARY/README framing: typed word valid-but-rare, replaced by a more popular word against user will → measurable proxies: typed word ∈ dictionary (wordlist), f(typed) ≪ f(replacement) (`.combined` f values), replacement = the single suggestion HeliBoard would commit (`commitCurrentAutoCorrection` path), context confirms typed word.
  2. Auto-Cucumber's mechanical definition: autocorrect "failure" = inputted word ≠ presented text (their induced-failure criterion) — too broad for kleb (includes real typos), but shows the decision boundary is exactly "was the replacement wanted".
  3. Shah & de Melo's "atomic typo"/real-word error framing: misspelled word that is a valid dictionary word used in wrong context — kleb's case is the mirror image (valid word used *correctly*), which is why context is the discriminating signal.
- **Two-set metric structure** (prior art): Li et al. 2020 define TP/FP/FN/TN explicitly (Table 3: TP = noisy input ≠ ground truth AND prediction = ground truth, etc.) and use **F0.5** (precision-weighted) plus accuracy, with separate real-word vs non-word reporting (Table 2). Mapping to kleb: catch-rate = veto recall on the valid-but-rare set; false-veto rate = veto precision error on the real-typo set where autocorrect's replacement is correct. The 80/20 misspelling-list split (train/dev known patterns, test unseen patterns) is a direct precedent for holding out word-pairs or noise types so the eval doesn't measure memorization.
- **What public data supports each side**: catch-rate side — synthetic triples from §2(a)/(b) (wordlist pairs + sentence contexts); labels are constructive (typed word is correct by construction; human spot-check optional). False-veto side — GitHub Typo Corpus (real src→tgt edits), Mitton/Belinkov lists, scRNN-style synthetic typos on clean sentences (PTB precedent), where the gold correction is known and the veto must NOT fire.
- **User-impact calibration**: Auto-Cucumber's 10/20/30% induced-failure conditions give a precedent for reporting false-veto rate as a user-cost axis rather than an afterthought.

### 5. Prior work on eval data for correction/veto decisions

- **arXiv:2011.06642 (the README's reference)** — full method captured in §2(c); its dataset-creation scripts are in the cloned repo (`dataset_creation/dataset_train.py`, `dataset_train_random.py`, `ERNIEmisspellingDataset.py`, etc.).
- **Sakaguchi et al. 2017 (scRNN, arXiv:1608.02214)** — synthetic noise (jumble/delete/insert) on PTB; error analysis shows context disambiguates anagrams (there/three, form/from) — evidence that context is the load-bearing signal, supporting kleb's context-window input.
- **Shah & de Melo 2020 (LREC)** — statistics-driven typo injection producing context-requiring real-word errors; the closest published work to "generate hard correction-decision eval data".
- **Whitelaw et al. 2009** ("Using the web for language independent spellchecking and autocorrection", EMNLP) and **Cucerzan & Brill 2004** (query-log-based correction), **Gao et al. 2010** (large-scale query spelling ranker) — cited within Li et al. 2020's related work; the query-log line is the historical "what did the user actually mean" data source.
- **Gap**: no paper found that evaluates a *veto-the-replacement* decision per se (searches for selective/abstain correction returned only pedagogy content). The correction literature evaluates correction quality; the veto decision's eval shape appears to be kleb-open territory.

## Evidence quality & caveats

- **High confidence (primary, directly inspected)**: all HeliBoard source claims (clone at /tmp/HeliBoard); `.combined` format and the pair-enumeration experiments (my own runs on downloaded wordlists); GitHub Typo Corpus README/format (clone); SAGE code (clone); fdemelo dataset card + scripts (HF raw); HF dataset licenses (HF API); Leipzig terms (official usage page); repo licenses (GitHub API).
- **Medium confidence**: Li et al. 2020 dataset details (read from arXiv HTML v1; code repo confirmed but I did not execute their pipeline); Shah & de Melo 2020 (abstract only — PDF text extraction failed twice; dataset release not located); Auto-Cucumber (PDF text extracted; methodology read from paper body, not independently reproduced).
- **Licensing flags for ticket #10**: (1) Leipzig's own terms are CC BY-NC ("free of charge for private and scientific use… commercial use… prohibited without written consent", wortschatz.uni-leipzig.de/en/usage) while aosp-dictionaries `.source` files claim CC BY 4.0 for the source lists — the discrepancy needs resolution before redistributing derived corpora. (2) jacklxc/StandAloneSpellingCorrection (bundling Mitton + Belinkov-Bisk lists) has **no license file**. (3) GitHub Typo Corpus inherits per-repository GitHub terms. (4) HeliBoard bundled `.dict` files: CC-BY-SA license file in repo covers the icon only (README §License); per-dictionary source licenses are in the aosp-dictionaries README table.
- **Frequency-scale caveat**: `f` values are byte-compressed (observed ranges 0–222 and 15–254), rank-like rather than true corpus counts; "rare"/"popular" thresholds are relative to the list's distribution. My pair counts (147/133) are threshold-sensitive demos of feasibility, not a finalized pair set.
- **Negative results are search-based**: "no public autocorrect-complaint corpus" and "no veto-decision eval paper" are absences of evidence from HF API + web searches, not proof.

## Open questions

1. Leipzig CC BY-NC vs the repo's CC BY 4.0 claim — which governs derived corpora kleb would publish? (Ticket #10 territory, but it gates the context-source choice.)
2. Should the corpus target the *bundled* HeliBoard dictionaries' decision behavior (assets/dicts) or the aosp-dictionaries experimental lists, or both? They differ in size, frequency scale, and n-gram coverage.
3. Context window: scRNN precedent (2 previous words) vs HeliBoard's `ngramContext`/`prevWordsContext` plumbing — what window does the veto model actually need, and does that change corpus sampling?
4. How to validate the constructive labels on the catch-rate side (typed word correct by construction) — human spot-check sample size, or an LM-based validity check?
5. Whether opt-in revert telemetry (`onRevertAutoCorrect`) is worth designing for now as a future real-complaint source, given it's explicitly out of MVP scope.
6. German coverage: Drew's devices/locales — `main_de.combined` (38 MB, 1.34M words, next-word data) exists in the ecosystem; same pipeline applies, but pair-enumeration feasibility for German (compounds) is untested.
