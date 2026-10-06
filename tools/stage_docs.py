"""Stage the public site: web/ at the root, MkDocs sources in build/docs-src.

The site is world-readable. Only files listed here are published; everything
else in the repo stays private. Files under docs/ are flattened so the docs
site has no /docs/docs/ URLs; links into docs/ are rewritten to match.
"""

import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "build" / "docs-src"
SITE = ROOT / "build" / "site"
# Mirror changes in the paths: filter of .github/workflows/docs.yml.
PUBLIC = [
    "README.md",
    "CHANGELOG.md",
    "KNOWN_ISSUES.md",
    "docs/PRIVACY.md",
    "docs/TRANSACTION_CSV.md",
    "docs/brand/marks.png",
    "docs/screenshots/transaction-search/search-menu-light-large.png",
    "docs/screenshots/transaction-search/search-menu-dark-large.png",
]

shutil.rmtree(SRC, ignore_errors=True)
shutil.rmtree(SITE, ignore_errors=True)
shutil.copytree(ROOT / "web", SITE)
for rel in PUBLIC:
    dst = SRC / rel.removeprefix("docs/")
    dst.parent.mkdir(parents=True, exist_ok=True)
    if rel.endswith(".md"):
        text = (ROOT / rel).read_text(encoding="utf-8")
        dst.write_text(text.replace("](docs/", "](").replace('src="docs/', 'src="'), encoding="utf-8")
    else:
        shutil.copy2(ROOT / rel, dst)
