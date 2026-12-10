# Ticket #2 research: small GGUF LLM candidates for kleb's veto layer + Android-class cost evidence

Researched 2026-12-10. All HF license/size data fetched live via the Hugging Face API on that date. FUTO facts read from a fresh shallow clone of `futo-org/android-keyboard` (main) in /tmp. No kleb files touched.

## Summary

- **FUTO's shipped precedent is ~100× smaller than an LLM**: a 36.3M-parameter GGUF transformer (`ml4_q6_k`, Q6_K, 30.7 MB), run single-threaded with a 2048-token context inside a 450 ms suggestion budget, with a circuit breaker that disables the LM after 5 consecutive timeouts. Keyboard-scale neural inference is production-proven at tens of MB, not gigabytes.
- **License-clean (Apache-2.0 / MIT) sub-4B GGUF candidates**: Qwen3-0.6B / 1.7B / 4B, Qwen2.5-0.5B/1.5B, SmolLM2-1.7B, SmolLM3-3B, MiniCPM4-0.5B, MiniCPM5-1B / 2B (all Apache-2.0); Phi-4-mini-instruct (MIT). MiniCPM5-1B/2B and MiniCPM4 are explicitly designed for end-side devices, and MiniCPM publishes official GGUF repos.
- **Restricted licenses, not "open weights"**: Llama 3.2 1B (Llama 3.2 Community License: "Built with Llama" attribution + >700M MAU clause), Gemma 3 1B (Gemma Terms, gated repo), LFM2 350M–2.6B ("LFM Open License v1.0" = Apache-style but commercial use capped at $10M annual revenue).
- **Measured sizes/speeds (secondary source, ertas.ai)**: llama.cpp CPU, Q4_K_M, 2048 ctx — 1B models: ~600 MB file, ~800 MB RAM, SD 8 Gen 2 = 25–35 tok/s; 3B models: ~1.7 GB file, ~2.2 GB RAM, SD 8 Gen 2 = 12–18 tok/s; Dimensity 8300 = 20–28 / 10–14 tok/s.
- **Peer-reviewed measurement study (arXiv 2410.03613v2, 7B Q4 on real phones)**: decoding is memory-bound (scales ~inversely with weight bytes), prefill compute-bound; big-cores-only threading is optimal for decode; energy 4.5–8.3 mAh per 192-token round; Snapdragon DVFS throttles hard under sustained load (relevant to per-word-boundary bursty use).
- **No published sub-4B llama.cpp numbers exist for Dimensity 8400 or 7400X** (searched); closest proxies are ertas's Dimensity 8300 rows and the paper's D9300/SD8Gen3 data. D8400 is all-big-core 8×Cortex-A725 — the config the paper found best for llama.cpp multithreading (inferred advantage, not measured).
- **A binary veto decision (short prefill + ≤1 decode step) fits comfortably inside FUTO's 450 ms production budget** at 0.6–1.7B scale on SD 8 Gen 2-class hardware — derived estimate, not measured.
- **Task-fit literature favors probability/logit-based scoring over naive yes/no generation** (G-Eval's token-probability weighting; judge-bias literature; Surface Form Competition on scoring candidate strings), and FUTO's production code is itself a logits-scoring + consensus-gating design (dict×LM "same conclusion" rule; 2.5× confidence-ratio suppression of autocorrect).
- **Quantization**: Q4_K_M is the de-facto standard; evidence says smaller models are more hurt by low-bit quantization (arXiv 2505.11574), and FUTO kept Q6_K at 36M params because the savings (~7 MB) are trivial. No study found on quantization effects specifically for short binary judgments.
- **Gaps**: OLMo-2 2B license unverified (HF API returned 401 during research); FUTO's `ml4` weights are not officially released open (community mirror exists with no license tag); FUTO's model-creation docs are behind a GitLab login.

## Findings

### 1. Candidate model families (sub-4B, GGUF-available, license-checked 2026-12-10)

License evidence = Hugging Face API `tags`/LICENSE file fetched the day of research; parameter counts = HF `safetensors.parameters` (BF16); GGUF file sizes = HF tree API listings.

**Tier A — permissive, truly open (Apache-2.0 or MIT):**

| Model | Params (BF16) | License | Q4_K_M GGUF | Notes |
|---|---|---|---|---|
| Qwen3-0.6B | 751,632,384 | Apache-2.0 (HF tag `license:apache-2.0`, huggingface.co/Qwen/Qwen3-0.6B; qwen.ai/blog?id=qwen3: "six dense models … under Apache 2.0" incl. 0.6B/1.7B/4B) | 396.7 MB (unsloth/Qwen3-0.6B-GGUF; Q6_K 495.1 MB, Q8_0 639.4 MB) | 28 layers, hidden 1024, GQA 16Q/8KV, head_dim 128, vocab 151,936 (config.json); card states 32,768 context; card lists llama.cpp as supported |
| Qwen3-1.7B | 2,031,739,904 | Apache-2.0 (HF tag) | 1,107.4 MB (unsloth/Qwen3-1.7B-GGUF; Q4_0 1,056.8, IQ4_XS 1,010.4, Q3_K_M 939.5, BF16 3,447.3) | 28 layers, hidden 2048, same GQA shape as 0.6B |
| Qwen3-4B | ~4B | Apache-2.0 (qwen.ai/blog?id=qwen3) | — | Borderline: exactly 4B, slightly over "sub-4B" |
| Qwen2.5-1.5B-Instruct | 1,543,714,304 | Apache-2.0 (HF tag) | — | Prior generation |
| SmolLM2-1.7B-Instruct | 1,711,376,384 | Apache-2.0 (HF tag) | 1,055.6 MB (unsloth; Q6_K 1,406.0, Q8_0 1,820.4) | No GGUF in official repo |
| SmolLM3-3B | 3,075,098,624 | Apache-2.0 (HF tag) | community quants exist (unsloth/SmolLM3-3B-GGUF, 24 files); none in official repo | Released mid-2025 |
| MiniCPM4-0.5B | 433,873,920 | Apache-2.0 (HF tag) | community (QuantFactory/MiniCPM4-0.5B-GGUF) | "designed explicitly for end-side devices" (arXiv 2506.07900; openbmb.cn/en/blog/minicpm4); MiniCPM4 release note: "over 5x generation acceleration on typical edge chips" (github.com/OpenBMB/MiniCPM README, 2025.06.06 entry) |
| MiniCPM5-1B | 1,080,632,832 | Apache-2.0 (HF tag; repo created 2026-05-21) | **official** openbmb/MiniCPM5-1B-GGUF: Q4_K_M 688.1 MB, Q8_0 1,153.5 MB, F16 2,166.6 MB | "compact 1B-class dense model for on-device and resource-constrained use" (OpenBMB/MiniCPM README); "llama.cpp is the recommended path for CPU / edge … deployment" (OpenBMB/MiniCPM docs/deployment/llama_cpp.md) |
| MiniCPM5-2B | 2,516,756,480 | Apache-2.0 (HF tag; created 2026-09-06) | **official** openbmb/MiniCPM5-2B-GGUF: Q4_K_M 1,561.3 MB, Q8_0 2,679.7 MB | Same family, newer |
| Phi-4-mini-instruct | 3,836,021,760 | MIT (HF tag) | 2,491.9 MB (unsloth; Q6_K 3,155.6, Q8_0 4,084.6) | Microsoft; heavy at Q4 despite MIT |

**Tier B — restricted community licenses (usable, but not "open weights" for kleb's default-shipping constraint):**

- **Llama 3.2 1B Instruct** — 1,235,814,400 params, HF-gated, tag `license:llama3.2`. License text (raw.githubusercontent.com/meta-llama/llama-models/main/models/llama3_2/LICENSE): redistribution requires shipping the agreement + prominently displaying "Built with Llama" (§1.b.i); §2: entities above 700M MAU must request a Meta license. Not OSI open source.
- **Gemma 3 1B it** — 999,885,952 params, HF-gated, tag `license:gemma` (Gemma Terms of Use). Restricted; Google-controlled redistribution/use terms.
- **LFM2 (Liquid AI) 350M/700M/1.2B/2.6B** — 1.2B = 1,170,340,608 params. License file (huggingface.co/LiquidAI/LFM2-1.2B/raw/main/LICENSE): "LFM Open License v1.0", Apache-2.0-shaped **but** §5 "Commercial Use Limitation": commercial use by a legal entity is not licensed above a "Threshold" = **$10M annual revenue** (LICENSE line 33). Official GGUFs exist (LiquidAI/LFM2-1.2B-GGUF: Q4_K_M 730.9 MB, Q5_K_M 843.4, Q6_K 962.8, Q8_0 1,246.3). Given kleb's possible donation-backed pro version (README), this threshold matters.
- **OLMo 2 2B (AI2)** — could not verify: `allenai/OLMo-2-1124-2B` returned HTTP 401/"Invalid username or password" from the HF API during research (other allenai repos like OLMo-2-0325-32B resolved fine and carry `license:apache-2.0`). Flagged unverified rather than assumed.

**Precedent, not a candidate:** FUTO's `ml4` (see §3) shows a 36M task-specific transformer is the shipped shape inside a real keyboard.

### 2. On-device cost evidence

**Measured, phone-class hardware (llama.cpp, CPU):**

- ertas.ai "Android LLM Benchmarks" (vendor blog; secondary — methodology not fully disclosed): llama.cpp, Q4_K_M, 2048 ctx, CPU multi-threaded:
  - **1B models (~600 MB GGUF)**: SD 8 Elite 35–45 tok/s, SD 8 Gen 3 30–40, **SD 8 Gen 2 25–35**, Tensor G4 28–35, **Dimensity 8300 20–28**, SD 7+ Gen 3 22–28; ~800 MB memory during inference. Vulkan adds 20–40%.
  - **3B models (~1.7 GB GGUF)**: SD 8 Gen 3 15–22, **SD 8 Gen 2 12–18**, D8300 10–14, SD 7 Gen 3 7–11; ~2.2 GB memory.
  - Power: "1B model: 2–3W during generation; 3B: 3–5W… For typical usage (a few short interactions per hour), the battery impact is negligible." (ertas.ai same page)
- arXiv 2410.03613v2 "Understanding Large Language Models in Your Pockets" (measurement study, llama.cpp 7B Q4 on real devices): Dimensity 9300 (all-big-core) decode 8.22 tok/s / prefill 10.63 tok/s, **4.54 mAh per inference round** (64-token prompt + 128 generated); Kirin 9000E (Cortex-A77) 4.34 / 6.67 tok/s, 8.28 mAh. Per Snapdragon generation: prefill +~50%, decode +80–110%; SD 8 Gen 3 ≈ 80% of D9300 throughput. Key structural findings directly applicable to kleb: **decoding is memory-bound, prefill compute-bound**; **decode peaks with big-cores-only threads, adding little cores degrades it**; all-big-core designs (D9300) benefit from all-core threading; memory footprint ≈ model weights + small overhead (llama.cpp pre-allocates a fixed block; 7B Q4 → ~3.8 GB); 4-bit quantization "recognized as the optimal compromise between model size and accuracy"; mmap warm-up lets inference access weights directly from disk, cutting preparation time; Snapdragon DVFS is aggressive — prime-core frequency nearly halves over successive rounds, latency +30% across 20 rounds (thermal/battery caveat for bursty per-word use is mild by comparison).
- **Target SoCs** (for mapping evidence to kleb's devices):
  - Snapdragon 8 Gen 2 (OnePlus 11): 1×Cortex-X3 @3.2 GHz + 2×A715 @2.8 + 2×A710 @2.8 + 3×A510 @2.0 (notebookcheck.net/…670032, cpu-monkey, nanoreview all concur; Qualcomm product brief PDF: qualcomm.com/content/dam/qcomm-martech/dm-assets/documents/Snapdragon-8-Gen-2-Product-Brief.pdf).
  - Dimensity 8400 (Titan 2): **8× Cortex-A725 "All Big Core"** (mediatek.com/products/smartphones/mediatek-dimensity-8400; core clocks 1×3.25 + 3×3.0 + 4×2.1 per nanoreview.net/en/soc/mediatek-dimensity-8400 and fsl-specs.com). Per arXiv 2410.03613, all-big-core is the configuration llama.cpp threads best — inferred advantage over mixed clusters, not measured.
  - Dimensity 7400X (base Razr 2025, per GSMArena motorola_razr_2025-13824): 4×Cortex-A78 @2.6 + 4×A55 @2.0, Mali-G615 MC2, 4 nm (notebookcheck.net/…1036070, cputronic.com/soc/mediatek-dimensity-7400x). A78 is a 2020-era microarch vs A725 (2024) — the Razr is plausibly the weaker CPU for inference despite the newer phone.
- **No published sub-4B llama.cpp CPU measurements for D8400 or D7400X were found** (searched GitHub discussions, arXiv, web). The D8300 rows (mixed-cluster, older mid-range) and SD 8 Gen 2 rows are the closest measured proxies.
- **llama.cpp on Android tooling** (primary): official Android binding `examples/llama.android` supports "hardware acceleration up to SME2 for Arm" with automatic host detection (github.com/ggml-org/llama.cpp docs/android.md); Termux + NDK cross-compile paths documented there; Arm's "AI Chat" app cited as the production-quality frontend. Whether A725's SME2 support is exercised on a D8400 device is untested.

**Derived estimates (marked as inference, from the primary data above):**

- KV-cache size for Qwen3-0.6B/1.7B (both 28 layers × 8 KV heads × 128 head_dim, FP16): 2×28×8×128×2 B = **114,688 B/token ≈ 112 KB/token** → ~56 MB at 512-token context, ~224 MB at 2048. Fits an 8 GB Razr alongside a 0.4–1.1 GB weight file easily; a 3B Q4 (~1.7 GB weights + ~2.2 GB RSS per ertas) also fits 8 GB but with less headroom.
- Latency: at ertas's SD 8 Gen 2 1B numbers (25–35 tok/s CPU), one decode step ≈ 30–40 ms; a veto decision is a short prefill (~32–64 tokens of context) plus at most one decode step or a logits read — order 50–150 ms, i.e., inside FUTO's 450 ms production budget (§3) with margin. **Inferred, not measured.**
- Energy: arXiv's 4.5–8.3 mAh is for a 192-token 7B round; a sub-1B veto round is a small fraction of that work, and word-boundary inference is intermittent (arXiv Q2 note: intermittent single-round inference is the common mobile case; aggressive DVFS is acceptable for first-token latency). Battery impact should be small but is unmeasured for this workload.

**Quantization options and quality:**

- Available quants per family are visible in the file listings above (Q2_K through Q8_0/F16 from unsloth; official F16/Q4_K_M/Q8_0 for MiniCPM5; Q4_0–Q8_0 for LFM2).
- arXiv 2505.11574 "Quantization Meets Reasoning": low-bit post-training quantization "especially harms smaller models' procedural and execution skills" (abstract) — caution for Q4 on 0.6–1.7B models.
- arXiv 2402.16775: "LLMs with 4-bit quantization can retain performance comparable to their non-quantized counterparts… perplexity can serve as a proxy metric" (abstract).
- arXiv 2608.08188 (2026): degradation "is not determined by bit-width alone… varies substantially" across methods/scales/tasks (abstract).
- FUTO's own choice: Q6_K for the 36M ml4 model — 30.7 MB official vs 24 MB Q4_K_M; the community French replica calls Q6_K "same size class as the official ml4_q6_k.gguf (30.7 MB), best for phones" (huggingface.co/baltoche/futo-keyboard-lm-fr). At tiny sizes the savings from Q4 are trivial, so higher precision is nearly free.
- **No study found measuring quantization impact on short binary judgments specifically** (existing work targets reasoning/PPL/generation quality).

### 3. FUTO Keyboard as shipped precedent (all read from futo-org/android-keyboard @ main, cloned 2026-12-10)

- **Model**: default English LM is `ml4_q6_k` — `val BASE_MODEL_RESOURCE = R.raw.ml4_q6_k` (java/src/org/futo/inputmethod/latin/xlm/ModelPaths.kt:20); previous name `ml4_1_f16_meta_fixed` (F16) is treated as deprecated and migrated (ModelPaths.kt:22, getModelOptions).
- **Architecture/size of ml4** (from community replicas that state they match the official model, verified against FUTO's loader; huggingface.co/baltoche/futo-keyboard-lm-fr + github.com/jblechert/keyboard-lm-de): LlamaForCausalLM, **8 layers, hidden 512, 8 heads (head_dim 64), FFN 1024 SwiGLU**, RoPE base 10000, **36.3M params**, SentencePiece unigram vocab 15,008 with inverted-space convention, GGUF `keyboardlm.*` metadata (keys enumerated in native/jni/src/ggml/ModelMeta.h:16-22), features incl. `xbu_char_autocorrect_v1` (native/jni/src/ggml/LanguageModel.h:17). Official file size: **ml4_q6_k.gguf = 30.7 MB** (baltoche page, citing the official reference file).
- **Runtime integration**: vendored llama.cpp under native/jni/src/ggml/ (llama.cpp, llama.h, ggml.c…). Context loaded with `n_ctx = 2048` (`#define LLAMA_CONTEXT_SIZE 2048`, LanguageModel.h:28) and **`n_threads = 1`, `n_threads_batch = 1`** (LanguageModel.cpp:59-60). Scoring is **logits-based, not sampled generation**: `eval()` calls `llama_eval` then copies `llama_get_logits` for the full vocab (LanguageModel.cpp:26-38).
- **Latency budget and safety**: the suggestion pipeline (dictionary + transformer) is awaited with `withTimeoutOrNull(450L)` (java/src/org/futo/inputmethod/engine/general/GeneralIME.kt:604); `LanguageModelFacilitator.reportTimeout()` counts consecutive timeouts and **permanently disables the transformer for the session after >5** ("Temporarily disabling transformer due to continuous timeouts", xlm/LanguageModelFacilitator.kt). The model instance is cached and only reloaded on locale change (LanguageModel.kt `loadModelIfNeeded`, LanguageModelFacilitator.kt).
- **Decision pattern at word level** (closest existing analog to kleb's veto): native side returns up to 128 candidates with probabilities plus a `resultMode` ("autocorrect"/"clueless"); if the typed partial word matches a non-top candidate and the top candidate's probability is ≥2.5× the matched one's, **autocorrect is suppressed** (`outProbabilities[i] * 2.5f >= outProbabilities[0] → canAutocorrect = false`, xlm/LanguageModel.kt ~274-291); autocorrect-eligible words get `KIND_WHITELIST | KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION`. Then in Kotlin, dictionary and LM suggestions are merged and autocorrect fires only when "both algorithms came to same conclusion" (LanguageModelFacilitator.kt `processAndMergeSuggestions`), with a tunable LM weight (default 3.4) and autocorrect threshold (default 4.0). Context passed to the LM is the previous 2 words' n-gram context (`getNgramContextFromNthPreviousWordForSuggestion(…, 2)`, LanguageModelFacilitator.kt).
- **Pluggability precedent**: user model import accepts any GGUF with valid magic bytes + `keyboardlm` metadata + known feature flags ("arbitrary gguf models are unsupported", ModelPaths.kt `importModel`), stored per-language under `filesDir/transformer-models` — exactly kleb's "default weights + substitute your own" shape, but gated behind FUTO's proprietary metadata format.
- **License status of ml4 weights**: FUTO does not publish them openly. A community mirror exists (huggingface.co/breadlicker45/futo-keyboard-lm — no license tag, 101 downloads), and the French replica explicitly says "do not redistribute" the reference file. FUTO's model-creation docs (gitlab.futo.org/alex/futo-keyboard-lm-docs, linked from ModelManage.kt:57) require sign-in; not readable.
- **No FUTO latency/battery numbers published** in the repo or docs.keyboard.futo.tech (the Languages & Models page covers only downloads); the 450 ms timeout + circuit breaker are the only quantitative latency signals in-source.

### 4. Task-fit: single-token yes/no vs logit-scoring both options

- **Cost structure** (arXiv 2410.03613v2): prefill compute-bound, decode memory-bound. A yes/no generation decision = 1 prefill (context + both words in prompt) + 1 decode step (or a logits read at the first output position — no sampling needed). Scoring both continuations separately = 2 prefills (one per candidate string) with no decode. For short prompts (~32–64 tokens) both patterns are prefill-dominated; the difference is one decode step vs one extra prefill — small at these sizes. **No published head-to-head measurement of these two patterns at word-commit latency was found**; this is an inference from the cost structure.
- **G-Eval (arXiv 2303.16634, §2 "Scoring Function")**: form-filling paradigm where the final score is a **probability-weighted sum over output rating tokens** (`score = Σ p(sᵢ)×sᵢ`), explicitly because direct generated scores are low-variance/tie-heavy; probability normalization improved Spearman correlation (Table 1 "- Probs" rows). Pattern transferable to a veto: read yes/no token probabilities instead of trusting a sampled token.
- **Judge bias literature**: Zheng et al. (arXiv 2306.05685) documents position, verbosity, and self-enhancement biases in LLM-as-judge and proposes mitigations. G-Eval (§4) shows evaluators bias toward LLM-generated text even when humans prefer human text — for kleb, the analogous risk is a model whose prior favors "popular words" rubber-stamping autocorrect replacements; worth testing in the grilling ticket.
- **Surface Form Competition (arXiv 2104.08315)**: ranking answers by string probability is distorted because different surface forms compete for probability mass — directly relevant if kleb scores P(typed word | context) vs P(replacement | context), since the two strings tokenize differently and length/frequency biases can dominate.
- **Generative Verifiers (arXiv 2408.15240)**: proposes training verifiers as next-token prediction (generate verification reasoning, then score) instead of discriminative classifiers — shows the generative-vs-scoring axis is a real design choice; the CoT variant costs extra tokens/latency, which collides with the word-commit budget.
- **Production precedent (FUTO, §3)**: the shipped keyboard uses **logits-based candidate scoring with a confidence-ratio rule and dictionary×LM consensus gating**, single-threaded, inside 450 ms — i.e., the cheapest reliable pattern at keyboard scale is scoring/logit reads, not free-form generation. kleb's veto could mirror this (e.g., read logits for a yes/no token pair, or score both continuations) without any sampling.

## Evidence quality & caveats

**Solid (primary, fetched/read 2026-12-10):**
- License tags and LICENSE files for Qwen3, Qwen2.5, SmolLM2/3, MiniCPM4/5, Phi-4-mini, LFM2, Llama 3.2 (HF API + raw LICENSE text).
- GGUF file sizes (HF tree API: unsloth, LiquidAI, openbmb repos).
- All FUTO facts (source clone: ModelPaths.kt, LanguageModel.cpp/.h, ModelMeta.h, LanguageModel.kt, LanguageModelFacilitator.kt, GeneralIME.kt:604).
- Model configs (Qwen3 config.json), arXiv papers (2410.03613v2 full text, 2303.16634 full text, abstracts for 2306.05685 / 2408.15240 / 2104.08315 / 2505.11574 / 2402.16775 / 2608.08188 / 2506.07900).
- llama.cpp docs/android.md (official Android binding, SME2 auto-detection).

**Secondary (multiple corroborating sources, but not vendor-first-party):**
- ertas.ai benchmark table — vendor blog, plausible and internally consistent, but methodology/device list undisclosed. Treated as the best available tabular sub-4B Android numbers; the ticket should re-measure on-device.
- SoC core configs from notebookcheck/nanoreview/cpu-monkey/fsl-specs (concordant; MediaTek/Qualcomm official pages corroborate core counts and the D8400 "All Big Core" claim).
- ml4 architecture details from community replicas (baltoche, jblechert, soKKett) that claim verification against FUTO's loader and the official GGUF; FUTO's own docs are login-gated.

**Inferred (clearly marked above):**
- KV-cache bytes/token computation; D8400 ≥ D8300 inference performance; veto-decision latency estimate (50–150 ms) from ertas tok/s + FUTO budget; battery extrapolation from 7B rounds to sub-1B judgments; "Razr D7400X is the weaker CPU" (A78-2020 vs A725-2024 microarch).

**Stale/unverified:**
- OLMo-2 2B license: HF API returned 401 for `allenai/OLMo-2-1124-2B` during research (sibling repos resolved; possibly transient or repo-specific gating) — do not treat as Apache-2.0 without rechecking.
- Gemma Terms of Use text not fetched directly (evidence = HF `license:gemma` tag + gated repo).
- FUTO ml4 official weights: mirror at breadlicker45/futo-keyboard-lm has no license tag; redistribution unclear.
- arXiv 2410.03613 devices date from 2023–2024 hardware; its SoC-relative findings should still hold but absolute numbers are for older chips.

## Open questions

1. **No measured sub-4B llama.cpp CPU data for Dimensity 8400 or 7400X exists publicly** — kleb's build/validate device (OnePlus 11, SD 8 Gen 2) can produce the first real numbers via llama-bench; a D8400 device (Titan 2) would be needed for the sizing baseline.
2. Which Razr 2025 variant is "the" Razr (GSMArena lists base Razr 2025 and Razr 60 both on D7400X; README already flags variant TBD) — determines whether D7400X or something stronger is the sizing floor.
3. Does llama.cpp's SME2 path actually engage on Cortex-A725 (Titan), and does it matter for a ~30–64-token prefill? Untested.
4. Quantization quality **for binary veto judgments specifically** is unstudied in the literature; existing results cover reasoning/PPL/generation. FUTO's Q6_K-at-tiny-scale choice is the only shipped-data point.
5. Whether the right shape is a general 0.6–1.7B instruct model (fine-tuned or prompted) or a FUTO-style task-specific ~36M transformer with keyboard metadata — both evidence tracks now exist; the ticket deliberately does not choose.
6. OLMo-2 2B license verification (401 during research) and whether any Tier-B license (Llama 3.2 attribution clause, LFM2 $10M threshold, Gemma terms) is acceptable under kleb's donation-tier possibility — legal question for Drew, evidence surfaced above.
7. FUTO's model-creation format docs (gitlab.futo.org/alex/futo-keyboard-lm-docs) are login-gated; if kleb ever wants metadata-compatible models, access would need to be requested.
