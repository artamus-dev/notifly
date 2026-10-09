"""Convert Simple Icons card-network marks into monochrome vector drawables.

Usage: npm pack simple-icons@16.34.0, extract it, then
    python tools/generate_card_logos.py path/to/package

Path data is CC0 (Simple Icons); the marks remain trademarks of their owners.
See docs/ACCOUNT_LOGOS.md. Like the Material Symbols, the fill is only a mask:
Icon() tints it from MaterialTheme, so no brand colour ships in the app.
"""

import re
import sys
from pathlib import Path

# Simple Icons slug -> drawable suffix. UnionPay is not in Simple Icons and falls back to symbol_credit_card.
NETWORKS = {"visa": "visa", "mastercard": "mastercard", "jcb": "jcb", "americanexpress": "amex",
            "dinersclub": "diners", "discover": "discover"}

NUMBER = re.compile(r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")
ARGS = {"M": 2, "L": 2, "H": 1, "V": 1, "C": 6, "S": 4, "Q": 4, "T": 2, "A": 7, "Z": 0}


def normalize(d: str) -> str:
    """Re-emit SVG path data with explicit separators; compact arc flags ("01.5") confuse Android's parser."""
    out, i, command = [], 0, None
    while i < len(d):
        c = d[i]
        if c.isspace() or c == ",":
            i += 1
        elif c.isalpha():
            command = c
            out.append(c)
            i += 1
        else:
            count = ARGS[command.upper()]
            for n in range(count):
                while d[i].isspace() or d[i] == ",":
                    i += 1
                if command.upper() == "A" and n in (3, 4):
                    out.append(d[i])  # Flags are always a single 0 or 1.
                    i += 1
                else:
                    match = NUMBER.match(d, i)
                    out.append(match.group())
                    i = match.end()
    return " ".join(out)


source = Path(sys.argv[1]) / "icons"
target = Path("shared/src/commonMain/composeResources/drawable")
for slug, name in NETWORKS.items():
    path = re.search(r'<path d="([^"]+)"', (source / f"{slug}.svg").read_text()).group(1)
    path = normalize(path)
    (target / f"card_{name}.xml").write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
        '    android:viewportWidth="24" android:viewportHeight="24">\n'
        f'    <path android:fillColor="#FF000000" android:pathData="{path}"/>\n'
        '</vector>\n', newline="\n")
