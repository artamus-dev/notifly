# Serena setup and diagnosis

Serena is optional code intelligence. `AGENTS.md` and `docs/agents/` remain the
project instructions; memories are navigation aids. Use filesystem tools if the
server or a capability is unavailable. An empty reference search is insufficient
evidence that a symbol is unused.

## Configuration

The project entries are `.codex/config.toml` and `.mcp.json`. They pin the same
tested Serena Git commit and Python version, use their respective client contexts,
and activate the current worktree. `.claude/settings.json` supplies Claude's startup
timeout; timeout units differ between the clients. Keep those values in config.

After changing settings, restart the client. Inspect the effective entry with
`codex mcp get serena` or `claude mcp get serena`; these client health checks can
start the configured server. Codex loads the project entry in any worktree under a
trusted parent folder. Claude approves `.mcp.json` servers per folder path, so
approve the project server once in each new worktree. A user-scope entry with the same name
does not replace
the project entry: project scope wins. To intentionally use user scope, remove or
rename the project entry for that Claude configuration, then add the user entry:

```sh
claude mcp remove serena -s user
claude mcp add-json serena "$(python -c "import json;print(json.dumps(json.load(open('.mcp.json'))['mcpServers']['serena']))")" -s user
```

The doctor accepts a project or user entry only when its command and args
match exactly; a local-scope entry, or a different command, is reported as
blocked. It does not save approvals. The client's health check may already have
started a shadowing entry before the doctor rejects it. Confirm the selected
scope, approval, and exact project command before runtime diagnosis.

`.serena/project.yml` pins Kotlin LSP to override stale user settings. Preview
builds expire. For an expiry error, choose a compatible version from the
[upstream releases](https://github.com/Kotlin/kotlin-lsp/releases) and verify it
before updating the pin. Update the Serena commit in both client entries together,
then rerun the user-scope commands above.
Python stays explicit because the tested Serena dependencies require it on Windows.

## Checks

Offline checks run in the lightweight Agent tooling workflow, including changes
limited to `.serena/`. They start no language servers and download no dependencies:

```sh
python tools/check_agent_config.py
python -m unittest discover -s tools -p 'test_*.py'
```

For runtime diagnosis, use the reusable client-aware check:

```sh
python tools/serena_doctor.py --client codex --output temp/serena-codex.json
python tools/serena_doctor.py --client claude --output temp/serena-claude.json
```

Reports distinguish configuration, actual client selection, MCP connection,
file symbols and a known-positive `Transaction` reference search. A missing caller
is a failed coverage check even when symbols work. `--symbols-only` skips reference
coverage explicitly and reports partial verification. Tool arguments follow the
advertised schema; Claude's single-project context omits management tools.
First use can download the language server and take longer than later launches.

Serena's built-in `project health-check` is useful for in-process backend diagnosis,
but its success verdict does not require reference search to succeed. The doctor
adds MCP schema and effective client selection checks, and requires known callers.
It emits only a concise report; protocol payloads and manuals stay out of output.

[Kotlin LSP](https://github.com/Kotlin/kotlin-lsp#supported-features) still lists KMP
support as upcoming and Android support as experimental. Cross-check callers with
text search and use normal Gradle checks for code changes. The optional
[JetBrains backend](https://oraios.github.io/serena/02-usage/025_jetbrains_plugin.html)
requires the Serena IDE plugin and the same indexed worktree open in Android Studio.

## Advisory reminder

`tools/serena_reminder.py` adapts the existing upstream reminder without modifying
the installed Serena package. It exempts non-code reads and emits conditional
advice, never permission decisions. Startup reminders are conditional too. A
missing or failing upstream reminder is silent.
The global hook registrations use the installed copy at
`~/.agents/tools/serena_reminder.py`; refresh that copy after changing the source:

```powershell
Copy-Item -LiteralPath tools/serena_reminder.py -Destination "$env:USERPROFILE/.agents/tools/serena_reminder.py"
```
