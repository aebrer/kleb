# Vendored upstream: WMKeyboard

kleb's keyboard base since the 2026-12-12 fork-base pivot (Drew, final) is **WMKeyboard** —
MIT, `wasi-master/wmkeyboard`, pinned commit `8fec63065cfb119b59cfb3848b82443821103695`
(2026-12-08), vendored 2026-12-12.

- **Why:** live use showed the HeliBoard autocorrect engine unacceptable in practice; WMKeyboard's
  conservative, personalizing autocorrect posture is the foundation kleb's undo layer builds on.
  The undo layer's revert machinery reuses WMKeyboard's own undo-chain primitives
  (`UndoableCorrection`, `undoChain`, `rewriteUndone` — the user-facing undo chip's verified
  span-rewrite), with kleb's model judgment driving them automatically.
- **Method:** one-time source copy (not `git subtree`); upstream commit history is not carried.
  The HeliBoard vendor and its kleb deltas are removed by this re-base; kleb's own layer (undo
  package, native runtime, weights pipeline) carries over from the issue-16 branch.
- **License:** WMKeyboard is MIT — preserved verbatim at `LICENSE`. kleb's own code license is an
  open decision (kleb issue 23); the GPL-3.0-by-derivative tie ended with the HeliBoard vendor.
- **kleb changes so far:** rebrand (applicationId `io.github.aebrer.kleb`, app label "kleb"), the
  undo package under `feature/ime/.../ime/undo/`, `kleb_undo_runtime.cpp` + `app/src/main/jni/`
  (libkleb_undo over the vendored llama.cpp), the weights pipeline (`tools/fetch_weights.py` +
  asset staging), and surgical hooks in `WMKeyboardService.kt` (preload at `onCreate`, swap
  tracking at the autocorrect commit site, word-boundary evaluation trigger, `klebRevertEntry`).

## Vendored upstream: HeliBoard (superseded, history)

kleb's keyboard base was a fork of **HeliBoard**, vendored into this repo (issue 15), until the
2026-12-12 pivot to WMKeyboard. The vendor tree and its kleb deltas are removed by the re-base;
this section records what was there.

- **Upstream:** https://github.com/HeliBorg/HeliBoard (formerly Helium314/HeliBoard)
- **Vendored commit:** `106386356f0ff5b13ab6617bca4d1cea4d9513e6` (branch `main`), vendored 2026-12-10
- **Method:** one-time source copy (not `git subtree`); upstream commit history is not carried in kleb's git history.
- **License:** HeliBoard is GPL-3.0; kleb is a derivative work and is therefore GPL-3.0. Upstream component licenses are preserved verbatim: `LICENSE` (GPL-3.0), `LICENSE-Apache-2.0`, `LICENSE-CC-BY-SA-4.0`. Upstream `AI_USAGE.md` and `CONTRIBUTING.md` are retained.
- **kleb changes so far:** rebrand (applicationId `io.github.aebrer.kleb`, app/IME label "kleb", version 0.0.1), NDK version repin to the installed toolchain, the build-skeleton work tracked in issue 15, and two test-environment fixes to vendored code: a null assertion in `InputTest.kt` (the vendored line cannot compile against a nullable view getter), and null-safe handler chaining in `DebugFlags.kt` (its `!!` NPE'd on bare-JVM test workers, killing a coroutine worker mid-cleanup and hanging the Robolectric suite on CI). Issue 16 (model runtime) adds three vendored-file deltas: `NativeFileList.mk` (two kleb JNI sources: the issue-15 probe and `kleb_undo_runtime.cpp`), `Android.mk` (llama.cpp header include paths for the runtime source), and `LatinIME.java` (the `UndoBoot.onImeStart` preload hook in `onCreate`). The undo layer's runtime is in place; the undo core (issue 17) is not yet added.

## Vendored upstream: llama.cpp

kleb's native inference runtime base (issue 15, deliverable 4), vendored into `third_party/llama.cpp/`.

- **Upstream:** https://github.com/ggml-org/llama.cpp
- **Vendored commit:** `9a0a0c97b0614a1ac773eb3f7a5e36392bb3fea5` (branch `master`), vendored 2026-12-11
- **License:** MIT — preserved verbatim at `third_party/llama.cpp/LICENSE` (plus upstream `AUTHORS`/`README.md`).
- **Method:** one-time selective source copy; upstream history is not carried. Only the files needed for the arm64-v8a library build are kept: top-level `CMakeLists.txt`, `cmake/`, `include/`, `src/`, `vendor/`, and `ggml/` (minus `ggml/tests`, `ggml/examples`, and the unused ggml backend dirs — CPU backend only). Docs, tests, examples, tools, benches, UI, Python tooling, and model data are excluded.
- **Build:** `tools/build_llama_android.py` cross-compiles with CMake/Ninja + the pinned NDK (`28.2.13676358`, matching `app/build.gradle.kts` `ndkVersion`) for `arm64-v8a` at `ANDROID_PLATFORM=android-23` — bionic only declares `posix_madvise`/`POSIX_MADV_*` at API 23+, which `llama-mmap.cpp` uses; kleb's target devices are API 33+, and `NativeLoadProbe` reports load failures gracefully below the floor. The script strips and stages the four shared libraries (`libllama.so`, `libggml.so`, `libggml-base.so`, `libggml-cpu.so`) into `app/src/main/jniLibs/arm64-v8a/`. OpenMP is disabled (`-DGGML_OPENMP=OFF`): ggml's default ON links the build-machine-only clang-resource-dir `libomp.so` as a `DT_NEEDED` dependency — not an Android system library and never packaged — which would make the libraries unloadable on-device; ggml-cpu uses its own pthread threadpool instead (revisit in issue 16 if inference throughput demands OpenMP).
- **Prebuilt libraries are committed** so a plain `./gradlew assembleDebug` works without the cross-build; re-run the script after any llama.cpp update and commit the regenerated libraries.
- **kleb changes to upstream source:** none — the carried subset is byte-identical to the vendored commit.