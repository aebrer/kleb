# kleb

**kleb** — from German *kleben*, "to stick": a keyboard that sticks to your words. The name is also
an homage to Dreb, the open coding agent co-developing this project.

An Android keyboard fork with one added layer: a **System 1 decision model** that sits on top of
autocorrect. After autocorrect swaps a word, it scans the surrounding context and decides whether
the swap was right — the goal is to undo autocorrect replacing completely valid, correctly typed
words with annoying wrong ones (its false positives).

**Origin:** captured as a voice note on 2026-12-09, recorded and corrected the same day. Drew's
framing is explicitly a "System 1 model" / decision-model type — not a system-local model. Drew's
assessment is that this does not already exist (see Prior art below for what the search turned up).

**Status:** fork-base pivot decided 2026-12-12 (Drew, final): **WMKeyboard** (MIT) replaces HeliBoard
as the fork base; the re-base is ticketed and not yet landed. The HeliBoard vendor stays in-tree
until the re-base lands; kleb's own layer — the undo runtime, the native inference wiring, and the
weights pipeline (issue 16, validated on-device) — is base-independent and carries over. Provenance:
VENDORS.md. Research record below predates the fork decision and is kept as history; the one
exception is the 2026-12-12 prior-art verification of WMKeyboard's own autocorrect stack, recorded
in place under Prior art.

## The idea, precisely

Normal autocorrect pipeline: typed word → candidate suggestions → a replacement is committed
(silently, with a visual flash) when the user hits a separator. The replacement decision is made
from score thresholds and dictionary statistics alone.

The added layer changes exactly one thing: **after autocorrect swaps a typed word for a suggested
correction, a decision model judges whether that swap was right — typed word vs the single
correction, with the surrounding context — and if the swap was wrong, kleb undoes it, restoring the
typed word.** It is an undo layer on top of the suggestion engine, not a replacement of it:
autocorrect keeps doing its job for real typos, and kleb cleans up the false positives. The
judgment runs in the background after the swap, not on the keystroke path, so typing never waits
on the model.

Why "System 1": fast, cheap, one decision per word boundary, in the intuitive-judgment sense —
not a slow deliberative pass. It runs after the word is committed, as context arrives — off the typing critical
path — so the user can type fast and check at the end.

**The core issue, precisely (Drew, 2026-12-10):** sometimes a *valid but rare* word gets typed —
rare precisely because the typist knows it — and autocorrect replaces it against their will with a
more popular word they didn't want. Not okay. The context clues around the word likely give enough
information for a System 1 model to know the user *already* typed the correct word. The decision is
always **user-typed word vs the single suggested correction** — that is the layer's whole job.

## Model distribution (Drew, 2026-12-09)

Simple UX out of the box: the app ships with **default weights** and works with zero configuration.
We control the prompt; the only thing a power user changes is the **model**, and substitution
happens in code — the interface is kept easy to swap, so people who want a different model build
their own fork rather than use an in-app picker (Drew, 2026-12-10). This future-proofs the project
(better models, community fine-tunes, language coverage) without ongoing effort on our part.

## Target devices (Drew, 2026-12-09)

| Device | SoC / RAM / OS | Notes |
|---|---|---|
| **Motorola Razr 2025** | Variant unspecified — base Razr 2025: Dimensity 7400X, 8 GB, Android 15 · Razr+ 2025: SD 8s Gen 3, 12 GB · Razr Ultra 2025: SD 8 Elite, 16 GB | Foldable; UI must handle cover display + inner display. The base model is the weakest SoC of the set if that's the one meant. |
| **Unihertz Titan 2 Elite Pro** | Dimensity 8400 (2.1–3.25 GHz), 12 GB LPDDR5, 512 GB, Android 16 | **Physical QWERTY keyboard**, 4.03″ AMOLED 1080×1200 120 Hz. Pre-order $579.99, ships December 2026. Hardware-key input path needs investigation (see Open questions). |
| **OnePlus 11** | Snapdragon 8 Gen 2, 8/12/16 GB LPDDR5X, ships Android 13 (2023) | Oldest device; check current OxygenOS version on the unit. Solid NPU for on-device inference. |

Implications so far:

- All three are modern Android with capable CPUs; a tiny quantized decision model is feasible on
  all of them via CPU (llama.cpp-class runtime) without needing NPU acceleration.
- The weakest link is the Razr **if** it's the base Dimensity 7400X model — model sizing should be
  set by that device unless Drew means the Plus/Ultra.
- The Titan is a physical-keyboard device: the undo layer must hook whichever path actually
  processes hardware-key text input there (Unihertz's own keyboard software vs the active soft
  IME), or the Titan only benefits when the soft keyboard is in use. Needs verification on-device.

## Distribution and licensing intent (Drew, 2026-12-09, revised same day)

Drew's stance: the project will eventually be open source anyway — that's his belief — and the
priority is contributing meaningfully to society rather than making money. Fully free and open
source is "totally fine." A pro version that is effectively a donation is possible, licenses
permitting. Charging was only ever on the table insofar as licenses allow it.

What the licenses actually permit:

- **Both GPL-3.0 and Apache-2.0 explicitly allow charging** for copies (GPLv3 §10; Apache imposes
  no such restriction). A donation-backed model is license-compatible with every viable base here.
- **FUTO Source First remains ruled out**: modification and sharing of FUTO code is limited to
  non-commercial purposes, so anything paid forked from FUTO Keyboard would violate the license
  absent a separate agreement with FUTO.
- **GPL-3.0 base (HeliBoard/OpenBoard lineage)**: distributing modified versions obliges
  publishing the fork's source under GPLv3. With open source as the default belief, that
  obligation aligns with intent instead of constraining it — this makes HeliBoard the leading
  candidate. The System-1 model weights should still be kept as a separately licensed/pluggable
  component so the fork obligation doesn't automatically reach the model (open weights are also
  an option — Drew's call).
- **Apache-2.0 bases (FlorisBoard, AnySoftKeyboard, AOSP LatinIME)**: permissive fallback; a
  closed derivative would be allowed, but there is now little reason to want that.
- Distribution: Google Play supports paid apps/donation tiers, but input-method apps face Play
  review and privacy declarations covering typed-content handling — verify current Play policy
  before launch. F-Droid is free-only and a poor fit for a donation tier.

## Default-weights licensing (issue 12 grill, 2026-12-11)

Decided with Drew in the issue-12 grill; evidence and the full thread live there.

- **Code: GPL-3.0.** kleb is a HeliBoard derivative (VENDORS.md); the repo LICENSE stays
  GPL-3.0.
- **Default weights: Apache-2.0.** Qwen3-0.6B (© Qwen Team / Alibaba Group) is Apache-2.0 —
  verified on Hugging Face (`license:apache-2.0`, ungated, standard 201-line LICENSE text).
  The shipped artifact is a quantized derivative: `Qwen3-0.6B-Q4_K_M.gguf` (378 MB) from
  **unsloth** (`unsloth/Qwen3-0.6B-GGUF` — Apache-2.0 tag pointing at Qwen's LICENSE, no
  extra terms; the community-default recommended quantizer and the most-downloaded Q4_K_M
  source for this model). Attribution package: top-level `NOTICE` + the Apache-2.0 text,
  shipped with the weights in every channel.
- **Separation.** The weights are runtime data files the keyboard loads, not linked code —
  mere aggregation with the GPL-3.0 codebase, so the fork obligation does not reach the
  model. The model is a code-level swappable unit (issues 7/9): substitution means
  building your own fork, no in-app picker.
- **Derivative-weights policy.** Every weights artifact kleb produces (e.g. a future
  fine-tune, issue 19) ships under the base model's license with attribution; kleb never
  relicenses weights.
- **Pinned source.** `unsloth/Qwen3-0.6B-GGUF` revision
  `50968a4468ef4233ed78cd7c3de230dd1d61a56b`, file `Qwen3-0.6B-Q4_K_M.gguf`,
  SHA-256 `ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a`
  (396,705,472 bytes). Builds fetch from Hugging Face and fail loudly if the hash does
  not verify. Fallback mirror: the same file + attribution package attached to the
  GitHub release tagged `weights-qwen3-0.6b-v1`.
- **Validation.** This exact file is what the OnePlus 11 prototype measured (issue 8:
  Q4 median 410 ms/commit — the number issue 7's model choice rests on).

## Fork base candidates

Compared 2026-12-09. Licenses verified via GitHub API on that date.

| Candidate | License | Language | Status | Notes |
|---|---|---|---|---|
| **AOSP LatinIME** (`packages/inputmethods/LatinIME`) | Apache-2.0 | Java + C++ | Frozen-ish; last meaningful commits ~2 years old (Android 15/V era) | The original. Building out-of-tree is known-painful (native libs, dictionary host tools). Everything below is descended from it. |
| **HeliBoard** | GPL-3.0 | Kotlin | Actively maintained (4.2 Oct 2026, 4.3-beta Nov 2026; ~6.8k stars) | Fork of OpenBoard ← AOSP LatinIME. Closest living relative of the actual AOSP keyboard; package structure mirrors `com.android.inputmethod.latin`. No INTERNET permission by design (100% offline). Dictionary suggestions + n-gram next-word. Native C++ suggest core under `app/src/main/jni/`. |
| **FlorisBoard** | Apache-2.0 | Kotlin | Beta, active (~8.8k stars) | Modern, well-documented codebase, extension system, clean architecture docs. Weaker suggestion/NLP heritage than the LatinIME line. |
| **FUTO Keyboard** | FUTO Source First 1.1 (**not** OSI open source) | C++ core + Kotlin UI | Active; main dev on FUTO's GitLab, GitHub is a mirror | Fork of LatinIME, heavily modernized (Compose UI, on-device transformer LM via llama.cpp/GGML, voice input). License allows personal/non-commercial modification — fine for Drew — but modification rights on past releases have raised concerns upstream (futo-org/android-keyboard#2423). |
| **AnySoftKeyboard** | Apache-2.0 | Java | Active (~3.4k stars) | Older architecture, multi-language focus. |

Leaning so far: **HeliBoard** — closest to the note's "maybe even the AOSP/open-source Android
keyboard," straight AOSP-lineage decision code, and with open source as the default intent its
GPLv3 share-alike obligation is aligned rather than a constraint. **FlorisBoard** remains the
Apache-2.0 fallback (closed derivative allowed if ever needed; cleaner docs). FUTO is the most
capable but ruled out by its license. Raw AOSP LatinIME is license-cleanest but frozen. Final
pick is Drew's.

**Revision 2026-12-12 (Drew, final):** the pick is overturned. kleb forks **WMKeyboard**
(`wasi-master/wmkeyboard`, MIT, pinned `8fec630`) instead — Drew's assessment after live use: the
HeliBoard autocorrect engine is unacceptable in practice, and WMKeyboard's conservative,
personalizing autocorrect posture ("autocorrect you can argue with") is the better foundation to
build the undo layer on. The comparison table above is kept as the original record; it never
evaluated WMKeyboard (created 2026-08-10). Re-base ticketed separately; the license consequence
(MIT base frees kleb from GPL-3.0-by-derivative) is part of that ticket, not decided here.

## Where the replacement decision lives (verified in HeliBoard source, 2026-12-09)

Cloned `HeliBorg/HeliBoard` and traced the commit path. In the AOSP lineage this is a small,
well-contained seam:

- `helium314.keyboard.latin.inputlogic.InputLogic#commitCurrentAutoCorrection` — the exact point
  where a composed word is committed: if `mWordComposer.getAutoCorrectionOrNull()` is non-null,
  the suggestion replaces the typed word. **This is where kleb observes each swap and tracks the
  typed word vs the correction for a later undo.** (Undoing reverts text *after* this point —
  whether an Android IME can reliably do that, several words later, is an open feasibility
  question, not settled by this trace.)
- `helium314.keyboard.latin.utils.AutoCorrectionUtils#suggestionExceedsThreshold` — the current
  decision logic (normalized-score threshold, `isAppropriateForAutoCorrection` flag, whitelist).
  Contains a telling TODO from upstream: *"when the normalized score of the first suggestion is
  nearly equals to the normalized score of the second suggestion, behave less aggressive."* The
  maintainers already know the threshold-only decision is too blunt.
- `SuggestedWordInfo` — suggestion kinds/flags (`KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION`,
  `KIND_WHITELIST`).
- **Context is already in the pipeline**: `ngramContext` flows through the suggestion queries and
  `prevWordsContext` is passed to stats at commit time. A context-scanning decision model would not
  need new plumbing to see the sentence around the word.
- The threshold utils have a native C++ twin (`jni/src/utils/autocorrection_threshold_utils`), so
  a hot-path change could live native or JVM-side depending on latency needs.

The same seam exists in raw AOSP LatinIME and FUTO (FUTO wraps it in a
`LanguageModelFacilitator` dual-path merge of dictionary + transformer predictions).

## Prior art — does this exist?

Searched 2026-12-09. **No product found that does exactly this** (a context-scanning decision
model that undoes autocorrect's unwanted replacements after the fact), consistent with Drew's
assessment. Caveat: absence of evidence in a search, not proof of absence. Closest known things:

- **Gboard**: undo-autocorrect-on-backspace — reactive recovery after the fact, but
  *user-triggered* (you press backspace), not a decision model. kleb's undo is *automatic*: the
  model judges the swap wrong and reverts it unasked. Different agency, similar timing. Also
  "smart completion" — not this.
- **FUTO Keyboard**: on-device transformer LM used to make autocorrect *smarter* (generation-side
  quality), not to undo unwanted replacements (decision-side). Not this, though it is the best proof that
  on-device NN inference in a keyboard is practical.
- **Academic**: context-aware neural spelling correction (e.g., EMNLP 2020 Findings,
  arXiv:2011.06642) corrects typos in documents using context — different problem shape: they
  fix misspellings; Drew's layer undoes autocorrect's unwanted replacement of a correctly typed word.
- **Existing mitigations users resort to**: personal dictionaries, whitelists, disabling
  autocorrect, long-press-to-keep-typed-word. All manual, none automatic.

**Revision 2026-12-12 — WMKeyboard verified in source (the new fork base).** The search above never
evaluated WMKeyboard (created 2026-08-10; the pivot came after). Read against the vendored tree
(`8fec630`; FEATURES.md autocorrect section + code), it already carries a substantial **reactive**
stack against exactly the annoying-replacement phenomenon — much of it on by default:

- **Learned pre-commit gate** (`core/prediction/.../Confidence.kt`; on by default, the margin rule
  is the fallback when off): a 27-feature MLP fitted offline by `tools/wmlm/train_confidence.py`.
  Its features include the context model's view of the *typed word itself* — ln P(typed spelling |
  context), its rank, its piece-split logprob, next-word entropy — beside the candidates'. The
  training rows include "words held out of the list typed right, which is what a false correction
  looks like": the annoying-replacement shape is in the training data.
- **Hard exclusions**: never rewrites anything known (any list), contact/app names, under 3
  characters, all-caps, words with digits, blacklisted targets.
- **Undo chip** (on by default): after a rewrite the typed word is offered back on the strip, gated
  on how obvious the correction was (50% bar ships); a tap is a full rejection — the pair is
  retired, the typed word noted towards the lexicon.
- **Revert-on-backspace + revert memory**: backspace restores the typed word (counts double towards
  learning, the pair blocked on the spot); a second persisted revert blocks the pair outright;
  retired pairs return on probation after 40 quiet saves. Autocorrect remembers its own mistakes.
- **Learns from user fixes**: taught pairs ("fixed twice, autocorrect makes the fix for you"),
  per-layout slip habits, wrong corrections graded as rejected, and an editable learned-corrections
  screen that already lists undone corrections.
- **Adaptive confidence** (on by default): the gate scales with the measured fired/reverted ratio,
  targeting a 3% revert rate; typing-rhythm gating (strength 0 by default) scales it by inter-key
  gaps.

What WMKeyboard does **not** have — kleb's remaining delta, each verified absent in source:

1. **Automatic undo.** Every recovery path is user-initiated: chip tap, backspace, hand-edit. The
   glide checkup docs state the posture flatly — "Nothing reverts on its own." The first wrong
   correction still lands, and the user must notice and act.
2. **Post-hoc judgment.** The gate runs before commit. kleb waits until words land *after* the
   swapped word, so the suffix — what exposes a wrong correction — participates in the verdict.
   WMKeyboard has no machinery to revisit a committed swap.
3. **Semantic judgment for words no list knows.** The gate's OOV defense is statistical: an
   unlisted typed word can still be scored by spelling pieces, but that is spelling plausibility,
   not meaning. A valid-but-rare word — jargon, a name, domain vocabulary — that no list, n-gram,
   or piece decomposition really covers is where the gate is weakest, and where an LLM likelihood
   comparison can still judge.

**Verdict.** "Does exactly this" is unchanged — no automatic, post-hoc, context-judged undo found —
but the proposition is **narrower** than the 2026-12-09 record implied: WMKeyboard's reactive stack
absorbs much of the repeat-annoyance surface, and its gate is already trained on the
false-correction shape. kleb's residual value is the first occurrence, words no list knows,
zero-user-action recovery, and suffix context. Two consequences to hold onto: (a) WMKeyboard's
pair-memory and learned-corrections stores give kleb's automatic verdicts somewhere to compound —
an automatic undo can feed the same rejection/teaching machinery the user-initiated ones already
feed; (b) the deliberate tension: WMKeyboard's posture is "autocorrect you can argue with" (user
agency), while an automatic rewrite of committed text is the aggressive opposite — a misfiring
auto-undo replaces the user's text with a word they did not type, a worse failure mode than
leaving a wrong correction. That risk is now the main thing between kleb and redundancy.

## On-device inference options (the "how" is open)

The decision model does not have to be an LLM. Options, rough order of fit:

1. **Tiny classifier** (few-M params, quantized): input = typed word + replacement + context
   window, output = appropriate / not. Fastest, smallest, easiest to train on synthetic
   "annoying replacement" data. Fits the System 1 framing best.
2. **Small LM scoring** (distilled/bert-like or a tiny GGUF via llama.cpp): score
   (context + typed word) vs (context + replacement). FUTO already ships llama.cpp/GGML inside a
   keyboard, so the pattern is proven on-device.
3. **MediaPipe LLM Inference / Google AI Edge** (Gemma 3n class): heavier, NPU-accelerated,
   probably overkill for a binary decision per word boundary.
4. **Home server via Tailscale** (Drew's existing pattern): possible but conflicts with the
   offline-first design of every candidate fork (HeliBoard has no INTERNET permission at all) and
   adds a network dependency + latency to every word commit. Probably wrong for this project.

The settled pluggable design (default weights + user substitution) favors a runtime with a simple
importable model format — the GGUF/llama.cpp route FUTO already uses ("import from file") is a
natural fit, since a .gguf file is a self-contained swap-in unit.

Training data angle: the annoyance case is well-defined — pairs of (correctly typed word,
annoying replacement, context) can be synthesized at scale from dictionaries + n-gram stats, plus
real complaints corpora. Worth its own research pass later.

## Open questions

- **Which Razr 2025 variant?** Base (Dimensity 7400X) vs Plus (SD 8s Gen 3) vs Ultra (SD 8 Elite)
  changes the model-sizing headroom significantly.
- **Titan hardware-key input path:** how does text from the physical QWERTY keyboard flow on the
  Titan 2 Elite Pro — through the active soft IME (where the undo layer would live) or through
  Unihertz's own keyboard software? Determines whether the Titan benefits at all without extra work.
- Fork base choice: HeliBoard (GPL-3.0) vs FlorisBoard (Apache-2.0) — Drew's open-source-first
  stance points at HeliBoard; confirm the final pick before forking.
- Decision granularity: **settled — undo only** (typed word vs its single correction; no rerank).
  Revised 2026-12-10 from "veto only" (see research log).
- Where the undo layer's code lives: inference is native (llama.cpp); the open question is the
  orchestration/threading for a *background* undo (ticket #9, reframed 2026-12-10).
- **Undo mechanism feasibility (gating):** can an Android IME revert a word already committed to
  the app — several words later, mid-composition? Android keyboards don't naturally edit committed
  text; this gates the whole undo model and needs validation (ticket #11).
- Default-weights licensing: open weights vs otherwise — Drew's call. The pluggable
  default-weights-plus-substitution design itself is settled (see Model distribution above);
  keeping weights separable also keeps a GPL fork obligation from reaching the model.
- Distribution: Google Play (paid/donation tier, review + typed-content privacy declarations) vs
  direct sale vs F-Droid (free only — incompatible with a donation tier).
- **Pre-release (not MVP): conditioning the System 1 model on past human-fixed corrections**
  (Drew, 2026-12-09) — "pre-prompt ... or something like that"; mechanism undecided. Candidate
  signals already exist in the keyboard lineage: revert/undo tracking (`StatsUtils.onRevertAutoCorrect`
  in HeliBoard's commit path) and personal dictionaries.

## Research log

- 2026-12-09: initial research (this README). Fork bases compared via web search + GitHub API;
  HeliBoard cloned to /tmp and the autocorrect commit path traced in source; prior-art and
  on-device-inference searches recorded above.
- 2026-12-09 (same day): target devices recorded (Razr 2025 — variant TBD, Unihertz Titan 2 Elite
  Pro, OnePlus 11) with spec research; commercial intent recorded with license consequences per
  fork base; Titan hardware-keyboard question flagged.
- 2026-12-09 (revision): Drew's stance clarified — open source is the default belief ("eventually
  open source anyway"), societal contribution over money; a donation-style pro version is possible
  licenses permitting. GPL share-alike reframed from constraint to alignment; HeliBoard becomes
  the leading candidate pending Drew's confirmation.
- 2026-12-09 (same day, later): model-distribution design settled — default weights bundled for a
  zero-config UX, power users substitute their own models via a pluggable interface
  (future-proofing without ongoing effort). Noted that this favors an importable model format
  (GGUF/llama.cpp pattern FUTO already ships).
- 2026-12-09 (name): project named **kleb** — German *kleben* ("to stick"), suggested by a German
  friend, plus an homage to Dreb the co-developer. Folder and repo renamed accordingly; repo made
  public on GitHub.
- 2026-12-09 (post-public): Drew noted a pre-release task, not for the MVP: figure out how to
  pre-prompt the System 1 model with past human-fixed corrections ("or something like that";
  mechanism open). Recorded under Open questions with candidate data sources from the keyboard
  lineage.
- 2026-12-10 (wayfinder charting): charted the route from research fog to a decision-complete MVP
  plan as wayfinder map [#1](https://github.com/aebrer/kleb/issues/1) with 11 child tickets.
  Settled with Drew during charting: HeliBoard confirmed as fork base; veto-only granularity
  (typed word vs the single suggested correction); System 1 LLM route via GGUF/llama.cpp
  ("classical ML would have solved this by now if they could have"); open weights for the default
  model; build/validate on the OnePlus 11 with future-proofing to the weaker of Razr 2025 /
  Titan 2 as a minimum baseline; Drew is the arbiter on latency/battery taste and feel.
  Ruled out of scope for the map: the pre-release conditioning idea, monetization, distribution,
  and work beyond the three target devices. Core-issue framing recorded above; GLOSSARY.md
  started. The Open questions section below is superseded by the map's tickets and fog.- 2026-12-10 (wayfinder prototype): resolved map ticket #8 with a throwaway Android
  prototype (branch `prototype/op11-latency`, never merged): per-word-boundary
  two-choice commit (one forward pass + two-token argmax) measured on the OnePlus 11 —
  Qwen3-0.6B Q4 median 410 ms/commit, 1.7B-class 1.3–1.5 s; cold load 0.4–0.6 s;
  battery not measured (OxygenOS 16 blocks current/level sensors; accepted as
  prototype constraint, optimization deferred). Measurements feed the
  default-model and behavior-contract decisions.
- 2026-12-10 (wayfinder, veto→undo reframing): grilling the runtime-placement ticket (#9) surfaced
  a correction to the core mechanism. kleb is **not** a pre-commit veto (decide at the swap; typed
  word stands). It is an **undo**: autocorrect swaps immediately, kleb judges the swap in the
  background as context arrives, and reverts the false positives (typed word vs its single
  correction; no rerank). Rationale (Drew): the user types fast and checks at the end, so the undo
  can sit off the critical path (pace) and use post-swap context — the next word — that an
  at-the-swap veto never could. "It is ONLY an undo and ONLY about reducing false positives."
  This supersedes the "veto" framing across README/GLOSSARY/map and reframes tickets #9/#10/#11.
  It also raises a gating feasibility question the veto framing never had: whether an Android IME
  can revert text already committed to the app (several words later) — to be validated under #11.
- 2026-12-11 (fork base landed): HeliBoard vendored as the fork base at pinned commit `1063863`
  (one-time copy; provenance in VENDORS.md); debug APK builds under the kleb identity; native
  llama.cpp arm64-v8a wiring (cross-build script + committed prebuilts, OpenMP off) and the
  undo-layer scaffold merged with issue 15. On-device verification — install the debug APK on the
  OP11, select kleb, type, run `NativeLoadProbe.probe()` once, record the returned string — is
  scheduled as the first step of issue 16.
- 2026-12-12 (model runtime wired, issue 16): the default weights are bundled — builds fetch the
  pinned `Qwen3-0.6B-Q4_K_M.gguf` from Hugging Face (fallback: the `weights-qwen3-0.6b-v1`
  release mirror), verify the SHA-256 from the issue-12 record, and stage it with the attribution
  package (NOTICE + Apache-2.0 text) as APK assets (`tools/fetch_weights.py`). At runtime the
  weights extract to `filesDir/models/` on first use; a dedicated single-thread worker
  (`kleb-undo-worker`) owns all native inference, running the issue-8-validated two-choice shape
  (one forward pass + logits argmax over "yes"/"no", prompt lifted from the prototype). The model
  preloads at IME start behind the autocorrect guard (issue 9), from `LatinIME.onCreate` via
  `UndoBoot`; the llama.cpp API is resolved through the platform loader (dlopen/dlsym, the
  `NativeLoadProbe` pattern) so all four ABIs build — the prebuilt libraries are arm64-only and
  other ABIs degrade gracefully at runtime. Model substitution stays a code-level swap (factory
  seam `UndoModelRuntimes`, no in-app picker). Debug builds run a one-shot smoke inference after
  load for on-device validation. On-device validation on the OP11 completed 2026-12-12 over
  wireless adb (model loaded cold 545 ms on the worker; smoke inference err 0, sane verdict) —
  recorded on PR 22.
- 2026-12-12 (fork-base pivot, Drew final): WMKeyboard replaces HeliBoard as the fork base after
  live use showed the HeliBoard autocorrect engine unacceptable in practice; WMKeyboard's
  conservative, personalizing autocorrect posture is the better foundation for the undo layer.
  HeliBoard vendor stays in-tree until the re-base lands; kleb's own layer (undo runtime, native
  wiring, weights pipeline — issue 16, validated on-device) is base-independent and carries over.
  Re-base ticketed separately; WMKeyboard pinned at `8fec630` (MIT, created 2026-08-10).
- 2026-12-12 (WMKeyboard prior-art verification): asked whether the pivot made kleb redundant —
  read the vendored WMKeyboard tree (`8fec630`) against the proposition. WMKeyboard already
  carries a learned pre-commit confidence gate (27 features including the context model's view of
  the typed spelling, trained on false-correction-shaped rows, on by default), hard exclusions,
  an undo chip, revert-on-backspace with per-pair revert memory, and learned-fix machinery — all
  reactive/user-initiated. Verified absent: automatic undo, post-hoc (suffix) judgment, semantic
  OOV defense. Prior-art section revised in place with the findings; kleb's residual proposition
  narrowed accordingly (first occurrence, words no list knows, zero-action recovery, suffix
  context). No code changes.
