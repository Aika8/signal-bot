"""The pause switch: while docs/backlog/PAUSE exists, a sweep asks GitHub for nothing and merges nothing."""
import contextlib
import io
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import backlog as b


class PauseTest(unittest.TestCase):
    def sweep(self, paused):
        calls = []

        def gh(path, *args, **kwargs):
            calls.append(path)
            return []

        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            if paused:
                (root / b.PAUSE).parent.mkdir(parents=True)
                (root / b.PAUSE).write_text("stop\n", encoding="utf-8")
            out = io.StringIO()
            with mock.patch.multiple(b, ROOT=root, gh=gh, repo_slug=lambda: "o/r", load_tasks=lambda root=None: {}), \
                    contextlib.redirect_stdout(out):
                self.assertEqual(b.automerge(), 0)
        return calls, out.getvalue()

    def test_a_paused_sweep_does_not_touch_github(self):
        calls, out = self.sweep(paused=True)
        self.assertEqual(calls, [])
        self.assertIn("nothing is merged", out)

    def test_without_the_file_the_sweep_looks_at_open_prs(self):
        calls, _ = self.sweep(paused=False)
        self.assertEqual(len(calls), 1)
        self.assertIn("/pulls?state=open", calls[0])


if __name__ == "__main__":
    unittest.main()
