import tempfile
from pathlib import Path
import unittest

from update_release_metadata import update


class ReleaseMetadataTest(unittest.TestCase):
    def test_pagination_reruns_and_empty_notes(self):
        old = dict(tag_name="v0.2.0", html_url="https://example.org/v0.2.0", published_at="2026-10-01T00:00:00Z", draft=False, body=None)
        new = dict(old, tag_name="v0.3.0", published_at="2026-10-02T00:00:00Z", body="New notes\r\nSecond line")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            pages = [[old, dict(new, draft=True), dict(new, tag_name="other")], [new, old]]
            update(pages, root)
            first = (root / "CHANGELOG.md").read_text(encoding="utf-8")
            self.assertEqual((root / "VERSION").read_text(), "0.3.0\n")

            update(pages, root, {"v0.2.0"})
            self.assertEqual((root / "VERSION").read_text(), "0.2.0\n")
            self.assertNotIn("v0.3.0", (root / "CHANGELOG.md").read_text(encoding="utf-8"))
            self.assertLess(first.index("v0.3.0"), first.index("v0.2.0"))
            self.assertEqual(first.count("## [v0.2.0]"), 1)
            self.assertIn("No release notes provided.", first)
            self.assertIn("New notes\nSecond line", first)
            update(pages, root)
            self.assertEqual((root / "CHANGELOG.md").read_text(encoding="utf-8"), first)
            with self.assertRaises(ValueError):
                update([[]], root)
            self.assertEqual((root / "VERSION").read_text(), "0.3.0\n")


if __name__ == "__main__":
    unittest.main()
