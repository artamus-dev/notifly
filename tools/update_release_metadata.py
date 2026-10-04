"""Mirror published GitHub release notes and the newest published version."""

import json
from pathlib import Path
import re
import sys


def update(pages, root, merged_tags=None):
    releases = {
        release["tag_name"]: release
        for page in pages
        for release in page
        if not release["draft"]
        and release.get("published_at")
        and (merged_tags is None or release["tag_name"] in merged_tags)
        and re.fullmatch(r"v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?", release["tag_name"])
    }
    releases = sorted(releases.values(), key=lambda release: release["published_at"], reverse=True)
    if not releases:
        raise ValueError("No published versioned releases; leaving metadata unchanged")
    sections = ["# Changelog", "Generated from published GitHub releases. Do not edit by hand."]
    for release in releases:
        sections.append(
            f'## [{release["tag_name"]}]({release["html_url"]}) — {release["published_at"][:10]}\n\n'
            + (release.get("body") or "No release notes provided.").replace("\r\n", "\n").strip()
        )
    (root / "CHANGELOG.md").write_text("\n\n".join(sections) + "\n", encoding="utf-8")
    (root / "VERSION").write_text(releases[0]["tag_name"].removeprefix("v") + "\n", encoding="utf-8")


if __name__ == "__main__":
    merged_tags = set(Path(sys.argv[2]).read_text().splitlines()) if len(sys.argv) > 2 else None
    update(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8-sig")), Path(__file__).resolve().parents[1], merged_tags)
