"""Check dependency metadata without treating remote license-text drift as stale dependencies."""
import json
from pathlib import Path
import subprocess
import sys


DEFINITIONS = "shared/src/commonMain/composeResources/files/aboutlibraries.json"


def dependency_metadata(document):
    # AboutLibraries fetches SPDX text remotely; its content can change without a dependency update.
    for license_id, license in document["licenses"].items():
        content = license.pop("content", None)
        if not isinstance(content, str) or not content.strip():
            raise ValueError(f"Missing license text: {license_id}")
    return document


def main():
    root = Path(__file__).resolve().parents[1]
    committed = subprocess.check_output(
        ["git", "show", f"HEAD:{DEFINITIONS}"], cwd=root, text=True, encoding="utf-8"
    )
    try:
        expected = dependency_metadata(json.loads(committed))
        actual = dependency_metadata(json.loads((root / DEFINITIONS).read_text(encoding="utf-8")))
        if expected != actual:
            raise ValueError("Dependency metadata changed; regenerate and commit library definitions with the dependency update")
    except (ValueError, KeyError) as error:
        print(error, file=sys.stderr)
        return 1
    print("Library dependency metadata is current; license texts are present")
    return 0


if __name__ == "__main__":
    sys.exit(main())
