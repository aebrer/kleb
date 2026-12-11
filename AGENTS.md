## Agent skills

### Issue tracker

Issues live in GitHub Issues for aebrer/kleb via the `gh` CLI: wayfinder plans on decision tickets there; the mach6 workflow implements each decided issue. See `docs/agents/issue-tracker.md`.

### Domain docs

Single-context layout: root `GLOSSARY.md` + `docs/adr/`. See `docs/agents/domain.md`.

## CI time budget

- Hard budget: the unit-test step must pass in **under 6 minutes** wall-clock (Gradle startup, configuration, compilation, and test execution — not just test time). Enforced by `timeout-minutes: 6` on the test step in `.github/workflows/ci.yml`: over budget the step is killed and CI fails. Drew, 2026-12-11 — 30-minute CI is unacceptable by any standard.
- Blowing the budget is a pipeline defect, not a cost of doing business. Fix the pipeline: keep the caches warm (Gradle dependencies + local build cache via setup-gradle, Robolectric jars via actions/cache), keep the suite lean, parallelize where possible. Never raise the budget or weaken the gate to get green — budget changes require Drew's approval.
- Cold runs (empty caches) can legitimately exceed the budget on their first pass; the bar is that warm runs stay under it. A warm run over budget is a regression — fix it before merging.