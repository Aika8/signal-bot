"""Tests of the backlog rules (scripts/backlog/backlog.py). Run: python3 -m unittest discover -s scripts/backlog"""
import shutil
import tempfile
import unittest
from pathlib import Path

import backlog as b

QUEUE = """# Queue

## Engine

### LE-001 — First
- status: todo
- size: S
- paths: `backend/engine/src/test/java/engine/model/**`, `backend/engine/src/main/java/engine/Foo.java`
- verify: `./gradlew :backend:engine:test`
- expect: green

Do the first thing.

### LE-002 — Second
- status: todo
- depends: LE-001
- size: S
- paths: `clients/mobile/src/**`
- verify: `cd clients/mobile && npm test`
- expect: green

Second.

### LE-003 — Waits for Aika
- status: waiting
- waits: the reference book
- size: S
- paths: `backend/engine/src/test/java/engine/ref/**`
- verify: `./gradlew :backend:engine:test`
- expect: green

Third.
"""


def state(*prs, parked=()):
    return {"prs": [dict(number=i + 1, head=h, state=s, merged=m, labels=list(l), draft=False)
                    for i, (h, s, m, l) in enumerate(prs)], "parked_issues": list(parked)}


class QueueTest(unittest.TestCase):
    def setUp(self):
        self.tasks = b.parse_tasks(QUEUE)

    def test_parse(self):
        self.assertEqual([t.id for t in self.tasks], ["LE-001", "LE-002", "LE-003"])
        self.assertEqual(self.tasks[1].depends, ["LE-001"])
        self.assertEqual(self.tasks[0].paths[1], "backend/engine/src/main/java/engine/Foo.java")
        self.assertIn("Do the first thing.", self.tasks[0].description)
        self.assertEqual(self.tasks[0].branch, "claude/le-001")

    def test_lint_ok_and_errors(self):
        self.assertEqual(b.lint(self.tasks), [])
        bad = b.parse_tasks(QUEUE.replace("- verify: `./gradlew :backend:engine:test`\n", "", 1)
                            .replace("`clients/mobile/src/**`", "`Makefile`"))
        errs = "\n".join(b.lint(bad))
        self.assertIn("LE-001 (line 5): missing 'verify'", errs)
        self.assertIn("Makefile is protected", errs)

    def test_lint_rejects_long_description(self):
        long = b.parse_tasks(QUEUE.replace("Do the first thing.", "x" * 7000))
        self.assertTrue(any("chars >" in e for e in b.lint(long)))

    def test_next_respects_depends_open_and_merged(self):
        self.assertEqual(b.next_task(self.tasks, state()).id, "LE-001")
        self.assertIsNone(b.next_task(self.tasks, state(("claude/le-001", "open", False, ()))))
        self.assertEqual(b.next_task(self.tasks, state(("claude/le-001", "closed", True, ()))).id, "LE-002")

    def test_parked_tasks_are_skipped_but_do_not_count_as_done(self):
        st = b.task_states(self.tasks, state(("claude/le-001", "open", False, ("parked",))))
        self.assertEqual(st["LE-001"], "parked")
        self.assertEqual(st["LE-002"], "blocked")
        st = b.task_states(self.tasks, state(parked=["[parked] LE-001: needs Aika"]))
        self.assertEqual(st["LE-001"], "parked")

    def test_task_needing_a_missing_tool_is_not_picked(self):
        tasks = b.parse_tasks(QUEUE.replace("- size: S\n- paths: `backend/engine", "- needs: godot\n- size: S\n- paths: `backend/engine", 1))
        self.assertEqual(tasks[0].needs, ["godot"])
        self.assertEqual(b.lint(tasks), [])
        self.assertIsNone(b.next_task(tasks, state(), has_tool=lambda n: False))
        self.assertEqual(b.next_task(tasks, state(), has_tool=lambda n: True).id, "LE-001")

    def test_waiting_is_never_ready(self):
        self.assertEqual(b.task_states(self.tasks, state())["LE-003"], "waiting")

    def test_wip_limit_via_cli(self):
        import json, io, contextlib
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump(state(*[(f"claude/x{i}", "open", False, ()) for i in range(3)]), f)
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = b.main(["next", "--state", f.name])
        self.assertEqual(code, 3)
        self.assertIn("WIP-LIMIT", out.getvalue())


def snap(n, head, labels=(), ci="green", fixes=0, reviews=0):
    return {"number": n, "head": head, "sha": "s", "labels": set(labels), "draft": False,
            "fixes": fixes, "reviews": reviews, "ci": ci}


class DecideTest(unittest.TestCase):
    def setUp(self):
        self.tasks = b.parse_tasks(QUEUE)
        self.yes = lambda n: True

    def decide(self, *prs):
        st = state(*[(p["head"], "open", False, tuple(p["labels"])) for p in prs])
        return b.decide_executor(list(prs), self.tasks, st, self.yes)

    def test_new_task_when_nothing_open(self):
        self.assertEqual(self.decide(), ("NEW", "LE-001"))

    def test_open_pr_work_comes_first(self):
        self.assertEqual(self.decide(snap(1, "claude/le-001", ["needs-fix"]))[0], "FIX")
        self.assertEqual(self.decide(snap(1, "claude/le-001", ["needs-rebase"]))[0], "REBASE")
        self.assertEqual(self.decide(snap(1, "claude/le-001", ci="red"))[0], "CI-RED")

    def test_park_after_two_fix_rounds(self):
        self.assertEqual(self.decide(snap(1, "claude/le-001", ["needs-fix"], fixes=2))[0], "PARK")
        self.assertEqual(self.decide(snap(1, "claude/le-001", ci="red", fixes=2))[0], "PARK")

    def test_an_open_pr_blocks_its_dependants(self):
        # LE-001 is open (waiting for CI), LE-002 depends on it, LE-003 waits for Aika: nothing to start.
        self.assertEqual(self.decide(snap(1, "claude/le-001", ci="pending"))[0], "NOTHING")

    def test_wip_limit(self):
        prs = [snap(i, h, ci="pending") for i, h in enumerate(
            ["claude/le-001", "claude/proposals-user-2026-12-03", "claude/summary-2026-12-03"])]
        self.assertEqual(self.decide(*prs)[0], "WIP-LIMIT")

    def test_parked_and_foreign_prs_are_ignored(self):
        self.assertEqual(self.decide(snap(1, "claude/le-001", ["parked"]), snap(2, "feature/x", ci="red"))[0], "NOTHING")

    def test_reviewer_takes_the_oldest_green_unreviewed_task_pr(self):
        prs = [snap(3, "claude/le-002"), snap(1, "claude/le-001", ci="pending"),
               snap(2, "claude/summary-2026-12-03"), snap(4, "claude/le-003", ["review:pass"])]
        move, detail = b.decide_reviewer(prs, self.tasks)
        self.assertEqual(move, "REVIEW")
        self.assertTrue(detail.startswith("#3 claude/le-002 LE-002 dim=task round=1"))
        self.assertEqual(b.decide_reviewer([snap(1, "claude/le-001", ["needs-fix"])], self.tasks)[0], "NOTHING")

    def test_reviewer_routes_to_deep_after_task_stage(self):
        move, detail = b.decide_reviewer([snap(5, "claude/le-002", ["review:task"])], self.tasks)
        self.assertEqual(move, "REVIEW")
        self.assertIn(" dim=deep ", detail)
        # both stages done (review:pass) -> left to automerge
        self.assertEqual(b.decide_reviewer([snap(5, "claude/le-002", ["review:pass"])], self.tasks)[0], "NOTHING")


class PathsTest(unittest.TestCase):
    def setUp(self):
        self.tasks = b.parse_tasks(QUEUE)
        self.root = Path(tempfile.mkdtemp())
        (self.root / "docs/adr").mkdir(parents=True)
        (self.root / "docs/adr/0002-x.md").write_text("# ADR\n\n- Status: Accepted\n")
        (self.root / "docs/adr/0038-y.md").write_text("# ADR\n\n- Status: Proposed\n")

    def tearDown(self):
        shutil.rmtree(self.root)

    def check(self, branch, *changes):
        return b.check_paths(branch, [b.Change(*c) for c in changes], self.tasks, self.root)

    def test_task_inside_its_paths(self):
        self.assertEqual(self.check("claude/le-001",
                                    ("added", "backend/engine/src/test/java/engine/model/GenTest.java"),
                                    ("modified", "backend/engine/src/main/java/engine/Foo.java"),
                                    ("modified", "DECISIONS.md")), [])

    def test_outside_task_paths(self):
        p = self.check("claude/le-001", ("modified", "backend/app/src/main/java/app/X.java"))
        self.assertTrue(any("outside the paths of LE-001" in x for x in p))

    def test_protected_and_ci(self):
        for path in [".github/workflows/ci.yml", "Makefile", "CLAUDE.md", "game3d/CLAUDE.md",
                     "scripts/backlog/backlog.py", "docs/backlog/QUEUE.md", "docs/backlog/PAUSE"]:
            self.assertTrue(any("protected" in x for x in self.check("claude/le-001", ("modified", path))), path)

    def test_existing_tests_are_append_only(self):
        p = self.check("claude/le-001", ("modified", "backend/engine/src/test/java/engine/model/Old.java"))
        self.assertTrue(any("existing test" in x for x in p))
        p = self.check("claude/le-001", ("removed", "backend/engine/src/test/java/engine/model/Old.java"))
        self.assertTrue(any("existing test" in x for x in p))

    def test_new_test_may_not_skip(self):
        p = self.check("claude/le-001", ("added", "backend/engine/src/test/java/engine/model/T.java", None,
                                         "@Disabled\nvoid t() {}"))
        self.assertTrue(any("skips or disables" in x for x in p))

    def test_accepted_adr_is_frozen_proposed_is_not(self):
        tasks = b.parse_tasks(QUEUE.replace("`clients/mobile/src/**`", "`docs/adr/**`"))
        bad = b.check_paths("claude/le-002", [b.Change("modified", "docs/adr/0002-x.md")], tasks, self.root)
        self.assertTrue(any("accepted ADR" in x for x in bad))
        ok = b.check_paths("claude/le-002", [b.Change("modified", "docs/adr/0038-y.md")], tasks, self.root)
        self.assertEqual(ok, [])

    def test_visual_paths(self):
        tasks = b.parse_tasks(QUEUE.replace("`clients/mobile/src/**`", "`game3d/**`"))
        p = b.check_paths("claude/le-002", [b.Change("modified", "game3d/shaders/ink.gdshader")], tasks, self.root)
        self.assertTrue(any("look" in x for x in p))

    def test_proposals_and_summary_branches(self):
        self.assertEqual(self.check("claude/proposals-analyst-2026-12-03",
                                    ("added", "docs/backlog/proposals/2026-12-03-analyst.md")), [])
        self.assertTrue(self.check("claude/proposals-analyst-2026-12-03",
                                   ("added", "docs/backlog/proposals/2026-12-03-user.md")))
        self.assertEqual(self.check("claude/summary-2026-12-03", ("added", "docs/backlog/summaries/2026-12-03.md")), [])
        self.assertTrue(self.check("claude/summary-2026-12-03", ("modified", "README.md")))

    def test_unknown_branch(self):
        self.assertTrue(self.check("feature/x", ("modified", "README.md")))

    def test_renamed_checks_both_names(self):
        p = self.check("claude/le-001", ("renamed", "backend/engine/src/test/java/engine/model/New.java",
                                         "backend/engine/src/test/java/engine/model/Old.java"))
        self.assertTrue(any("existing test" in x for x in p))

    def test_api_files(self):
        ch = b.changes_from_api([{"filename": "a/T.test.mjs", "status": "added", "patch": "@@\n+test.skip('x')"}])
        self.assertEqual(ch[0].status, "added")
        self.assertIn("test.skip", ch[0].added_text)


class IntakeTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        (self.root / "docs/backlog/proposals").mkdir(parents=True)
        (self.root / "docs/backlog/QUEUE.md").write_text(QUEUE)

    def tearDown(self):
        shutil.rmtree(self.root)

    def proposal(self, title, size="S", paths="`clients/web/src/x.ts`", verify="`cd clients/web && npm test`"):
        return f"### {title}\n- size: {size}\n- paths: {paths}\n- verify: {verify}\n- expect: green\n\nWhy and what.\n\n"

    def test_no_daily_cap_and_filters(self):
        good = "".join(self.proposal(f"Good {i}") for i in range(7))
        bad = self.proposal("Big", size="M") + self.proposal("CI", paths="`.github/workflows/ci.yml`") + \
            self.proposal("No cmd", verify="run the tests") + self.proposal("First")
        (self.root / "docs/backlog/proposals/2026-12-03-analyst.md").write_text(bad)
        (self.root / "docs/backlog/proposals/2026-12-03-user.md").write_text(good)
        acc, rej = b.intake("2026-12-03", self.root)
        self.assertEqual(len(acc), 7)  # signal-bot: no daily cap
        text = "\n".join(rej)
        for why in ["not size S", "protected", "no command", "same title"]:
            self.assertIn(why, text)
        tasks = b.parse_tasks((self.root / "docs/backlog/QUEUE.md").read_text())
        self.assertEqual(b.lint(tasks), [])
        self.assertEqual(tasks[-1].id, "AUTO-20261203-7")
        # idempotent: a second run the same day adds nothing
        acc2, _ = b.intake("2026-12-03", self.root)
        self.assertEqual(acc2, [])
        self.assertEqual(len(b.parse_tasks((self.root / "docs/backlog/QUEUE.md").read_text())), len(tasks))


class TechDebtIntakeTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        (self.root / "docs/backlog/proposals").mkdir(parents=True)
        (self.root / "docs/backlog/tech-debt").mkdir(parents=True)
        (self.root / "docs/backlog/QUEUE.md").write_text(QUEUE)

    def tearDown(self):
        shutil.rmtree(self.root)

    DEBT = ("### Stop below zero on a small entry\n- kind: bug\n- size: S\n- paths: `backend/app/src/x/StopPolicy.java`, "
            "`backend/app/src/test/x/StopPolicyEdgeTest.java`\n- verify: `./gradlew test`\n- expect: green\n\nFix it.\n")

    def test_tech_debt_files_and_issues_become_tasks_bugs_first(self):
        (self.root / "docs/backlog/tech-debt/2026-11-27-LE-013-1.md").write_text("# free-form note\nno fields here\n")
        (self.root / "docs/backlog/tech-debt/2026-11-27-LE-013-2.md").write_text(self.DEBT)
        issues = [{"number": 31, "body": self.DEBT.replace("Stop below zero", "Exit flags lost") +
                   "\n---\n_Generated by [Claude Code](https://claude.ai/code)_\n"}]
        acc, rej = b.intake("2026-11-27", self.root, issues)
        self.assertEqual(len(acc), 2)
        self.assertTrue(any("issue#31#1" in a for a in acc))
        tasks = b.parse_tasks((self.root / "docs/backlog/QUEUE.md").read_text())
        self.assertEqual(b.lint(tasks), [])
        bugs = [t for t in tasks if t.fields.get("priority") == "bug"]
        self.assertEqual(len(bugs), 2)
        self.assertEqual(b.next_task(tasks, state(), has_tool=lambda n: True).id, bugs[0].id)
        acc2, _ = b.intake("2026-11-27", self.root, issues)   # idempotent
        self.assertEqual(acc2, [])

    def test_an_issue_closes_only_when_all_its_proposals_are_tasks(self):
        two = self.DEBT + "\n" + self.DEBT.replace("Stop below zero", "Second thing").replace("- size: S", "- size: M")
        issues = [{"number": 7, "body": two}, {"number": 8, "body": self.DEBT.replace("Stop below zero", "Other")}]
        b.intake("2026-11-27", self.root, issues)
        tasks = b.parse_tasks((self.root / "docs/backlog/QUEUE.md").read_text())
        self.assertEqual([n for n, _ in b.issues_to_close(issues, tasks)], [8])

    def test_kind_with_a_comment_and_strangers(self):
        noted = self.DEBT.replace("- kind: bug", "- kind: bug            (bug = wrong behaviour)")
        (self.root / "docs/backlog/tech-debt/x.md").write_text(noted)
        b.intake("2026-11-27", self.root, [])
        t = b.parse_tasks((self.root / "docs/backlog/QUEUE.md").read_text())[-1]
        self.assertEqual(t.fields.get("priority"), "bug")
        orig = b.gh
        b.gh = lambda *a, **k: [{"number": 1, "author_association": "NONE", "body": ""},
                                {"number": 2, "author_association": "OWNER", "body": ""}]
        try:
            self.assertEqual([i["number"] for i in b.open_debt_issues("o/r")], [2])
        finally:
            b.gh = orig


class RealQueueTest(unittest.TestCase):
    def test_the_real_queue_is_valid(self):
        tasks = b.load_tasks()
        self.assertEqual(b.lint(tasks), [])
        self.assertGreaterEqual(len(tasks), 20)  # signal-bot: 25 tasks at setup (learning-exchange: 40)


class GlobTest(unittest.TestCase):
    def test_globs(self):
        self.assertTrue(b.matches("a/b/c.java", ["a/**"]))
        self.assertTrue(b.matches("x/CLAUDE.md", ["**/CLAUDE.md"]))
        self.assertTrue(b.matches("CLAUDE.md", ["**/CLAUDE.md"]))
        self.assertFalse(b.matches("a/b.java", ["a/*/b.java"]))
        self.assertTrue(b.matches("clients/web/src/x.test.ts", ["clients/**/*.test.ts"]))


if __name__ == "__main__":
    unittest.main()


class ScrubTest(unittest.TestCase):
    def test_footer_and_rule_removed(self):
        body = "Task: LE-002\n\nNot done: none\n\n---\n_Generated by [Claude Code](https://claude.ai/code/session_x)_\n"
        self.assertEqual(b.scrub_attribution(body), "Task: LE-002\n\nNot done: none\n")
        self.assertEqual(b.scrub_attribution("a\nCo-Authored-By: Claude <noreply@anthropic.com>"), "a")
        self.assertEqual(b.scrub_attribution("plain text, a --- rule\n---\nkept"), "plain text, a --- rule\n---\nkept")
        self.assertEqual(b.scrub_attribution("Claude Code is mentioned in prose"), "Claude Code is mentioned in prose")


class ProductionFilesTest(unittest.TestCase):
    def test_tests_and_docs_are_not_production(self):
        for p in ["backend/engine/src/test/java/engine/X.java", "clients/mobile/test/a.test.mjs", "DECISIONS.md",
                  "docs/backlog/tech-debt/x.md", "game3d/tests/unit/test_x.gd", "game3d/tools/test_check_data.py"]:
            self.assertFalse(b.is_production(p), p)
        for p in ["backend/engine/src/main/java/engine/OrderBook.java", "game3d/scripts/core/goals.gd",
                  "clients/mobile/src/statement.ts", "api/openapi.yaml"]:
            self.assertTrue(b.is_production(p), p)


class DebtAndExperienceTest(unittest.TestCase):
    def test_task_may_add_but_not_change_debt_and_experience_files(self):
        tasks = b.parse_tasks(QUEUE)
        ok = b.check_paths("claude/le-001", [b.Change("added", "docs/backlog/tech-debt/2026-12-03-LE-001-1.md"),
                                             b.Change("added", "docs/backlog/experience/2026-12-03-LE-001-0912.md")],
                           tasks)
        self.assertEqual(ok, [])
        bad = b.check_paths("claude/le-001", [b.Change("modified", "docs/backlog/experience/2026-12-02-LE-000-0800.md")],
                            tasks)
        self.assertTrue(any("existing" in x for x in bad))
        self.assertTrue(b.check_paths("claude/le-001", [b.Change("modified", "docs/backlog/TECH-DEBT.md")], tasks))


class HardeningTest(unittest.TestCase):
    """Holes found by the independent review of 2026-11-25."""

    def setUp(self):
        self.tasks = b.parse_tasks(QUEUE)

    def test_more_protected_and_visual_paths(self):
        for path in [".claude/settings.json", ".mcp.json", "settings.gradle", "gradle.properties",
                     "game3d/scripts/wayfarer.gd", "game3d/data/talks.json", "docs/adr/0036-game3d-the-ship.md",
                     "docs/design/README.md"]:
            p = b.check_paths("claude/le-002", [b.Change("modified", path)],
                              b.parse_tasks(QUEUE.replace("`clients/mobile/src/**`", "`**`")))
            self.assertTrue(any("protected" in x or "look" in x for x in p), path)
        for path in ["game3d/scripts/core/session_facts.gd", "game3d/tools/check_data.py", "game3d/scripts/sim_clock.gd"]:
            self.assertFalse(b.visual(path), path)

    def test_python_tests_are_append_only(self):
        tasks = b.parse_tasks(QUEUE.replace("`clients/mobile/src/**`", "`scripts/docs/**`"))
        p = b.check_paths("claude/le-002", [b.Change("modified", "scripts/docs/check_adr_index.py")], tasks)
        self.assertTrue(any("existing test" in x for x in p))

    def test_intake_rejects_config_wide_globs_and_keeps_needs(self):
        prop = b.parse_proposals("### A\n- size: S\n- paths: `backend/**`\n- verify: `x`\n- expect: y\n\nd\n\n"
                                 "### B\n- size: S\n- paths: `backend/app/build.gradle`\n- verify: `x`\n- expect: y\n\nd\n\n"
                                 "### C\n- size: S\n- paths: `game3d/tests/unit/test_x.gd`\n- verify: `x`\n- expect: y\n"
                                 "- needs: godot\n- depends: LE-001\n\nd\n")
        self.assertTrue(any("narrowed" in x for x in b.proposal_problems(prop[0], self.tasks)))
        self.assertTrue(any("configuration" in x for x in b.proposal_problems(prop[1], self.tasks)))
        self.assertEqual(b.proposal_problems(prop[2], self.tasks), [])
        root = Path(tempfile.mkdtemp())
        try:
            (root / "docs/backlog/proposals").mkdir(parents=True)
            (root / "docs/backlog/QUEUE.md").write_text(QUEUE)
            (root / "docs/backlog/proposals/2026-12-04-user.md").write_text(
                "### C\n- size: S\n- paths: `game3d/tests/unit/test_x.gd`\n- verify: `x`\n- expect: y\n"
                "- needs: godot\n- depends: LE-001\n\nd\n")
            b.intake("2026-12-04", root)
            t = b.parse_tasks((root / "docs/backlog/QUEUE.md").read_text())[-1]
            self.assertEqual((t.needs, t.depends), (["godot"], ["LE-001"]))
        finally:
            shutil.rmtree(root)

    def test_a_freshly_pushed_branch_without_pr_counts_as_open_for_three_hours(self):
        st = state()
        st["now"] = "2026-12-03T12:00:00Z"
        st["branches"] = {"claude/le-001": "2026-12-03T10:30:00Z"}
        self.assertEqual(b.task_states(self.tasks, st)["LE-001"], "open")
        st["branches"] = {"claude/le-001": "2026-12-03T08:00:00Z"}
        self.assertEqual(b.task_states(self.tasks, st)["LE-001"], "ready")

    def test_ci_state(self):
        run = lambda name, status="completed", concl="success": {"name": name, "status": status,
                                                                 "conclusion": concl, "completed_at": "t"}
        self.assertEqual(b.ci_state([]), "none")
        self.assertEqual(b.ci_state([run("reset-review")]), "none")
        self.assertEqual(b.ci_state([run("test", "in_progress", None)]), "pending")
        self.assertEqual(b.ci_state([run("test")]), "green")
        self.assertEqual(b.ci_state([run("test"), run("other", concl="failure")]), "red")
        self.assertEqual(b.ci_state([run("test"), run("merge", concl="failure")]), "green")
        self.assertEqual(b.ci_state([run("test"), run("game", "in_progress", None)]), "pending")
        self.assertEqual(b.ci_state([run("test"), run("game", concl="failure")]), "red")

    def test_last_review_marker(self):
        bodies = ["x <!-- backlog-review round=1 verdict=fail sha=aaaaaaa -->",
                  "y <!-- backlog-review round=2 verdict=pass sha=bbbbbbb -->"]
        self.assertEqual(b.last_review(bodies), ("pass", "bbbbbbb"))
        self.assertIsNone(b.last_review(["no marker"]))

    def test_review_survives_github_updates_but_not_own_commits(self):
        def merge(sha, first, by="web-flow", verified=True):
            return {"sha": sha, "parents": [{"sha": first}, {"sha": "m" + sha}], "committer": {"login": by},
                    "commit": {"message": "Merge branch 'main' into claude/le-001", "verification": {"verified": verified}}}
        bodies = ["<!-- backlog-review round=1 verdict=pass sha=aaaaaaa -->"]
        orig = b.gh
        try:
            b.gh = FakeGH({("GET", "repos/o/r/commits/ccc"): merge("ccc", "bbb"),
                           ("GET", "repos/o/r/commits/bbb"): merge("bbb", "aaaaaaa")})
            self.assertTrue(b.review_covers_head("o/r", bodies, "ccc"))
            b.gh = FakeGH({("GET", "repos/o/r/commits/ccc"): merge("ccc", "aaaaaaa", by="Aika8", verified=False)})
            self.assertFalse(b.review_covers_head("o/r", bodies, "ccc"))
        finally:
            b.gh = orig

    def test_godot_uid_next_to_an_allowed_script(self):
        tasks = b.parse_tasks(QUEUE.replace("`clients/mobile/src/**`", "`game3d/tests/unit/test_x.gd`"))
        ok = b.check_paths("claude/le-002", [b.Change("added", "game3d/tests/unit/test_x.gd.uid")], tasks)
        self.assertEqual(ok, [])
        bad = b.check_paths("claude/le-002", [b.Change("added", "game3d/tests/unit/test_y.gd.uid")], tasks)
        self.assertTrue(bad)


class FakeGH:
    def __init__(self, routes):
        self.routes, self.calls = routes, []

    def __call__(self, path, method="GET", fields=None, paginate=False):
        self.calls.append((method, path, fields))
        for (m, prefix), val in self.routes.items():
            if m == method and path.startswith(prefix):
                if isinstance(val, Exception):
                    raise val
                return val
        return {} if not paginate else []


class AutomergeTest(unittest.TestCase):
    def setUp(self):
        self.tasks = b.parse_tasks(QUEUE)
        self.orig = b.gh
        self.pr = {"number": 7, "head": {"ref": "claude/le-001", "sha": "abc1234"}, "labels": [{"name": "review:pass"}],
                   "title": "LE-001: First", "draft": False}
        self.files = [{"filename": "backend/engine/src/test/java/engine/model/G.java", "status": "added", "patch": "+x"}]

    def tearDown(self):
        b.gh = self.orig

    REVIEWED = [{"body": "<!-- backlog-review dim=task round=1 verdict=pass sha=abc1234 -->"},
                {"body": "<!-- backlog-review dim=deep round=1 verdict=pass sha=abc1234 -->"}]

    def run_one(self, routes):
        # defaults first: FakeGH matches by prefix in insertion order, so pulls/7/commits must come before pulls/7
        routes = {("GET", "repos/o/r/pulls/7/commits"): [], ("GET", "repos/o/r/issues/7/comments"): self.REVIEWED,
                  **routes}
        fake = FakeGH(routes); b.gh = fake
        merged = b.automerge_one("o/r", self.pr, self.tasks, False, lambda m: None)
        return merged, fake.calls

    def green(self):
        return {"check_runs": [{"name": "test", "status": "completed", "conclusion": "success", "completed_at": "t"}]}

    def test_merges_when_review_passed_this_commit(self):
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 0},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): self.green(),
            ("GET", "repos/o/r/issues/7/comments"): [
                {"body": "<!-- backlog-review dim=task round=1 verdict=pass sha=abc1234 -->"},
                {"body": "<!-- backlog-review dim=deep round=1 verdict=pass sha=abc1234 -->"}],
        })
        self.assertTrue(merged)
        self.assertIn(("POST", "repos/o/r/actions/workflows/ci.yml/dispatches", {"ref": "main"}), calls)

    def test_task_stage_alone_does_not_merge(self):
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 0},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): self.green(),
            ("GET", "repos/o/r/issues/7/comments"): [
                {"body": "<!-- backlog-review dim=task round=1 verdict=pass sha=abc1234 -->"}],
        })
        self.assertFalse(merged)
        self.assertIn(("DELETE", "repos/o/r/issues/7/labels/review:pass", None), calls)
        self.assertIn(("DELETE", "repos/o/r/issues/7/labels/review:task", None), calls)

    def test_label_without_matching_review_does_not_merge(self):
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 0},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): self.green(),
            ("GET", "repos/o/r/issues/7/comments"): [{"body": "<!-- backlog-review round=1 verdict=pass sha=0000000 -->"}],
            ("GET", "repos/o/r/commits/abc1234"): {"sha": "abc1234", "parents": [{"sha": "0000000"}],
                                                   "committer": {"login": "Aika8"},
                                                   "commit": {"message": "sneaky", "verification": {}}},
        })
        self.assertFalse(merged)
        self.assertIn(("DELETE", "repos/o/r/issues/7/labels/review:pass", None), calls)

    def test_no_ci_and_behind_updates_branch_then_runs_ci_on_the_new_head(self):
        b.POLL_DELAY = 0
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 2},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): {"check_runs": []},
            ("GET", "repos/o/r/pulls/7"): {"head": {"sha": "def5678"}},
        })
        self.assertFalse(merged)
        self.assertTrue(any(m == "PUT" and p.endswith("update-branch") for m, p, _ in calls))
        self.assertIn(("POST", "repos/o/r/actions/workflows/ci.yml/dispatches", {"ref": "claude/le-001"}), calls)

    def test_behind_and_red_updates_branch(self):
        b.POLL_DELAY = 0
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 3},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): {"check_runs": [
                {"name": "test", "status": "completed", "conclusion": "failure", "completed_at": "t"}]},
            ("GET", "repos/o/r/pulls/7"): {"head": {"sha": "def5678"}},
        })
        self.assertFalse(merged)
        # behind wins over red CI: update the branch (rebase), do not just report "CI red"
        self.assertTrue(any(m == "PUT" and p.endswith("update-branch") for m, p, _ in calls))

    def test_no_ci_up_to_date_dispatches_ci(self):
        _, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 0},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): {"check_runs": []},
        })
        self.assertIn(("POST", "repos/o/r/actions/workflows/ci.yml/dispatches", {"ref": "claude/le-001"}), calls)

    def test_conflict_gets_needs_rebase(self):
        _, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 1},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): {"check_runs": []},
            ("PUT", "repos/o/r/pulls/7/update-branch"): RuntimeError("merge conflict"),
        })
        self.assertIn(("POST", "repos/o/r/issues/7/labels", {"labels[]": "needs-rebase"}), calls)

    def test_forbidden_path_is_labelled_not_merged(self):
        self.files = [{"filename": ".github/workflows/ci.yml", "status": "modified", "patch": "+x"}]
        merged, calls = self.run_one({("GET", "repos/o/r/pulls/7/files"): self.files})
        self.assertFalse(merged)
        self.assertIn(("POST", "repos/o/r/issues/7/labels", {"labels[]": "blocked-paths"}), calls)


class AttributionGateTest(AutomergeTest):
    def ready(self, extra=None):
        return {("GET", "repos/o/r/pulls/7/files"): self.files,
                ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 0},
                ("GET", "repos/o/r/commits/abc1234/check-runs"): self.green(), **(extra or {})}

    def test_footer_in_the_body_is_removed_then_merged(self):
        self.pr["body"] = "Does the thing.\n\n---\n🤖 Generated with [Claude Code](https://claude.ai/code)\n"
        merged, calls = self.run_one(self.ready())
        self.assertTrue(merged)
        self.assertIn(("PATCH", "repos/o/r/pulls/7", {"body": "Does the thing.\n"}), calls)
        squash = next(f for m, p, f in calls if p == "repos/o/r/pulls/7/merge")
        self.assertNotIn("Claude", squash["commit_message"])

    def test_attribution_in_a_commit_message_is_not_merged(self):
        commits = [{"sha": "abc1234ffff", "commit": {"message": "Fix it\n\nCo-authored-by: Claude <noreply@x>"}}]
        merged, calls = self.run_one(self.ready({("GET", "repos/o/r/pulls/7/commits"): commits}))
        self.assertFalse(merged)
        self.assertFalse(any(p.endswith("/merge") for _, p, _ in calls))
        self.assertTrue(any(m == "POST" and p == "repos/o/r/issues/7/comments" and "abc1234" in f["body"]
                            for m, p, f in calls))

    def test_every_footer_form_is_scrubbed(self):
        for footer in ["Generated by [Claude Code](https://claude.ai/code)", "_Generated by [Claude Code](u)_",
                       "🤖 Generated with [Claude Code](u)", "Generated with Claude Code",
                       "Co-Authored-By: Claude <noreply@anthropic.com>"]:
            clean = b.scrub_attribution(f"Body.\n\n{footer}\n")
            self.assertEqual(clean, "Body.\n")
            self.assertIsNone(b.ATTRIBUTION_ANY.search(clean))
            self.assertIsNotNone(b.ATTRIBUTION_ANY.search(footer))


class TrainTest(AutomergeTest):
    """The sweep merges at most one PR and brings at most one other up to date with main."""

    def pr_(self, n, sha, labels=("review:pass",)):
        return {"number": n, "head": {"ref": f"claude/proposals-analyst-2026-12-0{n}", "sha": sha},
                "labels": [{"name": l} for l in labels], "title": f"Proposals {n}", "draft": False, "body": ""}

    def sweep(self, prs, routes):
        b.POLL_DELAY = 0
        base = {}
        for p in prs:
            base[("GET", f"repos/o/r/pulls/{p['number']}/files")] = [
                {"filename": f"docs/backlog/proposals/2026-12-0{p['number']}-analyst.md", "status": "added"}]
            base[("GET", f"repos/o/r/pulls/{p['number']}/commits")] = []
        fake = FakeGH({**base, ("GET", "repos/o/r/pulls?"): prs, **routes}); b.gh = fake
        orig_load, b.load_tasks = b.load_tasks, lambda root=None: self.tasks
        orig_slug, b.repo_slug = b.repo_slug, lambda: "o/r"
        # the repository's own pause must not decide the result: main keeps docs/backlog/PAUSE while the run is stopped
        orig_pause, b.PAUSE = b.PAUSE, Path(tempfile.gettempdir()) / "signal-bot-tests" / "no-pause-here"
        try:
            b.automerge()
        finally:
            b.load_tasks, b.repo_slug, b.PAUSE = orig_load, orig_slug, orig_pause
        return fake.calls

    def red(self):
        return {"check_runs": [{"name": "test", "status": "completed", "conclusion": "failure", "completed_at": "t"}]}

    def running(self):
        return {"check_runs": [{"name": "test", "status": "in_progress", "conclusion": None}]}

    def updates(self, calls):
        return [p for m, p, _ in calls if m == "PUT" and p.endswith("update-branch")]

    def test_merges_one_then_updates_the_next_ready_one(self):
        calls = self.sweep([self.pr_(1, "aaa1111"), self.pr_(2, "bbb2222"), self.pr_(3, "ccc3333")], {
            ("GET", "repos/o/r/compare/"): {"behind_by": 0},
            ("GET", "repos/o/r/commits/"): self.green(),
            ("GET", "repos/o/r/pulls/2"): {"head": {"sha": "new"}},
        })
        merges = [p for m, p, _ in calls if m == "PUT" and p.endswith("/merge")]
        self.assertEqual(merges, ["repos/o/r/pulls/1/merge"])
        self.assertEqual(self.updates(calls), ["repos/o/r/pulls/2/update-branch"])

    def test_only_one_behind_branch_is_updated_green_before_red(self):
        calls = self.sweep([self.pr_(1, "aaa1111"), self.pr_(2, "bbb2222")], {
            ("GET", "repos/o/r/compare/"): {"behind_by": 1},
            ("GET", "repos/o/r/commits/aaa1111/check-runs"): self.red(),
            ("GET", "repos/o/r/commits/bbb2222/check-runs"): self.green(),
            ("GET", "repos/o/r/pulls/2"): {"head": {"sha": "new"}},
        })
        self.assertEqual(self.updates(calls), ["repos/o/r/pulls/2/update-branch"])
        self.assertIn(("POST", "repos/o/r/actions/workflows/ci.yml/dispatches",
                       {"ref": "claude/proposals-analyst-2026-12-02"}), calls)

    def test_nothing_is_updated_while_an_up_to_date_pr_is_being_tested(self):
        calls = self.sweep([self.pr_(1, "aaa1111"), self.pr_(2, "bbb2222")], {
            ("GET", "repos/o/r/compare/main...aaa1111"): {"behind_by": 0},
            ("GET", "repos/o/r/compare/main...bbb2222"): {"behind_by": 1},
            ("GET", "repos/o/r/commits/aaa1111/check-runs"): self.running(),
            ("GET", "repos/o/r/commits/bbb2222/check-runs"): self.green(),
        })
        self.assertEqual(self.updates(calls), [])

    def test_red_after_an_update_from_main_is_left_for_the_executor(self):
        update = {"sha": "aaa1111", "parents": [{"sha": "x"}, {"sha": "y"}], "committer": {"login": "web-flow"},
                  "commit": {"message": "Merge branch 'main' into claude/x", "verification": {"verified": True}}}
        calls = self.sweep([self.pr_(1, "aaa1111")], {
            ("GET", "repos/o/r/compare/"): {"behind_by": 1},
            ("GET", "repos/o/r/commits/aaa1111/check-runs"): self.red(),
            ("GET", "repos/o/r/commits/aaa1111"): update,
        })
        self.assertEqual(self.updates(calls), [])

    def test_an_unreviewed_task_pr_is_not_updated(self):
        self.pr = {"number": 7, "head": {"ref": "claude/le-001", "sha": "abc1234"}, "labels": [],
                   "title": "LE-001: First", "draft": False}
        merged, calls = self.run_one({
            ("GET", "repos/o/r/pulls/7/files"): self.files,
            ("GET", "repos/o/r/compare/main...abc1234"): {"behind_by": 2},
            ("GET", "repos/o/r/commits/abc1234/check-runs"): self.green(),
        })
        self.assertFalse(merged)
        self.assertEqual(self.updates(calls), [])

    def test_the_wake_job_is_not_ci(self):
        runs = self.green()["check_runs"] + [{"name": "wake-automerge", "status": "in_progress", "conclusion": None}]
        self.assertEqual(b.ci_state(runs), "green")


class IntakeAnyDayTest(IntakeTest):
    def test_a_proposal_merged_days_later_is_taken_once(self):
        (self.root / "docs/backlog/proposals/2026-12-01-analyst.md").write_text(self.proposal("Late one"))
        (self.root / "docs/backlog/proposals/2026-12-02-user.md").write_text(
            self.proposal("Too big", size="M") + self.proposal("Also late"))
        (self.root / "docs/backlog/proposals/README.md").write_text(self.proposal("Not a proposal"))
        acc, rej = b.intake("2026-12-09", self.root)
        self.assertEqual(len(acc), 2)
        self.assertTrue(all("AUTO-20261209-" in a for a in acc))
        self.assertEqual(len(rej), 1)
        acc2, rej2 = b.intake("2026-12-10", self.root)   # decided ones, taken or not, are not looked at again
        self.assertEqual((acc2, rej2), ([], []))

    def test_logged_sources(self):
        log = ("- accepted: AUTO-1 ← docs/backlog/proposals/2026-11-25-analyst.md#1 «A»\n"
               "- left for Aika: docs/backlog/proposals/2026-11-25-user.md#2 «B «b»»: daily cap of 5 reached\n"
               "- not taken (not a small checkable task): docs/backlog/proposals/2026-12-03-analyst.md#4 «C»: "
               "same title as a queued task\n")
        self.assertEqual(b.logged_proposals(log), {"docs/backlog/proposals/2026-11-25-analyst.md#1",
                                                   "docs/backlog/proposals/2026-12-03-analyst.md#4"})


class ForkTest(AutomergeTest):
    def test_a_pr_from_a_fork_is_never_merged(self):
        self.pr["head"]["repo"] = {"full_name": "stranger/r"}
        merged, calls = self.run_one({})
        self.assertFalse(merged)
        self.assertEqual([c for c in calls if c[0] != "GET"], [])
