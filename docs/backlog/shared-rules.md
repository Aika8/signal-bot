<!-- GENERATED from knowledge/agent-shared-rules.md in the pet-projects vault by tools/sync-shared-rules.sh.
     Do NOT edit this copy — edit the source in the vault and re-run the sync. -->

# Shared rules for agents — all pet projects

**This is the single source of truth.** `tools/sync-shared-rules.sh` (in this vault) copies it into each pet repo as
`docs/backlog/shared-rules.md`. Edit it here and re-sync; never edit the copy inside a repo. These are the rules true
for **every** pet project — each repo's own `CLAUDE.md` adds its specifics (its layers, its look, its secrets, which
of the conditional forms below it uses).

Tasks never span repositories: each repo is a separate clone with its own `QUEUE.md`; `paths` limits a task to files
inside that one repo.

## Workflow
- Agents commit and push to `claude/*` branches and open PRs without asking. **Only `.github/workflows/automerge.yml`
  merges a PR**, after green CI and an independent review. While `docs/backlog/UNATTENDED` exists, nothing else
  touches `main`. The cloud backlog run is described in `docs/backlog/README.md`.
- A costly-to-reverse decision is **written down before the code** — as an ADR (`docs/adr/`, template
  `0000-template.md`; never edit an Accepted ADR, supersede it) in repos that use ADRs, otherwise as a `D-NNN` entry
  in `DECISIONS.md`. Small behaviour choices go to `DECISIONS.md`. (Which form this repo uses: see its `CLAUDE.md`.)

## Code
- **One business rule lives in one place.** If an implementation of the rule exists, use it; if it looks wrong, do
  not write a second one next to it — say so and stop (propose a refactor, don't fork the rule).
- The domain/engine layer is **framework-free and deterministic**: no Spring, no I/O, no clock calls
  (`Instant.now()`); time and ids come in as parameters.
- **Never use floating point (`double`/`float`) for money or for any value that is compared or summed.** Use the
  repo's chosen exact type — integer minor units, integer millimetres, or `BigDecimal` — and use it consistently.
- Where the repo exposes a contract (`api/*.yaml`), contract changes go **there first**; generated clients are never
  hand-edited.
- A class implementing a named design pattern starts with `Pattern: <name> — <why>. See docs/adr/NNNN-….md`, in repos
  that follow that convention. Don't annotate trivial code.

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
