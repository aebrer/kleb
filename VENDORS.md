# Vendored upstream: HeliBoard

kleb's keyboard base is a fork of **HeliBoard**, vendored into this repo (issue 15).

- **Upstream:** https://github.com/HeliBorg/HeliBoard (formerly Helium314/HeliBoard)
- **Vendored commit:** `106386356f0ff5b13ab6617bca4d1cea4d9513e6` (branch `main`), vendored 2026-12-10
- **Method:** one-time source copy (not `git subtree`); upstream commit history is not carried in kleb's git history.
- **License:** HeliBoard is GPL-3.0; kleb is a derivative work and is therefore GPL-3.0. Upstream component licenses are preserved verbatim: `LICENSE` (GPL-3.0), `LICENSE-Apache-2.0`, `LICENSE-CC-BY-SA-4.0`. Upstream `AI_USAGE.md` and `CONTRIBUTING.md` are retained.
- **kleb changes so far:** rebrand (applicationId `io.github.aebrer.kleb`, app/IME label "kleb", version 0.0.1), NDK version repin to the installed toolchain, and the build-skeleton work tracked in issue 15. The undo layer (kleb's purpose) is not yet added.