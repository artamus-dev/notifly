# Issue tracker: Jira

Issues and specs live in Jira project `NOT` (notifly) on `bsumatra.atlassian.net`.
Use the Atlassian MCP tools (`mcp__*atlassian__*`); pass `bsumatra.atlassian.net`
as `cloudId`, or resolve it with `getAccessibleAtlassianResources`.
Code and pull requests stay on GitHub (`kryoware/notifly`).

- Read: `getJiraIssue` with the key (e.g. `NOT-12`); comments are included.
- List: `searchJiraIssuesUsingJql`, e.g. `project = NOT AND statusCategory != Done`.
- Create: `createJiraIssue` with `projectKey: "NOT"`, Markdown description, labels in
  `additional_fields`.
- Comment: `addCommentToJiraIssue`.
- Labels and fields: `editJiraIssue`.
- Close: `getTransitionsForJiraIssue`, then `transitionJiraIssue` to Done.

Issue types: `Task` is the default. Use `Feature` for a broad capability split into
`Subtask`s (create with `parent`), `Bug` for broken behaviour, `Epic` to group work.

Blocking edges use the native `Blocks` link via `createIssueLink`: `inwardIssue` is the
blocker, `outwardIssue` is the blocked issue. Still list blockers under "Blocked by" in
the description so the ticket reads standalone.

Publishing to the issue tracker means creating a Jira issue in `NOT`.
Fetching a ticket means reading the issue and its comments.
Label vocabulary is in `triage-labels.md`; Jira labels use the same names.

## Pull requests as a triage surface

PRs as a request surface: no.
