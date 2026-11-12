# Issue tracker: GitHub Issues

Issues and specs live in the current GitHub repository (`artamus-dev/notifly`).
Resolve the repository from `git remote get-url origin` when working in a fork.
GitHub Issues is the active tracker; Jira keys are historical references only.

## Work an issue

1. Read the issue and all comments: `gh issue view NUMBER --json title,body,comments`.
2. Search existing open and closed issues before creating one:
   `gh issue list --state all --search "SEARCH TERMS"`.
3. Create with `gh issue create --title "TITLE" --body-file temp/issue.md`.
   Include the problem, expected behaviour, acceptance criteria and blockers.
   Use labels from `triage-labels.md`; inspect `gh label list` for available names.
4. Record progress or missing information with
   `gh issue comment NUMBER --body-file temp/comment.md`.
5. Reference `#NUMBER` in the PR title and `Ticket: #NUMBER` in its body.
   Add `Closes #NUMBER` only when merging the PR completes that issue.
   For a remaining task, update the issue with the exact unfinished scope.

For another repository, pass `--repo OWNER/REPO` explicitly and use its full issue
URL in the PR body. When merging completes that external issue, use
`Closes OWNER/REPO#NUMBER`. Read the issue and comments before changing its state or labels.
Use `gh issue edit` for labels and `gh issue close` when completion is verified.

## Relationships and history

Use issue task lists for child work and a "Blocked by" section with issue links
for dependencies. Each child issue carries its own acceptance criteria.
Preserve old Jira references in historical records. When an old key is supplied,
search GitHub for that key and work from the matching issue; if absent, create a
GitHub issue from the available specification and record the old key for traceability.
Keep unavailable specification details explicit rather than guessing them.

Publishing to the tracker means creating a GitHub issue. PRs carry implementation
and review; requests and specifications belong in issues.
