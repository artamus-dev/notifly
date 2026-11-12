import contextlib
import io
import os
import subprocess
import tempfile
import unittest
from check_conventions import check_body, check_branch, check_commit, check_title, main


class ConventionsTest(unittest.TestCase):
    def test_title_ends_with_ticket_not_in_scope(self):
        self.assertEqual(check_title("feat(widgets): add goals (#3)"), [])
        self.assertEqual(check_title("fix: crash on empty log (#7)"), [])
        for title in ("feat(#3): add goals", "feat(#3): add goals (#3)",
                      "feat(widgets): add goals", "Add goals (#3)",
                      "feat(widgets): add goals (#3) (#23)"):
            with self.subTest(title=title):
                self.assertEqual(len(check_title(title)), 1)

    def test_commits_are_conventional(self):
        self.assertEqual(check_commit("fix(parser)!: drop legacy"), [])
        self.assertEqual(check_commit('Revert "feat: x"'), [])
        self.assertEqual(len(check_commit("updated stuff")), 1)
        self.assertEqual(len(check_commit("feat:no space")), 1)

    def test_branches_are_type_slug(self):
        self.assertEqual(check_branch("feat/3-bulk-delete"), [])
        self.assertEqual(len(check_branch("t3/ff296e69")), 1)
        self.assertEqual(len(check_branch("Feature/X")), 1)

    def test_body_needs_summary_and_ticket(self):
        self.assertEqual(check_body("## Summary\n\n- Does a thing.\n\nTicket: #1\n"), [])
        self.assertEqual(check_body("## Summary\n\nok\n\nTicket: https://github.com/artamus-dev/notifly/issues/1\n"), [])
        self.assertEqual(len(check_body("## Summary\n\n-\n\nTicket: #1")), 1)
        self.assertEqual(len(check_body("## Summary\n\nok\n")), 1)
        self.assertEqual(len(check_body("## Summary\n\nok\n\nTicket: <!-- #123 -->\n")), 1)

    def test_rejects_legacy_and_malformed_issue_references(self):
        for ref in ("NOT-1", "#0", "#-1", "#1junk",
                    "https://example.com/issues/1", "https://github.com/a/b/pull/1",
                    "https://github.com/a/b/issues/0"):
            with self.subTest(ref=ref):
                self.assertEqual(len(check_body("## Summary\n\nok\n\nTicket: " + ref)), 1)
        self.assertEqual(len(check_title("fix: ok (NOT-1)")), 1)
        self.assertEqual(len(check_title("fix: ok (#0)")), 1)

    def test_title_gets_no_revert_exemption(self):
        self.assertEqual(len(check_title('Revert "anything" (#3)')), 1)

    def test_body_accepts_crlf_and_needs_a_ticket_key(self):
        self.assertEqual(check_body("## Summary\r\n\r\n- Does a thing.\r\n\r\nTicket: #1\r\n"), [])
        self.assertEqual(len(check_body("## Summary\n\nok\n\nTicket: https://example.com\n")), 1)


class MainTest(unittest.TestCase):
    GOOD = {"PR_TITLE": "fix: a thing (#1)", "PR_BRANCH": "fix/a-thing",
            "PR_BODY": "## Summary\n\n- ok\n\nTicket: #1\n"}

    def run_main(self, argv=(), env=None):
        with contextlib.redirect_stderr(io.StringIO()) as err:
            return main(list(argv), env if env is not None else {}), err.getvalue()

    def test_reads_pr_fields_from_env(self):
        self.assertEqual(self.run_main(env=self.GOOD)[0], 0)
        for key, bad in (("PR_TITLE", "a thing"), ("PR_BRANCH", "t3/x"), ("PR_BODY", "")):
            with self.subTest(key=key):
                self.assertEqual(self.run_main(env={**self.GOOD, key: bad})[0], 1)

    def test_arguments_override_env(self):
        self.assertEqual(self.run_main(["--title", "a thing"], self.GOOD)[0], 1)
        self.assertEqual(self.run_main(["--title", "fix: ok (#2)"], {**self.GOOD, "PR_TITLE": "bad"})[0], 0)

    def test_body_file(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "body.md")
            for text, code in (("## Summary\n\nok\n\nTicket: #1\n", 0), ("## Summary\n\nok\n", 1)):
                with open(path, "w", encoding="utf-8") as f:
                    f.write(text)
                self.assertEqual(self.run_main(["--body-file", path])[0], code)

    def test_commit_range(self):
        with tempfile.TemporaryDirectory() as d:
            git = lambda *a: subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", *a],
                                            check=True, capture_output=True)
            git("init", "-q")
            git("commit", "-q", "--allow-empty", "-m", "chore: base")
            git("commit", "-q", "--allow-empty", "-m", "feat: good")
            cwd = os.getcwd()
            os.chdir(d)
            try:
                self.assertEqual(self.run_main(["--commits", "HEAD~1..HEAD"])[0], 0)
                git("commit", "-q", "--allow-empty", "-m", "oops")
                self.assertEqual(self.run_main(["--commits", "HEAD~1..HEAD"])[0], 1)
                code, err = self.run_main(["--commits", "nope..HEAD"])
                self.assertEqual(code, 1)
                self.assertIn("git log nope..HEAD failed", err)
            finally:
                os.chdir(cwd)


if __name__ == "__main__":
    unittest.main()
