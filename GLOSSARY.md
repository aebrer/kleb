# kleb

An Android keyboard fork whose added layer undoes autocorrect when it replaces a correctly typed
word with an unwanted one.

## Language

**Annoying replacement**:
Autocorrect replacing a **typed word** that was valid but uncommon with a more popular word the
user did not want, against their will. The core phenomenon kleb exists to reverse — its false
positives are exactly what kleb undoes.

**Typed word**:
The word the user actually typed, before any autocorrect consideration.

**Suggested correction**:
The single replacement autocorrect commits in place of a **typed word**. The undo layer's job is
always **typed word** vs **suggested correction** — nothing wider.

**Undo** (the revert):
kleb deciding that autocorrect's swap of a **typed word** for a **suggested correction** was wrong,
and restoring the **typed word** afterward. The mission is reducing these false positives. MVP
scope is undo only — no reranking, no other corrections.
_Avoid_: "veto" — the earlier framing (blocking the swap at commit) is wrong; kleb reverts after
the fact.

**System 1 decision model** (the decision model, the layer):
The fast, cheap judgment layer that decides whether an autocorrect swap was wrong. It judges after
the swap, as surrounding context arrives (including the words that follow) — not at the moment of
the swap. Named for intuitive judgment, not deliberation.
_Avoid_: "the LLM" (implementation, not role), autocorrect (the layer sits *on top of* it).

**Default weights**:
The model bundled with the app so it works with zero configuration. Separately licensed from the
keyboard code; users may substitute their own.