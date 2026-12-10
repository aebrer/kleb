# kleb

An Android keyboard fork whose added layer stops autocorrect from replacing correctly typed words
with unwanted ones.

## Language

**Annoying replacement**:
Autocorrect replacing a **typed word** that was valid but uncommon with a more popular word the
user did not want, against their will. The core phenomenon kleb exists to prevent.

**Typed word**:
The word the user actually typed, before any autocorrect consideration.

**Suggested correction**:
The single replacement candidate autocorrect proposes for a **typed word**. The decision layer's
job is always **typed word** vs **suggested correction** — nothing wider.

**Veto**:
The decision that a **suggested correction** is *not* appropriate, so the **typed word** stands.
MVP scope is veto only; reranking candidates is not veto.

**System 1 decision model** (the decision model, the layer):
The fast, cheap judgment layer that decides veto-or-accept once per word boundary, at word-commit
time, using the surrounding context. Named for intuitive judgment, not deliberation.
_Avoid_: "the LLM" (implementation, not role), autocorrect (the layer sits *on top of* it).

**Default weights**:
The model bundled with the app so it works with zero configuration. Separately licensed from the
keyboard code; users may substitute their own.