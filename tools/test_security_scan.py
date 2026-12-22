"""Runs the scanner gate exactly as security-scan.yml has it, against synthetic mobsfscan reports."""
import json
import shutil
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

WORKFLOW = Path(__file__).resolve().parents[1] / ".github/workflows/security-scan.yml"
BASH = shutil.which("bash")
PARTIAL_TEXT = {"type": "PartialParsing", "path": "A.kt", "message": "Syntax error\nat line 1"}
PARTIAL_LIST = {**PARTIAL_TEXT, "type": ["PartialParsing", [{"path": "A.kt"}]]}
TIMEOUT = {"type": "Timeout", "path": "B.kt", "message": "Timeout"}
FINDING = {"android_logging": {"metadata": {"severity": "WARNING"}}}


def has_jq():
    return BASH and subprocess.run([BASH, "-c", "command -v jq"], capture_output=True).returncode == 0


@unittest.skipUnless(has_jq(), "needs bash and jq")
class ScannerGateTest(unittest.TestCase):
    def gate(self, report, scanner_exit):
        _, found, script = WORKFLOW.read_text(encoding="utf-8").partition("|| status=$?\n")
        self.assertTrue(found, "gate not found in security-scan.yml")
        with tempfile.TemporaryDirectory() as folder:
            Path(folder, "mobsfscan.json").write_text(json.dumps(report), encoding="utf-8")
            # GitHub runs steps with `bash -e`, which is what makes a failing jq check stop the job.
            return subprocess.run([BASH, "-e", "-c", f"status={scanner_exit}\n{textwrap.dedent(script)}"],
                                  cwd=folder, capture_output=True, text=True)

    def test_gate(self):
        cases = [
            ("clean", {"errors": [], "results": {}}, 0, True, 0),
            ("partial parsing as text", {"errors": [PARTIAL_TEXT], "results": {}}, 0, True, 1),
            ("partial parsing as list", {"errors": [PARTIAL_LIST], "results": {}}, 0, True, 1),
            ("timeout", {"errors": [TIMEOUT], "results": {}}, 0, False, 0),
            ("partial parsing and timeout", {"errors": [PARTIAL_LIST, TIMEOUT], "results": {}}, 0, False, 1),
            ("finding", {"errors": [], "results": FINDING}, 1, False, 0),
            ("finding and partial parsing", {"errors": [PARTIAL_LIST], "results": FINDING}, 1, False, 1),
            ("no error list", {"results": {}}, 0, False, 0),
        ]
        for name, report, scanner_exit, passes, warnings in cases:
            with self.subTest(name):
                result = self.gate(report, scanner_exit)
                self.assertEqual(result.returncode == 0, passes, result.stderr)
                self.assertEqual(result.stdout.count("::warning file=A.kt::Syntax error at line 1"), warnings)


if __name__ == "__main__":
    unittest.main()
