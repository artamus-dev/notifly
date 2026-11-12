"""Check commit subjects, branch name, PR title and PR body against the repo conventions.

Usage: check_conventions.py [--title T] [--branch B] [--body-file F] [--commits RANGE]
CI passes the PR title, branch and body through PR_TITLE, PR_BRANCH and PR_BODY so they are never shell-interpolated.
"""
import argparse
import os
import re
import subprocess
import sys

TYPES = "feat|fix|refactor|perf|docs|test|chore|ci|build|spike"
TICKET = r"#[1-9]\d*"
LEGACY_TICKET = r"[A-Z][A-Z0-9]*-\d+"
COMMIT = re.compile(rf"^(?:{TYPES})(?:\(([a-z0-9][a-z0-9._/-]*)\))?!?: \S.*$")
TITLE_TICKET = re.compile(rf" \({TICKET}\)$")
BRANCH = re.compile(rf"^(?:{TYPES})/[a-z0-9][a-z0-9._-]*$")
TICKET_REF = re.compile(
    rf"^Ticket: (?:{TICKET}|https://github\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/issues/[1-9]\d*)[ \t]*\r?$", re.M)
COMMENT = re.compile(r"<!--.*?-->", re.S)
SUMMARY = re.compile(r"^## Summary[ \t]*\r?\n(.*?)(?=^(?:##|Ticket:)|\Z)", re.S | re.M)


def check_commit(subject):
    if subject.startswith('Revert "'):
        return []
    m = COMMIT.match(subject)
    if not m:
        return [f'commit "{subject}" must be "type(scope): subject" with type in {TYPES}']
    if m.group(1) and re.fullmatch(LEGACY_TICKET, m.group(1), re.I):
        return [f'commit "{subject}": the ticket is not a scope']
    return []


def check_title(title):
    t = TITLE_TICKET.search(title)
    if not t:
        return [f'PR title "{title}" must end with the ticket, e.g. "feat(scope): subject (#123)"']
    subject = title[:t.start()]
    if TITLE_TICKET.search(subject) or not COMMIT.match(subject):
        return [f'PR title "{title}" must be "type(scope): subject (#123)" with type in {TYPES}']
    return check_commit(subject)


def check_branch(branch):
    return [] if BRANCH.match(branch) else [f'branch "{branch}" must be "<type>/<slug>" with type in {TYPES}']


def check_body(body):
    errors = []
    m = SUMMARY.search(body)
    summary = re.sub(r"^-\s*$", "", COMMENT.sub("", m.group(1)), flags=re.M).strip() if m else ""
    if not summary:
        errors.append("PR body needs a filled '## Summary' section (use .github/pull_request_template.md)")
    if not TICKET_REF.search(COMMENT.sub("", body)):
        errors.append("PR body needs a 'Ticket: #123' line")
    return errors


def main(argv, env):
    p = argparse.ArgumentParser()
    p.add_argument("--title", default=env.get("PR_TITLE"))
    p.add_argument("--branch", default=env.get("PR_BRANCH"))
    p.add_argument("--body-file")
    p.add_argument("--commits")
    a = p.parse_args(argv)
    body = open(a.body_file, encoding="utf-8").read() if a.body_file else env.get("PR_BODY")
    errors = []
    if a.title is not None:
        errors += check_title(a.title)
    if a.branch is not None:
        errors += check_branch(a.branch)
    if body is not None:
        errors += check_body(body)
    if a.commits:
        log = subprocess.run(["git", "log", "--no-merges", "--format=%s", a.commits],
                             capture_output=True, text=True, encoding="utf-8")
        if log.returncode:
            errors.append(f"git log {a.commits} failed: {log.stderr.strip()}")
        else:
            for subject in filter(None, log.stdout.splitlines()):
                errors += check_commit(subject)
    for e in errors:
        print(f"error: {e}", file=sys.stderr)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:], os.environ))
