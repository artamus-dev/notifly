import unittest
from check_conventions import check_body, check_branch, check_commit, check_title


class ConventionsTest(unittest.TestCase):
    def test_title_ends_with_ticket_not_in_scope(self):
        self.assertEqual(check_title("feat(widgets): add goals (NOT-3)"), [])
        self.assertEqual(check_title("fix: crash on empty log (NOT-7)"), [])
        for title in ("feat(NOT-3): add goals", "feat(NOT-3): add goals (NOT-3)",
                      "feat(widgets): add goals", "Add goals (NOT-3)",
                      "feat(widgets): add goals (NOT-3) (#23)"):
            with self.subTest(title=title):
                self.assertEqual(len(check_title(title)), 1)

    def test_commits_are_conventional(self):
        self.assertEqual(check_commit("fix(parser)!: drop legacy"), [])
        self.assertEqual(check_commit('Revert "feat: x"'), [])
        self.assertEqual(len(check_commit("updated stuff")), 1)
        self.assertEqual(len(check_commit("feat:no space")), 1)

    def test_branches_are_type_slug(self):
        self.assertEqual(check_branch("feat/not-3-bulk-delete"), [])
        self.assertEqual(len(check_branch("t3/ff296e69")), 1)
        self.assertEqual(len(check_branch("Feature/X")), 1)

    def test_body_needs_summary_and_ticket(self):
        self.assertEqual(check_body("## Summary\n\n- Does a thing.\n\nTicket: NOT-1\n"), [])
        self.assertEqual(check_body("## Summary\n\nok\n\nTicket: https://x.atlassian.net/browse/NOT-1\n"), [])
        self.assertEqual(len(check_body("## Summary\n\n-\n\nTicket: NOT-1")), 1)
        self.assertEqual(len(check_body("## Summary\n\nok\n")), 1)
        self.assertEqual(len(check_body("## Summary\n\nok\n\nTicket: <!-- NOT-123 -->\n")), 1)


if __name__ == "__main__":
    unittest.main()
