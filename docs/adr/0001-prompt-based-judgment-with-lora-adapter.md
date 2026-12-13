# 0001. Prompt-based judgment on Qwen3-0.6B with a LoRA adapter

Date: 2026-12-13
Deciders: Drew (aebrer)

## Decision

The undo layer judges autocorrect swaps with a **prompt-based** evaluation, per
issue 17's scope: context + typed word + correction asked as a natural-language
question, answered in one word (`annoy` / `approp`). The model is the bundled
`Qwen3-0.6B-Q4_K_M` gguf plus a fine-tuned **LoRA adapter** (`lora-06b-final.gguf`,
40 MB) trained on Drew's confirmed swap judgments. The adapter is committed to the
repo and bundled as an APK asset; distribution stays as-is until/unless Google
Play blocks it (Drew, 2026-12-13).

## Considered alternatives

- **Embedded likelihood margin** (in-situ probability of typed vs correction,
  `UNDO_MARGIN = 0.0`): introduced in uncommitted working-tree code during the
  rebase without a recorded decision; never evaluated on the confirmed rows;
  reverted. See AGENTS.md "BAD example: judgment-contract drift".
- **laya-typed-decisions (421M encoder + head)**: fine-tuned on the same labels and
  held-out 0.891 vs the adapter's 0.859 (two rows apart on n=64), but its ONNX
  graph is 1.68 GB fp32 / 840 MB fp16 — not shippable at app scale. Measured,
  rejected on size. Artifacts kept in `~/kleb-data` as a record.
- **Qwen3-0.6B base, zero-shot**: degenerate as a judge (held-out 0.203, always
  answers approp). Not a fallback.

## Consequences

- The device judgment path is generative: one short decode per swap (~8 tokens),
  inside the 1 s per-prediction budget; measured on device in the smoke run.
- The shipped checkpoint is retrained on all confirmed rows after the held-out
  split served its purpose (Drew's methodology, 2026-12-13); the 0.859 test number
  belongs to the split run, not to the shipped artifact.
- Judgment-contract changes require Drew's decision before they touch code
  (AGENTS.md bad examples, both 2026-12-13).