"""List KI claims found in other sessions' handoff files (fields only, never body text)."""
import argparse
import datetime
from pathlib import Path
import re
import subprocess

KI = re.compile(r"KI-\d{3}")


def git_path(*args):
    return Path(subprocess.check_output(["git", "rev-parse", "--path-format=absolute", *args], text=True).strip())


def handoff_files(common):
    files = sorted(common.glob("worktrees/*/handoffs/*.md")) + sorted(common.glob("handoffs/*.md"))
    return files


def claim(path):
    text = path.read_text(encoding="utf-8", errors="replace")
    branch = next((l.strip() for l in text.splitlines() if l.strip().lstrip("-* ").startswith("Branch:")), "Branch: ?")
    day = datetime.date.fromtimestamp(path.stat().st_mtime).isoformat()
    return path.parent.parent.name, branch, day, sorted(set(KI.findall(text)))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ids", nargs="*", help="only handoffs mentioning these KI ids")
    parser.add_argument("--exclude-self", action="store_true")
    parser.add_argument("--common-dir", type=Path, help="override git common dir (tests)")
    args = parser.parse_args(argv)
    common = args.common_dir or git_path("--git-common-dir")
    skip = git_path("--git-path", "handoffs").resolve() if args.exclude_self else None
    for path in handoff_files(common):
        if skip and path.parent.resolve() == skip:
            continue
        name, branch, day, ids = claim(path)
        if args.ids and not set(args.ids) & set(ids):
            continue
        print(f"{name}: {branch}; {day}; {', '.join(ids) or '-'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
