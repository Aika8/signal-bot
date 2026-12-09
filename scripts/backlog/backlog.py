#!/usr/bin/env python3
"""The backlog run's rules as code: which task is next, which paths a PR may touch, which proposals enter the
queue, when a PR is merged. Agents call it; GitHub Actions call it; nobody has to trust a prompt for these rules.
See docs/backlog/README.md. Standard library only (runs in the cloud VM and on ubuntu-latest as is).

A copy of learning-exchange's scripts/backlog/backlog.py (DECISIONS.md, "Cloud run setup"): the logic is the same
and its tests are the same file; signal-bot differs only in the repository name, the signal-bot rows added to
PROTECTED / APPEND_ONLY / INTAKE_DENY, and the task field `rewrites` (tested in test_backlog_signalbot.py).
The learning-exchange rows (game3d, clients, Makefile, ADRs) are kept on purpose: they match nothing here and keep
the shared tests valid until the two copies become one library.

Pattern: Policy as code — the merge gate and the path rules live in one tested module, not in prompts.

Commands
  lint                         check docs/backlog/QUEUE.md (format, ids, depends, description size)
  show ID                      print one task
  next [--state FILE]          print the next ready task (state from GitHub via `gh api`, or a JSON file)
  paused                       exit 0 when docs/backlog/PAUSE exists (agents stop), 1 otherwise
  check-paths --branch B (--base REF | --files FILE)
                               exit 0 when the PR's changed files are allowed for its branch, 1 with reasons
  intake [--date YYYY-MM-DD]   move the small, checkable proposals of that day into QUEUE.md (no daily cap)
  automerge [--dry-run]        merge every open agent PR that passed all gates (GitHub Actions only)
  plan                         the executor's move for this run: PAUSED | PARK | FIX | REBASE | CI-RED |
                               WIP-LIMIT | NOTHING | NEW <task>
  review-queue                 the reviewer's move: PAUSED | REVIEW #n … | NOTHING
  prod-changes [--base REF]    changed non-test, non-doc files (the reviewer's "tests in a vacuum" check)
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
QUEUE = Path("docs/backlog/QUEUE.md")
PAUSE = Path("docs/backlog/PAUSE")
PROPOSALS_DIR = Path("docs/backlog/proposals")
INTAKE_LOG = Path("docs/backlog/intake-log.md")
DEFAULT_REPO = "Aika8/signal-bot"
MAX_DESCRIPTION_CHARS = 6000  # ≈ 1500 tokens
MAX_OPEN_AGENT_PRS = 3

# Nobody but Aika changes these (an agent PR touching one is not merged, whatever its task says).
PROTECTED = [
    ".github/**",
    "Makefile",
    "**/CLAUDE.md",
    "CLAUDE.md",
    "scripts/backlog/**",
    "scripts/cloud/**",
    "docs/backlog/README.md",
    "docs/backlog/QUEUE.md",
    "docs/backlog/PROPOSALS.md",
    "docs/backlog/QUESTIONS-BEFORE-LEAVE.md",
    "docs/backlog/prompts/**",
    "docs/backlog/PAUSE",
    "docs/backlog/intake-log.md",
    "docs/backlog/TECH-DEBT.md",
    "docs/backlog/experience/README.md",
    "gradle/wrapper/**",
    "docs/adr/0000-template.md",
    "gradlew",
    "gradlew.bat",
    ".env*",
    "**/.env*",
    ".claude/**",
    "**/.claude/**",
    ".mcp.json",
    "**/AGENTS.md",
    "settings.gradle",
    "gradle.properties",
    "**/gradle.properties",
    "docs/backlog/UNATTENDED",
    # signal-bot
    "adapter-broker-private/**",      # private module, never in this repository
    "portfolio.yml",                  # real holdings, git-ignored
    ".gitignore",
    "settings.gradle.kts",
    "build.gradle.kts",
    "**/build.gradle.kts",            # dependencies and test configuration: Aika's
    "docker-compose.yml",
]
# The look of the game is checked by eye against Aika's sheets; no cloud agent touches it.
# In game3d the look is built in code too, so all of game3d is visual except tests, tools and pure logic.
VISUAL = [
    "game3d/**",
    "docs/design/concepts/**",
    "docs/design/README.md",
    "docs/adr/*-game3d-*.md",
]
NOT_VISUAL = [
    "game3d/tests/**",
    "game3d/tools/**",
    "game3d/scripts/core/**",
    "game3d/scripts/sim_clock.gd",
    "game3d/i18n/**",   # words, not look; copy changes are logged in DECISIONS.md as drafts for Aika
]
# Proposals from the analyst/user runs may not reach build or test configuration (code would merge a test exclusion).
INTAKE_DENY = [
    "**/build.gradle",
    "build.gradle",
    "**/package.json",
    "**/package-lock.json",
    "**/*.config.*",
    "**/tsconfig*.json",
    "docs/adr/**",
    "api/**",
    "**/build.gradle.kts",
    "**/db/migration/**",
]
# Tests and quality gates of earlier work: new files may be added, existing ones are never changed or removed.
APPEND_ONLY = [
    "**/src/test/**",
    "clients/*/test/**",
    "clients/*/e2e/**",
    "clients/**/*.test.ts",
    "clients/**/*.test.tsx",
    "clients/**/*.test.mjs",
    "game/tests/**",
    "game3d/tests/**",
    "**/quality-gates/**",
    "**/test_*.py",
    "scripts/docs/check_*.py",
    "docs/backlog/tech-debt/**",
    "docs/backlog/experience/**",
    # signal-bot: an applied Flyway migration is never edited (checksums); a change is a new V<n> file
    "**/db/migration/**",
]
# Every task PR may add these (new files only — APPEND_ONLY covers the two folders).
ALWAYS_ALLOWED_FOR_TASKS = ["DECISIONS.md", "docs/backlog/tech-debt/*.md", "docs/backlog/experience/*.md"]
SKIP_MARKERS = re.compile(r"@Disabled|@Ignore|\btest\.skip\(|\bit\.skip\(|\bdescribe\.skip\(|\btest\.todo\(|"
                          r"\bpending\(|assumeTrue\(false|\bskip\s*:\s*true|func\s+skip_", re.I)
ADR_FILE = re.compile(r"^docs/adr/\d{4}-.*\.md$")


# ---------------------------------------------------------------- globs

def glob_re(pattern: str) -> re.Pattern:
    out, i = "", 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out += "(?:.*/)?"; i += 3
        elif pattern.startswith("**", i):
            out += ".*"; i += 2
        elif pattern[i] == "*":
            out += "[^/]*"; i += 1
        elif pattern[i] == "?":
            out += "[^/]"; i += 1
        else:
            out += re.escape(pattern[i]); i += 1
    return re.compile("^" + out + "$")


def matches(path: str, patterns: list[str]) -> bool:
    return any(glob_re(p).match(path) for p in patterns)


def narrow(path: str) -> bool:
    """A proposal's glob names at least two folders before any wildcard: `backend/app/**` yes, `backend/**` no."""
    head = re.split(r"[*?]", path, 1)[0]
    return head == path or head.count("/") >= 2


def is_production(path: str) -> bool:
    """Code whose behaviour tests pin: not a test, not docs, not the backlog's own files.
    signal-bot: a Flyway migration is production (it is append-only, but the tests pin what it creates)."""
    if matches(path, ["**/db/migration/**"]):
        return True
    return not (matches(path, APPEND_ONLY) or path.endswith(".md") or path.startswith("docs/")
                or matches(path, ["**/*.gd.uid", "**/test_*.py"]))


def visual(path: str) -> bool:
    return matches(path, VISUAL) and not matches(path, NOT_VISUAL)


# ---------------------------------------------------------------- queue

@dataclass
class Task:
    id: str
    title: str
    fields: dict = field(default_factory=dict)
    description: str = ""
    line: int = 0

    @property
    def status(self) -> str:
        return self.fields.get("status", "todo")

    @property
    def depends(self) -> list[str]:
        raw = self.fields.get("depends", "")
        return [d.strip() for d in re.split(r"[,\s]+", raw) if re.match(r"^[A-Z]+-[\w-]+$", d.strip())]

    @property
    def paths(self) -> list[str]:
        return re.findall(r"`([^`]+)`", self.fields.get("paths", ""))

    @property
    def needs(self) -> list[str]:
        return [n.strip() for n in self.fields.get("needs", "").split(",") if n.strip()]

    @property
    def rewrites(self) -> list[str]:
        """signal-bot: existing test files this task may modify (not remove) because it changes the behaviour they
        pin, on Aika's word (an approved DECISIONS.md entry). Only tasks in QUEUE.md have it; intake never copies it."""
        return re.findall(r"`([^`]+)`", self.fields.get("rewrites", ""))

    @property
    def replaces(self) -> str:
        """signal-bot: the parked task whose question this task carries out (set by intake from a summary proposal);
        when this task is done, the replaced one counts as done, so its dependents are unblocked."""
        m = re.match(r"^([A-Z]+-[\w-]+)$", self.fields.get("replaces", "").strip())
        return m.group(1) if m else ""

    @property
    def branch(self) -> str:
        return "claude/" + self.id.lower()

    def text(self) -> str:
        head = f"### {self.id} — {self.title}\n" + "".join(f"- {k}: {v}\n" for k, v in self.fields.items())
        return head + "\n" + self.description.strip() + "\n"


TASK_HEAD = re.compile(r"^### ([A-Z]+-[\w-]+) — (.+)$")
FIELD = re.compile(r"^- ([a-z]+): (.*)$")
REQUIRED = ["status", "size", "paths", "verify", "expect"]
STATUSES = {"todo", "waiting", "done", "dropped"}
TOOLS = {"godot", "docker"}  # tools the cloud image may lack; a task that needs a missing one is not picked


def parse_tasks(text: str) -> list[Task]:
    tasks: list[Task] = []
    cur: Task | None = None
    in_fields = False
    for n, line in enumerate(text.splitlines(), 1):
        m = TASK_HEAD.match(line)
        if m:
            cur = Task(m.group(1), m.group(2).strip(), line=n)
            tasks.append(cur)
            in_fields = True
            continue
        if cur is None:
            continue
        if line.startswith("## ") or line.startswith("# "):
            cur = None
            continue
        f = FIELD.match(line)
        if in_fields and f:
            cur.fields[f.group(1)] = f.group(2).strip()
            continue
        if in_fields and line.strip() == "":
            in_fields = False
            continue
        in_fields = False
        cur.description += line + "\n"
    return tasks


def lint(tasks: list[Task]) -> list[str]:
    errors, seen = [], set()
    ids = {t.id for t in tasks}
    for t in tasks:
        where = f"{t.id} (line {t.line})"
        if t.id in seen:
            errors.append(f"{where}: duplicate id")
        seen.add(t.id)
        for r in REQUIRED:
            if not t.fields.get(r):
                errors.append(f"{where}: missing '{r}'")
        if t.status not in STATUSES:
            errors.append(f"{where}: status '{t.status}' not in {sorted(STATUSES)}")
        if t.status == "waiting" and not t.fields.get("waits"):
            errors.append(f"{where}: a waiting task says what it waits for in 'waits'")
        for d in t.depends:
            if d not in ids:
                errors.append(f"{where}: depends on unknown {d}")
        if t.fields.get("replaces") and t.replaces not in ids:
            errors.append(f"{where}: replaces unknown {t.fields.get('replaces')}")
        if len(t.description) > MAX_DESCRIPTION_CHARS:
            errors.append(f"{where}: description {len(t.description)} chars > {MAX_DESCRIPTION_CHARS}")
        if not t.description.strip():
            errors.append(f"{where}: empty description")
        if not t.paths:
            errors.append(f"{where}: no paths in backticks")
        for p in t.paths:
            if matches(p, PROTECTED) or visual(p):
                errors.append(f"{where}: path {p} is protected or visual")
        if not re.search(r"`[^`]+`", t.fields.get("verify", "")):
            errors.append(f"{where}: verify must hold a command in backticks")
        if t.fields.get("priority") and t.fields["priority"] not in PRIORITIES:
            errors.append(f"{where}: priority '{t.fields['priority']}' not in {sorted(PRIORITIES)}")
        for n in t.needs:
            if n not in TOOLS:
                errors.append(f"{where}: needs '{n}' is not one of {sorted(TOOLS)}")
        for r in t.rewrites:
            if not matches(r, t.paths):
                errors.append(f"{where}: rewrites {r} is not inside the task's paths")
            if not matches(r, APPEND_ONLY) or any(ch in r for ch in "*?"):
                errors.append(f"{where}: rewrites {r} must name one existing test file, no wildcards")
    return errors


def load_tasks(root: Path = ROOT) -> list[Task]:
    return parse_tasks((root / QUEUE).read_text(encoding="utf-8"))


# ---------------------------------------------------------------- GitHub state

def repo_slug() -> str:
    if os.environ.get("GITHUB_REPOSITORY"):
        return os.environ["GITHUB_REPOSITORY"]
    try:
        url = subprocess.run(["git", "-C", str(ROOT), "remote", "get-url", "origin"],
                             capture_output=True, text=True, check=True).stdout.strip()
        m = re.search(r"([\w.-]+)/([\w.-]+?)(?:\.git)?/?$", url)
        if m:
            return f"{m.group(1)}/{m.group(2)}"
    except Exception:
        pass
    return DEFAULT_REPO


def gh(*args: str, method: str = "GET", fields: dict | None = None, paginate: bool = False):
    cmd = ["gh", "api", "-X", method]
    if paginate:
        cmd.append("--paginate")
    for k, v in (fields or {}).items():
        cmd += ["-f" if isinstance(v, str) else "-F", f"{k}={json.dumps(v) if isinstance(v, bool) else v}"]
    cmd += list(args)
    out = subprocess.run(cmd, capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(f"gh api {' '.join(args)}: {out.stderr.strip() or out.stdout.strip()}")
    if not out.stdout.strip():
        return None
    if paginate:  # --paginate prints one JSON array per page, back to back
        items, dec, s, i = [], json.JSONDecoder(), out.stdout, 0
        while i < len(s):
            while i < len(s) and s[i].isspace():
                i += 1
            if i >= len(s):
                break
            page, i = dec.raw_decode(s, i)
            items.extend(page if isinstance(page, list) else [page])
        return items
    return json.loads(out.stdout)


STALE_BRANCH_HOURS = 3


def fetch_state(repo: str, tasks: list[Task] | None = None) -> dict:
    prs = gh(f"repos/{repo}/pulls?state=all&per_page=100", paginate=True) or []
    parked = gh(f"repos/{repo}/issues?state=open&labels=parked&per_page=100", paginate=True) or []
    with_pr = {p["head"]["ref"] for p in prs}
    branches = {}
    for b in gh(f"repos/{repo}/branches?per_page=100", paginate=True) or []:
        name = b["name"]
        if name.startswith("claude/") and name not in with_pr and tasks and any(t.branch == name for t in tasks):
            c = gh(f"repos/{repo}/commits/{b['commit']['sha']}")
            branches[name] = c["commit"]["committer"]["date"]
    return {
        "branches": branches,
        "prs": [{"number": p["number"], "head": p["head"]["ref"], "state": p["state"],
                 "merged": bool(p.get("merged_at")), "labels": [l["name"] for l in p.get("labels", [])],
                 "draft": p.get("draft", False)} for p in prs],
        "parked_issues": [i["title"] for i in parked if "pull_request" not in i],
    }


def task_states(tasks: list[Task], state: dict) -> dict[str, str]:
    """done | open | parked | ready | blocked | waiting | dropped for each task."""
    by_branch: dict[str, list[dict]] = {}
    for p in state.get("prs", []):
        by_branch.setdefault(p["head"], []).append(p)
    parked_ids = {m.group(1) for t in state.get("parked_issues", [])
                  for m in [re.search(r"\b([A-Z]+-[\w-]+)\b", t)] if m}
    out: dict[str, str] = {}
    for t in tasks:
        prs = by_branch.get(t.branch, [])
        if t.status == "done" or any(p["merged"] for p in prs):
            out[t.id] = "done"
        elif t.status in ("dropped", "waiting"):
            out[t.id] = t.status
        elif t.id in parked_ids or any("parked" in p["labels"] for p in prs):
            out[t.id] = "parked"
        elif any(p["state"] == "open" for p in prs):
            out[t.id] = "open"
        elif t.branch in state.get("branches", {}) and _fresh(state["branches"][t.branch], state.get("now")):
            out[t.id] = "open"  # a run started it (pushed the branch) and has not opened its PR yet
        else:
            out[t.id] = "pending"
    for t in tasks:  # signal-bot: a done task that replaces a parked one closes it
        if out[t.id] == "done" and t.replaces and out.get(t.replaces) in ("parked", "pending", "open"):
            out[t.replaces] = "done"
    for t in tasks:
        if out[t.id] == "pending":
            out[t.id] = "ready" if all(out.get(d) == "done" for d in t.depends) else "blocked"
    return out


def _fresh(iso: str, now: str | None) -> bool:
    t = dt.datetime.fromisoformat(iso.replace("Z", "+00:00"))
    n = dt.datetime.fromisoformat(now.replace("Z", "+00:00")) if now else dt.datetime.now(dt.timezone.utc)
    return (n - t) < dt.timedelta(hours=STALE_BRANCH_HOURS)


def tool_available(name: str) -> bool:
    import shutil
    if not shutil.which(name):
        return False
    if name == "docker":
        return subprocess.run(["docker", "info"], capture_output=True).returncode == 0
    return True


def next_task(tasks: list[Task], state: dict, has_tool=tool_available) -> Task | None:
    """The first ready task in file order — but a ready `priority: bug` task always comes first."""
    st = task_states(tasks, state)
    ready = [t for t in tasks if st[t.id] == "ready" and all(has_tool(n) for n in t.needs)]
    return next((t for t in ready if t.fields.get("priority") == "bug"), None) or (ready[0] if ready else None)


def open_agent_prs(state: dict) -> list[dict]:
    return [p for p in state.get("prs", []) if p["state"] == "open" and p["head"].startswith("claude/")
            and "parked" not in p["labels"]]


# ---------------------------------------------------------------- paths

@dataclass
class Change:
    status: str  # added | modified | removed | renamed
    path: str
    previous: str | None = None
    added_text: str = ""


def branch_kind(branch: str, tasks: list[Task]) -> tuple[str, Task | None]:
    for t in tasks:
        if branch == t.branch:
            return "task", t
    if re.match(r"^claude/proposals-(analyst|user)-\d{4}-\d{2}-\d{2}$", branch):
        return "proposals", None
    if re.match(r"^claude/summary-\d{4}-\d{2}-\d{2}$", branch):
        return "summary", None
    return "unknown", None


def adr_is_open(path: str, root: Path) -> bool:
    """An ADR may be edited only while it is Proposed (CLAUDE.md: never edit an Accepted ADR)."""
    f = root / path
    if not f.exists():
        return True
    head = f.read_text(encoding="utf-8")[:2000]
    m = re.search(r"(?im)^\s*(?:[-*]\s*)?\**status\**\s*:?\**\s*:?\s*\**\s*([A-Za-z]+)", head)
    return bool(m) and m.group(1).lower() == "proposed"


def check_paths(branch: str, changes: list[Change], tasks: list[Task], root: Path = ROOT) -> list[str]:
    kind, task = branch_kind(branch, tasks)
    problems: list[str] = []
    if kind == "unknown":
        return [f"branch {branch} is not an agent branch of a queued task, proposals or summary"]
    if not changes:
        return ["the PR changes nothing"]
    for c in changes:
        paths = [c.path] + ([c.previous] if c.previous else [])
        for p in paths:
            if matches(p, PROTECTED):
                problems.append(f"{p}: protected (only Aika changes it)")
            if visual(p):
                problems.append(f"{p}: the game's look is not changed by cloud agents")
            if c.status != "added" and matches(p, APPEND_ONLY) and not (
                    kind == "task" and c.status == "modified" and p in task.rewrites):
                problems.append(f"{p}: an existing test or quality gate is {c.status}; add a new file instead")
            if c.status != "added" and ADR_FILE.match(p) and not adr_is_open(p, root):
                problems.append(f"{p}: an accepted ADR is never edited; supersede it with a new ADR")
        if c.status == "added" and matches(c.path, APPEND_ONLY) and SKIP_MARKERS.search(c.added_text):
            problems.append(f"{c.path}: a new test file skips or disables tests")
        if kind == "task":
            own = c.path[:-4] if c.path.endswith(".gd.uid") else c.path  # Godot's id file next to an allowed script
            if not matches(own, task.paths + ALWAYS_ALLOWED_FOR_TASKS):
                problems.append(f"{c.path}: outside the paths of {task.id} ({', '.join(task.paths)})")
        elif kind == "proposals":
            role, day = re.match(r"^claude/proposals-(\w+)-(.+)$", branch).groups()
            if not (c.status == "added" and c.path == f"{PROPOSALS_DIR}/{day}-{role}.md"):
                problems.append(f"{c.path}: a proposals PR adds only {PROPOSALS_DIR}/{day}-{role}.md")
        elif kind == "summary":
            day = branch.rsplit("-", 3)[-3:]
            want = f"docs/backlog/summaries/{'-'.join(day)}.md"
            # signal-bot ("nothing waits for Aika"): the summary also decides parked questions, as a new proposals
            # file that intake turns into the task doing the chosen option (that task, reviewed, writes DECISIONS.md).
            decided = c.status == "added" and re.match(
                r"^docs/backlog/proposals/\d{4}-\d{2}-\d{2}-summary\.md$", c.path)
            if c.path != want and not decided:
                problems.append(f"{c.path}: a summary PR changes only {want} and adds "
                                f"docs/backlog/proposals/<date>-summary.md")
    return sorted(set(problems))


def changes_from_git(base: str) -> list[Change]:
    out = subprocess.run(["git", "-C", str(ROOT), "diff", "--name-status", "-M", f"{base}...HEAD"],
                         capture_output=True, text=True, check=True).stdout
    changes = []
    for line in out.splitlines():
        parts = line.split("\t")
        code = parts[0][0]
        if code == "R":
            changes.append(Change("renamed", parts[2], parts[1]))
        else:
            status = {"A": "added", "D": "removed"}.get(code, "modified")
            text = ""
            if status == "added":
                text = subprocess.run(["git", "-C", str(ROOT), "show", f"HEAD:{parts[1]}"],
                                      capture_output=True, text=True).stdout
            changes.append(Change(status, parts[1], None, text))
    return changes


def changes_from_api(files: list[dict]) -> list[Change]:
    out = []
    for f in files:
        added = "\n".join(l[1:] for l in (f.get("patch") or "").splitlines() if l.startswith("+"))
        out.append(Change(f["status"] if f["status"] in ("added", "removed", "renamed") else "modified",
                          f["filename"], f.get("previous_filename"), added))
    return out


# ---------------------------------------------------------------- proposals → queue

PROPOSAL_HEAD = re.compile(r"^### (.+)$")


def parse_proposals(text: str) -> list[Task]:
    """A proposal looks like a task without an id: '### title', fields, description."""
    numbered, n = [], 0
    for line in text.splitlines():
        if PROPOSAL_HEAD.match(line) and not TASK_HEAD.match(line):
            n += 1
            numbered.append(f"### PROP-{n} — {PROPOSAL_HEAD.match(line).group(1)}")
        else:
            numbered.append(line)
    return parse_tasks("\n".join(numbered))


def proposal_problems(p: Task, existing: list[Task]) -> list[str]:
    probs = []
    if p.fields.get("size", "").upper() != "S":
        probs.append("not size S")
    for r in ("paths", "verify", "expect"):
        if not p.fields.get(r):
            probs.append(f"no {r}")
    if not re.search(r"`[^`]+`", p.fields.get("verify", "")):
        probs.append("verify has no command in backticks")
    for path in p.paths:
        if matches(path, PROTECTED) or visual(path) or matches(path, INTAKE_DENY):
            probs.append(f"path {path} is protected, visual, or build/test/contract configuration")
        if not narrow(path):
            probs.append(f"path {path} is not narrowed (a ** must sit at least two folders deep)")
    for d in re.split(r"[,\s]+", p.fields.get("depends", "")):
        if d and not any(t.id == d for t in existing):
            probs.append(f"depends on unknown {d}")
    for n in p.needs:
        if n not in TOOLS:
            probs.append(f"needs '{n}' unknown")
    if p.fields.get("replaces") and not any(t.id == p.replaces for t in existing):
        probs.append(f"replaces unknown {p.fields.get('replaces')}")
    if not p.paths:
        probs.append("no paths in backticks")
    if len(p.description) > MAX_DESCRIPTION_CHARS or not p.description.strip():
        probs.append("description empty or longer than ~1500 tokens")
    if any(t.title.strip().lower() == p.title.strip().lower() for t in existing):
        probs.append("same title as a queued task")
    return probs


TECH_DEBT_DIR = Path("docs/backlog/tech-debt")
PRIORITIES = {"bug", "normal"}


PROPOSAL_FILE = "[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]-*.md"
LOGGED_PROPOSAL = re.compile(r"(docs/backlog/proposals/\S+#\d+) «.*»(?:: (.*))?$")


def logged_proposals(log_text: str) -> set[str]:
    """Proposal sources the intake log already decided on (taken or not). One held back only by the daily cap is
    not decided: it is looked at again."""
    out = set()
    for line in log_text.splitlines():
        m = LOGGED_PROPOSAL.search(line)
        if m and "daily cap" not in (m.group(2) or ""):
            out.add(m.group(1))
    return out


def intake_candidates(day: str, root: Path, issues: list[dict], debt: bool = True, logged: set[str] | None = None):
    """Everything that may become a task, in one format (a proposal: `### title` + fields):
    every analyst/user/summary proposal the intake log has not decided on yet — whatever day its file is from, so a
    proposals PR merged days later is not lost —, every tech-debt file, every open `tech-debt` issue."""
    for f in sorted((root / PROPOSALS_DIR).glob(PROPOSAL_FILE)):
        for p in parse_proposals(f.read_text(encoding="utf-8")):
            src = f"{f.relative_to(root)}#{p.id.split('-')[1]}"
            if src not in (logged or set()):
                yield src, p
    if not debt:  # signal-bot: tech debt is not tied to a day; the workflow reads it on today's pass only
        return
    for f in sorted((root / TECH_DEBT_DIR).glob("*.md")):
        for p in parse_proposals(f.read_text(encoding="utf-8")):
            yield f"{f.relative_to(root)}#{p.id.split('-')[1]}", p
    for i in issues:
        for p in parse_proposals(scrub_attribution(i.get("body") or "")):
            yield f"issue#{i['number']}#{p.id.split('-')[1]}", p


def intake(day: str, root: Path = ROOT, issues: list[dict] | None = None,
           debt: bool = True) -> tuple[list[str], list[str]]:
    queue_file = root / QUEUE
    tasks = parse_tasks(queue_file.read_text(encoding="utf-8"))
    taken_sources = {t.fields.get("source") for t in tasks}
    already_today = sum(1 for t in tasks if t.fields.get("added") == day and t.fields.get("source"))
    log = root / INTAKE_LOG
    accepted, rejected, new_text = [], [], ""
    logged = logged_proposals(log.read_text(encoding="utf-8")) if log.exists() else set()
    for src, p in intake_candidates(day, root, issues or [], debt, logged=logged):
        if src in taken_sources:
            continue
        probs = proposal_problems(p, tasks)
        kind = (p.fields.get("kind") or "").split()[0] if p.fields.get("kind") else ""
        if kind and kind not in ("bug", "debt", "proposal"):
            probs.append(f"kind '{kind}' is not bug, debt or proposal")
        if probs:
            rejected.append(f"{src} «{p.title}»: {'; '.join(probs)}")
            continue
        new_id = f"AUTO-{day.replace('-', '')}-{already_today + len(accepted) + 1}"
        fields = {"status": "todo", "size": "S", "paths": p.fields["paths"],
                  "verify": p.fields["verify"], "expect": p.fields["expect"], "source": src, "added": day}
        if kind == "bug":
            fields["priority"] = "bug"   # behaviour bugs are picked before everything else (next_task)
        for extra in ("depends", "needs", "replaces"):
            if p.fields.get(extra):
                fields[extra] = p.fields[extra]
        t = Task(new_id, p.title, fields,
                 (f"Why: {p.fields['why']}\n\n" if p.fields.get("why") else "") + p.description)
        accepted.append(f"{new_id} ← {src} «{p.title}»")
        new_text += "\n" + t.text()
        tasks.append(t)
    if new_text:
        body = queue_file.read_text(encoding="utf-8").rstrip("\n") + "\n"
        if "## Added by intake" not in body:
            body += "\n## Added by intake\n\nAppended by `scripts/backlog/backlog.py intake` (signal-bot: no daily cap).\n"
        queue_file.write_text(body + new_text, encoding="utf-8")
    if accepted or rejected:
        prev = log.read_text(encoding="utf-8") if log.exists() else "# Intake log\n"
        # signal-bot: intake runs several times a day; log only lines the log does not hold yet (a rejected
        # proposal is seen again by every run and must not be logged — or committed — again).
        lines = [f"- accepted: {a}\n" for a in accepted] + [f"- left for Aika: {r}\n" for r in rejected]
        lines = [x for x in lines if x not in prev]
        if lines:
            heads = re.findall(r"^## (.+)$", prev, re.M)
            head = "" if heads and heads[-1].strip() == day else f"\n## {day}\n"
            log.write_text(prev.rstrip("\n") + "\n" + head + "".join(lines), encoding="utf-8")
    return accepted, rejected



TRUSTED_AUTHORS = {"OWNER", "MEMBER", "COLLABORATOR"}


def open_debt_issues(repo: str) -> list[dict]:
    """Open `tech-debt` issues written by the owner or collaborators (the runs act as Aika) — never by strangers."""
    items = gh(f"repos/{repo}/issues?state=open&labels=tech-debt&per_page=100", paginate=True) or []
    return [i for i in items if "pull_request" not in i and i.get("author_association", "OWNER") in TRUSTED_AUTHORS]


def issues_to_close(issues: list[dict], tasks: list[Task]) -> list[tuple[int, list[str]]]:
    """An issue is closed only when every proposal in it is already a task (in the pushed queue)."""
    by_source = {t.fields.get("source"): t.id for t in tasks if t.fields.get("source")}
    out = []
    for i in issues:
        props = parse_proposals(scrub_attribution(i.get("body") or ""))
        srcs = [f"issue#{i['number']}#{p.id.split('-')[1]}" for p in props]
        if srcs and all(s in by_source for s in srcs):
            out.append((i["number"], [by_source[s] for s in srcs]))
    return out


def close_taken_issues(repo: str, root: Path = ROOT) -> None:
    """After the queue commit is pushed: close each tech-debt issue all of whose proposals are tasks. Re-checked on
    every run, so an issue a failed run left open is closed by the next one; one bad issue never stops the others."""
    tasks = parse_tasks((root / QUEUE).read_text(encoding="utf-8"))
    for number, ids in issues_to_close(open_debt_issues(repo), tasks):
        try:
            gh(f"repos/{repo}/issues/{number}/comments", method="POST",
               fields={"body": f"Became task(s) {', '.join(ids)} in docs/backlog/QUEUE.md (intake)."})
            gh(f"repos/{repo}/issues/{number}", method="PATCH", fields={"state": "closed"})
        except RuntimeError as e:
            print(f"issue #{number}: not closed ({e}); the next intake run tries again")


# ---------------------------------------------------------------- attribution

ATTRIBUTION_LINE = re.compile(r"^[\W_]*Generated (by|with) \[?Claude Code.*$|^\s*Co-Authored-By:\s*Claude\b.*$", re.I)
# What the merge gate refuses (CLAUDE.md: no AI attribution in commits or PR descriptions).
ATTRIBUTION_ANY = re.compile(r"Generated (?:by|with) \[?Claude Code|Co-authored-by:\s*Claude\b", re.I)


def scrub_attribution(text: str) -> str:
    """Remove the AI-attribution footer the cloud's GitHub proxy appends (and a '---' rule right above it).
    CLAUDE.md: no AI attribution in commits or PRs."""
    lines = (text or "").split("\n")
    out: list[str] = []
    for line in lines:
        if ATTRIBUTION_LINE.match(line):
            while out and out[-1].strip() in ("", "---"):
                out.pop()
            continue
        out.append(line)
    return "\n".join(out).rstrip() + ("\n" if text and text.endswith("\n") else "")


def scrub_event(event_path: str, dry_run: bool = False) -> int:
    """GitHub Actions: clean the body of the PR or comment that fired the workflow, with GITHUB_TOKEN (not the proxy)."""
    ev = json.loads(Path(event_path).read_text())
    repo = repo_slug()
    if "comment" in ev:
        target, path = ev["comment"], f"repos/{repo}/issues/comments/{ev['comment']['id']}"
    elif "pull_request" in ev:
        target, path = ev["pull_request"], f"repos/{repo}/pulls/{ev['pull_request']['number']}"
    elif "issue" in ev:
        target, path = ev["issue"], f"repos/{repo}/issues/{ev['issue']['number']}"
    else:
        return 0
    body = target.get("body") or ""
    clean = scrub_attribution(body)
    if clean == body:
        print("no attribution"); return 0
    print("removing attribution")
    if not dry_run:
        gh(path, method="PATCH", fields={"body": clean})
    return 0


# ---------------------------------------------------------------- automerge (GitHub Actions)

# Jobs that are not CI: the automerge, wake, intake, guard and scrub jobs report check runs on the same commits.
AUX_CHECKS = {"merge", "reset-review", "wake-automerge", "intake", "guard", "scrub", "close-issues"}


def ci_state(runs: list[dict]) -> str:
    """green | red | pending | none (no `test` check run on this commit yet)."""
    if any(r["status"] == "completed" and r["conclusion"] in ("failure", "cancelled", "timed_out")
           for r in runs if r["name"] not in AUX_CHECKS):
        return "red"
    tests = [r for r in runs if r["name"] == "test"]
    if not tests:
        return "none"
    if any(r["status"] != "completed" for r in runs if r["name"] not in AUX_CHECKS):
        return "pending"   # e.g. the `game` job (GUT) still running while `test` is green
    latest = max(tests, key=lambda r: r.get("completed_at") or "")
    return "green" if latest["conclusion"] == "success" else "red"


def ci_green(repo: str, sha: str) -> str:
    return ci_state(gh(f"repos/{repo}/commits/{sha}/check-runs?per_page=100")["check_runs"])


def comment_once(repo: str, number: int, marker: str, body: str):
    comments = gh(f"repos/{repo}/issues/{number}/comments?per_page=100", paginate=True) or []
    if not any(marker in c.get("body", "") for c in comments):
        gh(f"repos/{repo}/issues/{number}/comments", method="POST", fields={"body": f"{body}\n\n{marker}"})


def add_label(repo: str, number: int, label: str):
    gh(f"repos/{repo}/issues/{number}/labels", method="POST", fields={"labels[]": label})


REVIEW_RE = re.compile(r"<!-- backlog-review (?:dim=(task|deep) )?round=(\d+) verdict=(pass|fail) sha=([0-9a-f]{7,40}) -->")


def last_review(bodies: list[str], dim: str = "task") -> tuple[str, str] | None:
    """(verdict, sha) of the latest reviewer marker of this dim, or None. A marker with no dim is 'task' (legacy)."""
    found = [m for b in bodies for m in REVIEW_RE.finditer(b) if (m.group(1) or "task") == dim]
    return (found[-1].group(3), found[-1].group(4)) if found else None


def is_main_update(c: dict) -> bool:
    """A merge of main into the branch made by GitHub itself (automerge's update-branch), verified."""
    return (len(c.get("parents", [])) == 2 and (c.get("committer") or {}).get("login") == "web-flow"
            and bool(c["commit"].get("verification", {}).get("verified"))
            and c["commit"]["message"].startswith("Merge branch 'main' into"))


def review_covers_head(repo: str, bodies: list[str], head: str, dim: str = "task", max_steps: int = 20) -> bool:
    """The latest review of this dim passed, and from the head back to the reviewed commit (first parents) there
    are only GitHub's own merges of main."""
    r = last_review(bodies, dim)
    if not r or r[0] != "pass":
        return False
    sha = head
    for _ in range(max_steps):
        if sha.startswith(r[1]) or r[1].startswith(sha):
            return True
        c = gh(f"repos/{repo}/commits/{sha}")
        if not is_main_update(c):
            return False
        sha = c["parents"][0]["sha"]
    return False


POLL_DELAY = 5
POLL_TRIES = 12


def wait_new_head(repo: str, n: int, old_sha: str) -> str | None:
    import time
    for _ in range(POLL_TRIES):
        time.sleep(POLL_DELAY)
        sha = gh(f"repos/{repo}/pulls/{n}")["head"]["sha"]
        if sha != old_sha:
            return sha
    return None


def attribution_left(repo: str, pr: dict, dry_run: bool, say) -> str | None:
    """Where AI attribution is still left in the PR (None: nowhere). A footer in the body is removed here first, so
    the gate refuses only what cannot be cleaned without the author: attribution in a commit message."""
    n, body = pr["number"], pr.get("body") or ""
    if ATTRIBUTION_ANY.search(body):
        clean = scrub_attribution(body)
        if not dry_run and not ATTRIBUTION_ANY.search(clean):
            gh(f"repos/{repo}/pulls/{n}", method="PATCH", fields={"body": clean})
            pr["body"] = clean
            say("removed the attribution footer from the PR body")
        if ATTRIBUTION_ANY.search(pr.get("body") or ""):
            return "in the PR body"
    commits = gh(f"repos/{repo}/pulls/{n}/commits?per_page=100", paginate=True) or []
    bad = [c["sha"][:7] for c in commits if ATTRIBUTION_ANY.search((c.get("commit") or {}).get("message") or "")]
    return f"in commit message(s) {', '.join(bad)}" if bad else None


SKIP = ("skip", 9)


def assess(repo: str, pr: dict, tasks: list[Task], dry_run: bool, say) -> tuple[str, int]:
    """Check every gate of one PR. Returns (verdict, rank):
    ready  — up to date with main, CI green, every gate holds: merge it;
    wait   — passes the gates, up to date, CI still running (or just dispatched): its result comes soon;
    behind — behind main and worth updating; rank orders the candidates (0 green and gated, 1 CI pending,
             2 red — a red PR behind main is usually red only because its branch predates a fix on main);
    skip   — nothing to do for automerge (with the reason said)."""
    n, branch, sha = pr["number"], pr["head"]["ref"], pr["head"]["sha"]
    labels = {l["name"] for l in pr.get("labels", [])}
    kind, task = branch_kind(branch, tasks)
    if kind == "unknown" or pr.get("draft"):
        say("not an agent PR, left alone"); return SKIP
    if ((pr["head"].get("repo") or {}).get("full_name") or repo) != repo:
        say("from a fork: never merged automatically"); return SKIP
    if labels & {"parked", "hold", "needs-fix", "blocked-paths", "needs-rebase"}:
        say(f"skipped: labels {sorted(labels)}"); return SKIP
    files = gh(f"repos/{repo}/pulls/{n}/files?per_page=100", paginate=True) or []
    problems = check_paths(branch, changes_from_api(files), tasks)
    if problems:
        say("paths not allowed: " + "; ".join(problems))
        if not dry_run:
            comment_once(repo, n, "<!-- backlog-paths -->",
                         "Not merged automatically, the PR touches paths it may not:\n" +
                         "\n".join(f"- {p}" for p in problems))
            add_label(repo, n, "blocked-paths")
        return SKIP
    where = attribution_left(repo, pr, dry_run, say)
    if where:
        say(f"AI attribution {where}: not merged")
        if not dry_run:
            comment_once(repo, n, "<!-- backlog-attribution -->",
                         f"Not merged automatically: AI attribution {where} (CLAUDE.md: no AI attribution in commits "
                         "or PR descriptions). Reword those commits and push again.")
        return SKIP
    cmp = gh(f"repos/{repo}/compare/main...{sha}")
    behind = cmp.get("behind_by", 0) > 0
    ci = ci_green(repo, sha)
    if behind and ci == "red":
        if is_main_update(gh(f"repos/{repo}/commits/{sha}") or {}):
            say("CI red on a branch already brought up to date with main: left for the executor"); return SKIP
        say(f"behind main by {cmp['behind_by']} and CI red: an update from main may cure it")
        return ("behind", 2)
    reviewed = True
    if kind == "task":
        if "review:pass" not in labels:
            reviewed = False
        else:
            comments = gh(f"repos/{repo}/issues/{n}/comments?per_page=100", paginate=True) or []
            bodies = [c.get("body", "") for c in comments]
            if not (review_covers_head(repo, bodies, sha, "task") and review_covers_head(repo, bodies, sha, "deep")):
                say("a review stage does not cover this commit: asking for a new review")
                if not dry_run:
                    for lab in ("review:pass", "review:task"):
                        gh(f"repos/{repo}/issues/{n}/labels/{lab}", method="DELETE")
                return SKIP
    if ci == "none":
        if behind and reviewed:
            say(f"behind main by {cmp['behind_by']}, no CI yet: the update runs it"); return ("behind", 1)
        say("no CI on the head commit: dispatching CI")   # the reviewer needs it too
        if not dry_run:
            gh(f"repos/{repo}/actions/workflows/ci.yml/dispatches", method="POST", fields={"ref": branch})
        return ("wait", 0) if reviewed and not behind else SKIP
    if not reviewed:
        say("waits for the independent review"); return SKIP
    if behind:
        say(f"behind main by {cmp['behind_by']}, CI {ci}: to be brought up to date")
        return ("behind", 0 if ci == "green" else 1)
    if ci == "pending":
        say("CI running on a branch up to date with main"); return ("wait", 0)
    if ci != "green":
        say(f"CI {ci}"); return SKIP
    say("all gates passed")
    return ("ready", 0)


def update_branch(repo: str, pr: dict, dry_run: bool, say) -> bool:
    """Bring the branch up to date with main and run CI on the new head. False on a conflict (then the label
    needs-rebase hands it to the executor)."""
    n, branch, sha = pr["number"], pr["head"]["ref"], pr["head"]["sha"]
    say("updating the branch from main and running CI on it")
    if dry_run:
        return True
    try:
        gh(f"repos/{repo}/pulls/{n}/update-branch", method="PUT", fields={"expected_head_sha": sha})
    except RuntimeError as e:
        say(f"update failed ({e}); the executor merges main into it")
        add_label(repo, n, "needs-rebase")
        return False
    # The update is asynchronous and starts no workflow: wait for the new head, then run CI on it.
    if wait_new_head(repo, n, sha):
        gh(f"repos/{repo}/actions/workflows/ci.yml/dispatches", method="POST", fields={"ref": branch})
    return True


def merge(repo: str, pr: dict, dry_run: bool, say) -> bool:
    n, sha = pr["number"], pr["head"]["sha"]
    say("merging")
    if dry_run:
        return False
    # The squash message is set here, so GitHub adds no Co-authored-by trailers of its own.
    gh(f"repos/{repo}/pulls/{n}/merge", method="PUT",
       fields={"merge_method": "squash", "sha": sha, "commit_title": f"{pr['title']} (#{n})",
               "commit_message": scrub_attribution(pr.get("body") or "") or pr["title"]})
    # Merges made with GITHUB_TOKEN start no workflow: run CI on main explicitly.
    gh(f"repos/{repo}/actions/workflows/ci.yml/dispatches", method="POST", fields={"ref": "main"})
    return True


def automerge_one(repo: str, pr: dict, tasks: list[Task], dry_run: bool, say) -> bool:
    """One PR on its own: merge it when ready, update it when behind. True when it was merged."""
    verdict, _ = assess(repo, pr, tasks, dry_run, say)
    if verdict == "ready":
        return merge(repo, pr, dry_run, say)
    if verdict == "behind":
        update_branch(repo, pr, dry_run, say)
    return False


def automerge(dry_run: bool = False) -> int:
    """One sweep. Pattern: merge train of one — at most one PR is merged and at most one is brought up to date with
    main per sweep. Updating every behind PR at once wastes all their CI runs but one: each merge puts the rest
    behind again. CI's last job starts the next sweep (ci.yml, `wake-automerge`), so the train moves every CI run."""
    repo = repo_slug()
    if (ROOT / PAUSE).exists():
        print("automerge: docs/backlog/PAUSE exists on main — nothing is merged")
        return 0
    tasks = load_tasks()
    prs = gh(f"repos/{repo}/pulls?state=open&base=main&per_page=100", paginate=True) or []
    looked = []
    for pr in sorted(prs, key=lambda p: p["number"]):
        say = lambda msg, pr=pr: print(f"#{pr['number']} {pr['head']['ref']}: {msg}")
        try:
            verdict, rank = assess(repo, pr, tasks, dry_run, say)
        except Exception as e:  # one bad PR never blocks the others
            say(f"error, skipped: {e}"); continue
        looked.append((pr, verdict, rank, say))
    merged = None
    for pr, verdict, _, say in looked:
        if verdict == "ready":
            try:
                if merge(repo, pr, dry_run, say):
                    merged = pr; break
            except Exception as e:
                say(f"merge failed, skipped: {e}")
    if merged:   # main moved: every other PR that was ready or being tested is behind now
        candidates = [(0 if v == "ready" else 1 if v == "wait" else r, pr, say)
                      for pr, v, r, say in looked if pr is not merged and v in ("ready", "wait", "behind")]
    elif any(v == "wait" for _, v, _, _ in looked):
        candidates = []
        print("a PR up to date with main is being tested: no other branch is updated until its CI ends")
    else:
        candidates = [(r, pr, say) for pr, v, r, say in looked if v == "behind"]
    for _, pr, say in sorted(candidates, key=lambda c: (c[0], c[1]["number"])):
        try:
            if update_branch(repo, pr, dry_run, say):
                break
        except Exception as e:   # the update may have gone through: no second one in this sweep
            say(f"error: {e}"); break
    if merged and os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as fh:
            fh.write("merged=true\n")   # the workflow then runs intake: a merged proposal or note enters the queue now
    return 0


# ---------------------------------------------------------------- what a run should do (agents call these)

FIX_MARK = "<!-- backlog-fix"
REVIEW_MARK = "<!-- backlog-review"
MAX_FIX_ROUNDS = 2


def pr_snapshot(repo: str, pr: dict) -> dict:
    comments = gh(f"repos/{repo}/issues/{pr['number']}/comments?per_page=100", paginate=True) or []
    bodies = [c.get("body", "") for c in comments]
    return {"number": pr["number"], "head": pr["head"]["ref"], "sha": pr["head"]["sha"],
            "labels": {l["name"] for l in pr.get("labels", [])}, "draft": pr.get("draft", False),
            "fixes": sum(FIX_MARK in b for b in bodies), "reviews": sum(REVIEW_MARK in b for b in bodies),
            "ci": ci_green(repo, pr["head"]["sha"])}


def decide_executor(prs: list[dict], tasks: list[Task], state: dict, has_tool=None) -> tuple[str, str]:
    """The executor's next move, in priority order: finish open PRs before starting anything new."""
    has_tool = has_tool or tool_available
    live = []
    for p in sorted(prs, key=lambda p: p["number"]):
        if p["draft"] or not p["head"].startswith("claude/") or branch_kind(p["head"], tasks)[0] == "unknown":
            continue
        if p["labels"] & {"parked", "hold", "blocked-paths"}:
            continue
        live.append(p)
        broken = "needs-fix" in p["labels"] or p["ci"] == "red"
        if broken and p["fixes"] >= MAX_FIX_ROUNDS:
            return "PARK", f"#{p['number']} {p['head']}: {p['fixes']} fix rounds used; label it parked, say why, stop"
        if "needs-fix" in p["labels"]:
            return "FIX", f"#{p['number']} {p['head']}: answer the reviewer's questions (fix round {p['fixes'] + 1})"
        if "needs-rebase" in p["labels"]:
            return "REBASE", f"#{p['number']} {p['head']}: merge origin/main into it, resolve, run verify, push"
        if p["ci"] == "red":
            return "CI-RED", f"#{p['number']} {p['head']}: CI is red; fix it (fix round {p['fixes'] + 1})"
    if len(live) >= MAX_OPEN_AGENT_PRS:
        return "WIP-LIMIT", f"{len(live)} agent PRs are open and waiting for review or CI; start nothing new"
    t = next_task(tasks, state, has_tool)
    if not t:
        return "NOTHING", "no task is ready (all done, open, parked, waiting, blocked or needing a missing tool)"
    return "NEW", t.id


def decide_reviewer(prs: list[dict], tasks: list[Task]) -> tuple[str, str]:
    for p in sorted(prs, key=lambda p: p["number"]):
        kind, task = branch_kind(p["head"], tasks)
        if kind != "task" or p["draft"]:
            continue
        if p["labels"] & {"review:pass", "needs-fix", "needs-rebase", "parked", "hold", "blocked-paths"}:
            continue
        if p["ci"] != "green":
            continue
        dim = "deep" if "review:task" in p["labels"] else "task"
        return "REVIEW", (f"#{p['number']} {p['head']} {task.id} dim={dim} round={p['reviews'] + 1} "
                          f"fixes={p['fixes']} sha={p['sha']}")
    return "NOTHING", "no green agent PR waits for a review"


# ---------------------------------------------------------------- CLI

def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("lint")
    s = sub.add_parser("show"); s.add_argument("id")
    s = sub.add_parser("next"); s.add_argument("--state")
    sub.add_parser("paused")
    s = sub.add_parser("check-paths"); s.add_argument("--branch", required=True)
    g = s.add_mutually_exclusive_group(required=True); g.add_argument("--base"); g.add_argument("--files")
    s = sub.add_parser("intake"); s.add_argument("--date", default=dt.date.today().isoformat())
    s.add_argument("--issues", action="store_true", help="also read open tech-debt issues (GitHub)")
    s.add_argument("--proposals-only", action="store_true",
                   help="signal-bot: read only the day's proposals, not tech-debt files or issues (yesterday's pass)")
    s.add_argument("--accepted-out", help="write the accepted lines here (for close-issues after the push)")
    s = sub.add_parser("close-issues"); s.add_argument("accepted_file", nargs="?", help="unused; kept for old callers")
    s = sub.add_parser("automerge"); s.add_argument("--dry-run", action="store_true")
    sub.add_parser("plan", help="executor: what to do in this run (one line: MOVE detail)")
    s = sub.add_parser("prod-changes", help="reviewer: changed files that are not tests or docs (for the vacuum check)")
    s.add_argument("--base", default="origin/main")
    sub.add_parser("review-queue", help="reviewer: which PR to review in this run")
    s = sub.add_parser("scrub", help="Actions: remove the AI-attribution footer from the PR/comment of an event")
    s.add_argument("--event", default=os.environ.get("GITHUB_EVENT_PATH", "")); s.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)

    if a.cmd == "paused":
        if (ROOT / PAUSE).exists():
            print("PAUSED: docs/backlog/PAUSE exists on main. Stop now, do nothing else.")
            return 0
        return 1
    if a.cmd == "automerge":
        return automerge(a.dry_run)
    if a.cmd == "scrub":
        return scrub_event(a.event, a.dry_run)
    if a.cmd == "intake":
        issues = None
        if a.issues:
            try:
                issues = open_debt_issues(repo_slug())
            except RuntimeError as e:   # GitHub down must not hold back the day's proposals
                print(f"tech-debt issues not read: {e}")
        acc, rej = intake(a.date, issues=issues, debt=not a.proposals_only)
        if a.accepted_out:
            with open(a.accepted_out, "a", encoding="utf-8") as fh:
                fh.write("".join(x + "\n" for x in acc))
        print("\n".join([f"accepted: {x}" for x in acc] + [f"not taken: {x}" for x in rej]) or "nothing")
        return 0
    if a.cmd == "close-issues":
        close_taken_issues(repo_slug())
        return 0

    if a.cmd == "prod-changes":
        for c in changes_from_git(a.base):
            if c.status != "removed" and is_production(c.path):
                print(c.path)
        return 0
    tasks = load_tasks()
    if a.cmd in ("plan", "review-queue"):
        if (ROOT / PAUSE).exists():
            print("PAUSED docs/backlog/PAUSE exists on main: stop now"); return 0
        repo = repo_slug()
        open_prs = gh(f"repos/{repo}/pulls?state=open&base=main&per_page=100", paginate=True) or []
        snaps = [pr_snapshot(repo, p) for p in open_prs if p["head"]["ref"].startswith("claude/")]
        if a.cmd == "plan":
            move, detail = decide_executor(snaps, tasks, fetch_state(repo, tasks))
        else:
            move, detail = decide_reviewer(snaps, tasks)
        print(f"{move} {detail}")
        if move == "NEW":
            t = next(t for t in tasks if t.id == detail)
            print(f"BRANCH: {t.branch}\n"); print(t.text())
        return 0
    if a.cmd == "lint":
        errs = lint(tasks)
        print("\n".join(errs) if errs else f"QUEUE.md ok: {len(tasks)} tasks")
        return 1 if errs else 0
    if a.cmd == "show":
        t = next((t for t in tasks if t.id == a.id), None)
        if not t:
            print(f"no task {a.id}"); return 1
        print(t.text()); return 0
    if a.cmd == "next":
        state = json.loads(Path(a.state).read_text()) if a.state else fetch_state(repo_slug(), tasks)
        opened = open_agent_prs(state)
        if len(opened) >= MAX_OPEN_AGENT_PRS:
            print(f"WIP-LIMIT: {len(opened)} agent PRs are open ({', '.join(p['head'] for p in opened)}). "
                  "Work on them, start nothing new.")
            return 3
        t = next_task(tasks, state)
        if not t:
            print("NOTHING-READY: no task is ready (all done, open, parked, waiting or blocked).")
            return 2
        print(f"BRANCH: {t.branch}\n"); print(t.text()); return 0
    if a.cmd == "check-paths":
        changes = (changes_from_api(json.loads(Path(a.files).read_text())) if a.files
                   else changes_from_git(a.base))
        probs = check_paths(a.branch, changes, tasks)
        print("\n".join(probs) if probs else "paths ok")
        return 1 if probs else 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
