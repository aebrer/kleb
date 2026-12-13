## Agent skills

### Issue tracker

Issues live in GitHub Issues for aebrer/kleb via the `gh` CLI: wayfinder plans on decision tickets there; the mach6 workflow implements each decided issue. See `docs/agents/issue-tracker.md`.

### Domain docs

Single-context layout: root `GLOSSARY.md` + `docs/adr/`. See `docs/agents/domain.md`.

## CI time budget

- Hard budget: the unit-test step must pass in **under 6 minutes** wall-clock (Gradle startup, configuration, compilation, and test execution — not just test time). Enforced by `timeout-minutes: 6` on the test step in `.github/workflows/ci.yml`: over budget the step is killed and CI fails. Drew, 2026-12-11 — 30-minute CI is unacceptable by any standard.
- Blowing the budget is a pipeline defect, not a cost of doing business. Fix the pipeline: keep the caches warm (Gradle dependencies + local build cache via setup-gradle, Robolectric jars via actions/cache), keep the suite lean, parallelize where possible. Never raise the budget or weaken the gate to get green — budget changes require Drew's approval.
- Cold runs (empty caches) can legitimately exceed the budget on their first pass; the bar is that warm runs stay under it. A warm run over budget is a regression — fix it before merging.
## Agentic judgment rule

When working on the agentic undo workflow, programmatic processing of text for
decision making is COMPLETELY FORBIDDEN. No abbreviation lists, no keyword
guards, no regex verdicts: the decision model receives clear natural-language
instructions (which may include worked examples that are NOT in the test set)
and decides. If a class of swaps should never be undone, the fix is a better
instruction or the user's dictionary — never code. Drew, 2026-12-12.

## Training data and privacy

- Context is the input, not decoration: every training/eval row carries prefix + typed word + correction + suffix (the decision model's in-situ window). Word-level pairs alone are not training material — the suffix is what exposes a wrong replacement.
- Ground truth for "annoying" is Drew's confirmation, personally. Pipelines (harvest, engine probes, label agents) produce candidates with evidence only; the final training list ships for his yes/no. Nothing trains without his confirmation, and no pipeline label or probe verdict counts as ground truth. Cases he has confirmed (testimony) bypass the gate entirely: they enter the training set with his confirmation as the label, and no pipeline re-examines them — corroboration of declared reality is redundant second-guessing of his taste. Gates and probes apply only to unconfirmed proposed candidates. Drew, 2026-12-12.
- An engine probe answers "could this swap ever occur" (gate evidence for whether a case is possible), never "is this annoying".
- Private-text hygiene: artifacts carry windowed context only (a few words around the typed word); full private message bodies never leave the harvest step. Every artifact gets a secret-span scrub before it is written. If a secret is found in an artifact: scrub it immediately and state the containment plainly (where it was, where it was not). Drew, 2026-12-12.
- Means must serve ends: dataset/probe/harness plumbing may not displace the product loop (undo-loop validation on device, reported bug fixes, re-base landing). When starting means-work, state which goal it serves and check the ordering still holds. Drew, 2026-12-12.
- Pausing, slowing, or killing Drew's commissioned work mid-run is his call, never the agent's ordering judgment. State the observation (pace, cost, conflict) and ask. Drew, 2026-12-12.

## Training data format (enshrined 2026-12-13, Drew — stop re-explaining this)

A training row for the judgment model is ONE real autocorrect swap, in situ:

- **Context window**: the words around the swap, taken from the real message, with the
  typed word's slot in the middle. The example MUST end with at least one additional word
  or terminator punctuation after the swapped word — the suffix is what exposes a wrong
  replacement. Terminators: `. , ? ! ; :` plus `— …` plus closing brackets/quotes `) ] } " '`,
  plus a newline or paragraph break. Punctuation adjacent to a word ENDS that word segment
  no matter what follows it — autocorrect fires on the preceding segment the moment the
  punctuation lands, so the dot in "www.whatever" is a real word boundary and a real
  annoyance site, not a cosmetic non-terminator. An apostrophe never
  counts as a terminator. Leading context: as many preceding words as the message has.
  A window that ends at the swapped word, or that lost its suffix to truncation, is NOT
  training data: it gets re-cut from the untruncated message or dropped.
- **Labels**: exactly two classes, `annoy` and `approp`. Nothing else exists. No taxonomy,
  no sub-classes, no derived families. `annoy` = the swap should be undone (the typed word
  stays); `approp` = the swap stands.
- **Row validity, separate from label**: Drew's review call is `valid` (row as-is) or
  `invalid` (fix later, or discard — `disposition` column says which while it is undecided).
  Invalid rows never train. There is no flip semantics and no third label value.
- **Label authority**: Drew's confirmation. Pipeline output is candidates with evidence only.
  A pipeline never asserts a label on evidence it cannot defend (a swap's model verdict is
  NOT evidence — the verdict model is the thing under repair; using it is recursive pollution).
  Where the pipeline has no defensible assertion, the label stays empty until Drew presses.
- **Privacy**: windowed context only, secret-scrubbed; full private bodies never leave the
  harvest step. Files live outside the repo (`~/kleb-data/`).
- **Dropped rows stay dropped**: no valid example exists; do not resurrect them on a hunch.

## BAD example: silent distribution decisions (2026-12-13)

- **BAD**: the fine-tuned laya decision graph (1.7 GB fp32) did not fit my notion of the
  APK, so I wired `UndoModelRuntimes` to prefer a graph file adb-pushed into the device's
  private `files/models/` and built the ship sequence around that push — a distribution
  decision (bundle in the APK vs. push to the device) made silently in code, mentioned
  only after Drew asked. Drew, 2026-12-13: "the correct action here was to stop and discuss
  with me."
- **Why it is bad**: it made the shipped artifact depend on the agent's tooling session.
  A build whose judgment layer only works after an adb push is not shipping the product.
  The repo's own precedent was bundling (the gguf weights ship as an APK asset); dev-iteration
  convenience is not a distribution decision for the agent to make.
- **Correct action**: stop and discuss with Drew before encoding any choice that changes how
  the product ships or how it depends on agent tooling. Raise the tradeoff (APK size vs.
  self-containment vs. iteration speed) as a question, get the decision, then implement it.

## BAD example: judgment-contract drift (2026-12-13, second instance)

- **BAD**: issue 17 specifies the undo judgment as a prompt-based evaluation
  (context + typed word + correction → "was the replacement wrong?"). During the
  rebase the working-tree runtime silently switched to embedded likelihood margin
  scoring (in-situ probability of typed vs correction, `UNDO_MARGIN = 0.0`) after
  the prompted contracts died on the vendored 0.6B weights — a change to the
  judgment contract made in code, never put to Drew, and never committed as a
  decision. Drew, 2026-12-13: "I literally asked to go back to the correct method
  pre-laya. This is that."
- **Why it is bad**: the judgment contract is the product's behavior, not an
  implementation detail. Swapping it changes what ships without changing what was
  approved, and the deviation then looks like the status quo to everyone reading
  the code.
- **Correct action**: contract changes to the judgment path require Drew's decision
  before they touch code. When the prompted contract failed on a model, the move was
  to raise it ("the specified contract died on these weights; here are the options"),
  not to substitute a mechanism in code.
