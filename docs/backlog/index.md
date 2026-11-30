# Backlog index — where the rules live

Read only what your task needs. This maps topics to files; open the one your task touches, not all of them.

- **Rules true for every pet project** — workflow, decisions, one-rule-one-place, no float for money/measures,
  domain framework-free, contract-first, tests, servers, don'ts: `docs/backlog/shared-rules.md`.
- **This repo's own rules** — what it is, its layers, its secrets, its look: `CLAUDE.md`.
- **The cloud backlog run** — the roles, the two-stage review gate, the guard, protected paths: `docs/backlog/README.md`.
- **Your task** — paths, verify, expect: `docs/backlog/QUEUE.md` (`python3 scripts/backlog/backlog.py show <id>`).
- **Stop rule & parking**: `docs/backlog/prompts/executor.md` (the "size guard" and "PARK" sections).
- **Decisions / ADRs**: `DECISIONS.md`, or `docs/adr/` where the repo uses ADRs (never edit an Accepted one — supersede it).
