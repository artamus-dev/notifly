# Issue tracker: GitHub

Issues and specs live in GitHub Issues for `kryoware/notifly`.
Use `gh` from this repository.

- Read: `gh issue view <number> --comments`.
- List: `gh issue list --state open --json number,title,body,labels`.
- Create: `gh issue create --title "..." --body-file <file>`.
- Comment: `gh issue comment <number> --body-file <file>`.
- Labels: `gh issue edit <number> --add-label "..." --remove-label "..."`.
- Close: `gh issue close <number>`.

Use a file containing actual newlines for multiline bodies.
Publishing to the issue tracker means creating a GitHub issue.
Fetching a ticket means reading the issue and its comments.

## Pull requests as a triage surface

PRs as a request surface: no.
