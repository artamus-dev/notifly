import contextlib
import io
from pathlib import Path
import tempfile
import unittest
import claims


def write(common, wt, name, text):
    d = common / "worktrees" / wt / "handoffs"
    d.mkdir(parents=True, exist_ok=True)
    (d / name).write_text(text)
    return d


def run(*args):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = claims.main(list(args))
    return code, out.getvalue()


class ClaimsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.common = Path(self.tmp.name)
        self.own = write(self.common, "a", "1.md", "Branch: t3/a\nSECRET body KI-025 KI-003 KI-025\n")
        write(self.common, "b", "2.md", "- Branch: t3/b\nKI-030\n")

    def tearDown(self):
        self.tmp.cleanup()

    def test_lists_sorted_unique_ids_without_body(self):
        _, text = run("--common-dir", str(self.common))
        self.assertIn("a: Branch: t3/a;", text)
        self.assertIn("KI-003, KI-025", text)
        self.assertNotIn("SECRET", text)

    def test_filters_by_id(self):
        _, text = run("--common-dir", str(self.common), "KI-030")
        self.assertIn("b:", text)
        self.assertNotIn("a:", text)

    def test_exclude_self(self):
        from unittest.mock import patch
        with patch.object(claims, "git_path", return_value=self.own):
            _, text = run("--common-dir", str(self.common), "--exclude-self")
        self.assertNotIn("a:", text)
        self.assertIn("b:", text)


if __name__ == "__main__":
    unittest.main()
