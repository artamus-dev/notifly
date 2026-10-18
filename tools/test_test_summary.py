import contextlib
import io
from pathlib import Path
import tempfile
import unittest
import test_summary


def suite(root, module, name, tests, skipped=0, failures=0, errors=0, task="testDebugUnitTest"):
    d = Path(root) / module / "build/test-results" / task
    d.mkdir(parents=True, exist_ok=True)
    (d / f"{name}.xml").write_text(
        f'<testsuite tests="{tests}" skipped="{skipped}" failures="{failures}" errors="{errors}"/>')


def run(*args):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = test_summary.main(list(args))
    return code, out.getvalue()


class SummaryTest(unittest.TestCase):
    def test_sums_per_module_and_total(self):
        with tempfile.TemporaryDirectory() as d:
            suite(d, "shared", "a", 3, skipped=1)
            suite(d, "shared", "b", 2)
            suite(d, "app", "c", 4)
            code, text = run("--root", d)
        self.assertEqual(0, code)
        self.assertIn("shared: tests 5, skipped 1, failed 0, errors 0", text)
        self.assertIn("total: tests 9, skipped 1, failed 0, errors 0", text)

    def test_failures_exit_1(self):
        with tempfile.TemporaryDirectory() as d:
            suite(d, "shared", "a", 3, failures=1)
            self.assertEqual(1, run("--root", d)[0])

    def test_missing_xml_exit_2_and_task_selects(self):
        with tempfile.TemporaryDirectory() as d:
            suite(d, "shared", "a", 3, task="other")
            self.assertEqual(2, run("--root", d)[0])
            self.assertEqual(0, run("--root", d, "--task", "other")[0])


if __name__ == "__main__":
    unittest.main()
