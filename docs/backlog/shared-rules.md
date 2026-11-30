<!-- GENERATED from knowledge/agent-shared-rules.md in the pet-projects vault by tools/sync-shared-rules.sh.
     Do NOT edit this copy — edit the source in the vault and re-run the sync. -->

# Shared rules for agents — all pet projects

**This is the single source of truth.** `tools/sync-shared-rules.sh` (in this vault) copies it into each pet repo as
`docs/backlog/shared-rules.md`. Edit it here and re-sync; never edit the copy inside a repo. These are the rules true
for **every** pet project — each repo's own `CLAUDE.md` adds only its specifics (its layers, its look, its secrets).

Tasks never span repositories: each repo is a separate clone with its own `QUEUE.md`; `paths` limits a task to files
inside that one repo.

## Workflow
- Agents commit and push to `claude/*` branches and open PRs without asking. **Only `.github/workflows/automerge.yml`
  merges a PR**, after green CI and an independent review. While `docs/backlog/UNATTENDED` exists, nothing else
  touches `main`. The cloud backlog run is described in `docs/backlog/README.md`.
- Costly-to-reverse decisions get an ADR (`docs/adr/0000-template.md`) **before** the code. Never edit an Accepted
  ADR; supersede it. Small behaviour choices go to `DECISIONS.md`.

## Code
- **One business rule lives in one place.** If an implementation of the rule exists, use it; if it looks wrong, do
  not write a second one next to it — say so and stop (propose a refactor, don't fork the rule).
- The domain/engine layer is **framework-free and deterministic**: no Spring, no I/O, no clock calls
  (`Instant.now()`); time and ids come in as parameters.
- Money and measured quantities are **integers** (minor currency units, millimetres, …); never floating point for a
  value that is compared or summed.
- Contract changes go to the contract (`api/*.yaml`) **first**; generated clients are never hand-edited.
- A class implementing a named pattern starts with `Pattern: <name> — <why>. See docs/adr/NNNN-….md`. Don't annotate
  trivial code.

## Tests
- **Existing tests are never changed or deleted** to get green; new behaviour gets new test files.
- What a linter / ArchUnit / a contract test can check is checked **there**, not by eye.

## Servers
- An agent that needs a running server starts its own on another port with an in-memory journal, never the
  operator's default port, and **stops it** (and checks nothing of its is left) before finishing.

## Don'ts
- **No AI-attribution** in commits or PR descriptions (no `Co-Authored-By: Claude`, no "Generated with …" line).
- No real money, credentials, secrets, KYC, or real bank/brand look or names.
- No investment advice in assistant-facing output.
