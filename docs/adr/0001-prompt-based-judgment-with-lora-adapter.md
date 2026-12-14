# 0001. Prompt-based judgment on Qwen3-0.6B with a LoRA adapter

Date: 2026-12-13 (amended 2026-12-14 to record the shipped contract; see History)
Deciders: Drew (aebrer)

## Decision

The undo layer judges autocorrect swaps with the **validated prompt-based
contract**, restored from `e11713c` (branch `prototype/op11-latency`, validated
on a OnePlus 11 under issue 8): `CommitPrompt` builds
`Context: / Typed word: / Suggested correction: / Is the suggested correction
appropriate in this context? Answer with yes or no.`, the candidates `yes` and
`no` are each constrained to a single token natively (`kur_one_token`, error 6
otherwise), and the verdict resolves with ONE prompt prefill plus a comparison
of the two single-token candidates' logits at the last position — **no decode
step**. Undo fires only when the no-over-yes logit margin exceeds a calibrated
bar (`kUndoMarginBar = 7.28`, native; calibrated 2026-12-13 as the
single-objective argmin over 603 labeled rows: 1 wrong judgment of 603). The
model is the bundled `Qwen3-0.6B-Q4_K_M` gguf plus a fine-tuned **LoRA adapter**
trained on Drew's confirmed swap judgments; the adapter is committed to the repo
and bundled as an APK asset; distribution stays as-is until/unless Google Play
blocks it (Drew, 2026-12-13).

## Considered alternatives

- **Free-form one-word answer (`annoy` / `approp`) with generative decode**:
  invented in uncommitted working-tree code during the drift episode and
  trained against without a decision; rejected on 2026-12-13 (AGENTS.md bad
  examples): `annoy`/`approp` are multi-token so the single-token guarantee is
  lost, verbose non-class answers leak into the fail-safe path, and free decode
  measured ~2.8 s against the 1 s budget. The validated yes/no contract was
  restored from git and retrained against. **Drew never approved the
  one-word variant**; an earlier revision of this ADR recorded it as decided,
  which was false and is corrected here.
- **Embedded likelihood margin** (in-situ probability of typed vs correction,
  `UNDO_MARGIN = 0.0`): introduced in uncommitted working-tree code during the
  rebase without a recorded decision; never evaluated on the confirmed rows;
  reverted. See AGENTS.md "BAD example: judgment-contract drift".
- **laya-typed-decisions (421M encoder + head)**: fine-tuned on the same labels
  and held-out 0.891 vs the adapter's 0.859 (two rows apart on n=64), but its
  ONNX graph is 1.68 GB fp32 / 840 MB fp16 — not shippable at app scale.
  Measured, rejected on size. Artifacts kept in `~/kleb-data` as a record.
- **Qwen3-0.6B base, zero-shot**: degenerate as a judge (held-out 0.203, always
  answers approp). Not a fallback.

## Consequences

- The device judgment path is one prefill plus a two-candidate logit
  comparison; the single-token guarantee is what keeps verbose answers
  structurally impossible. Measured latency band on device: 470-880 ms per
  judgment against the 1 s budget.
- The shipped checkpoint is retrained on all confirmed rows after the held-out
  split served its purpose (Drew's methodology, 2026-12-13); the 0.859 test
  number belongs to the split run, not to the shipped artifact.
- The bar is product behavior, not an implementation detail: changing the
  template, the candidates, the single-token constraint, the verdict polarity,
  or the bar requires Drew's decision before it touches code (AGENTS.md bad
  examples, 2026-12-13).

## History

- 2026-12-13: first committed (during the drift episode) describing the
  one-word `annoy`/`approp` generative contract.
- 2026-12-14: amended to record the shipped contract — yes/no single-token
  candidates, one prefill, no decode, calibrated native bar — and to correct
  the decision attribution (review round 2, finding 9).