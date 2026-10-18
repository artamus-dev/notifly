"""Sum JUnit XML results under */build/test-results/<task>/ per module."""
import argparse
from pathlib import Path
import xml.etree.ElementTree as ET


def summarize(root, task):
    modules = {}
    for xml in sorted(Path(root).glob(f"*/build/test-results/{task}/*.xml")):
        suite = ET.parse(xml).getroot()
        counts = modules.setdefault(xml.parents[3].name, [0, 0, 0, 0])
        for i, key in enumerate(("tests", "skipped", "failures", "errors")):
            counts[i] += int(suite.get(key, 0))
    return modules


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--task", default="testDebugUnitTest")
    parser.add_argument("--root", default=".")
    args = parser.parse_args(argv)
    modules = summarize(args.root, args.task)
    if not modules:
        print(f"no JUnit XML found for {args.task} under {args.root}")
        return 2
    for name, c in modules.items():
        print(f"{name}: tests {c[0]}, skipped {c[1]}, failed {c[2]}, errors {c[3]}")
    total = [sum(c[i] for c in modules.values()) for i in range(4)]
    print(f"total: tests {total[0]}, skipped {total[1]}, failed {total[2]}, errors {total[3]}")
    return 1 if total[2] or total[3] else 0


if __name__ == "__main__":
    raise SystemExit(main())
