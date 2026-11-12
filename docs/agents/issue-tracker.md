# Issue tracker: GitHub Issues

Issues and specs live in GitHub Issues on `artamus-dev/notifly`, next to the code and pull requests.
Use the `gh` CLI.

- Read: `gh issue view 12 --comments`.
- List: `gh issue list`, e.g. `gh issue list --label bug`.
- Create: `gh issue create --title ... --body-file FILE --label ...`.
- Comment: `gh issue comment 12 --body-file FILE`.
- Labels: `gh issue edit 12 --add-label ... --remove-label ...`.
- Close: `gh issue close 12`; a merged PR with `Closes #12` closes it automatically.

Reference an issue as `#12` in commits, comments and PR bodies. A PR body names its issue on a
`Closes #12` line, or `Refs #12` when the PR does not finish it; CI checks that line.

Bugs use the `bug` label, features the `enhancement` label. Split a broad feature into
issues and link them with task lists (`- [ ] #13`). List blockers under "Blocked by" in the
description so the issue reads standalone.

Publishing to the issue tracker means creating a GitHub issue.
Fetching an issue means reading it and its comments.
Label vocabulary is in `triage-labels.md`.

## Pull requests as a triage surface

PRs as a request surface: no.
