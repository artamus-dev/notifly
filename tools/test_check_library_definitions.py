import copy
import unittest

from check_library_definitions import dependency_metadata


class LibraryDefinitionsTest(unittest.TestCase):
    def setUp(self):
        self.document = {
            "libraries": [{"uniqueId": "example:library", "artifactVersion": "1.0", "licenses": ["MIT"]}],
            "licenses": {"MIT": {"name": "MIT", "content": "License notice"}},
        }

    def test_remote_text_drift_does_not_change_dependency_metadata(self):
        updated = copy.deepcopy(self.document)
        updated["licenses"]["MIT"]["content"] = "Updated upstream notice"
        self.assertEqual(dependency_metadata(self.document), dependency_metadata(updated))

    def test_dependency_and_license_metadata_changes_are_detected(self):
        for change in ("version", "library", "license"):
            with self.subTest(change=change):
                updated = copy.deepcopy(self.document)
                if change == "version":
                    updated["libraries"][0]["artifactVersion"] = "2.0"
                elif change == "library":
                    updated["libraries"].append({"uniqueId": "example:other"})
                else:
                    updated["licenses"]["MIT"]["name"] = "Other"
                self.assertNotEqual(dependency_metadata(copy.deepcopy(self.document)), dependency_metadata(updated))

    def test_missing_or_empty_license_text_fails(self):
        for content in (None, "", "  ", 0):
            with self.subTest(content=content):
                updated = copy.deepcopy(self.document)
                updated["licenses"]["MIT"]["content"] = content
                with self.assertRaisesRegex(ValueError, "Missing license text"):
                    dependency_metadata(updated)


if __name__ == "__main__":
    unittest.main()
