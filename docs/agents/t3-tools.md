# T3 Code tools for agents

Names below omit the harness prefix `mcp__t3_code__`. This is a routing guide, not an
API schema: tool names, availability, model IDs, arguments and permissions come from
the live catalog. Listing a tool does not establish authorization to use it.

Canonical reference: Notifly `docs/agents/t3-tools.md`. The installed cross-project
copy is `~/.agents/tools/t3-code.md`; refresh it from the canonical file after edits.
Neither copy promises that every future session exposes the same tools.

## Discover only what the task needs

In Codex code mode, list names first, then read the definition of the selected tool:

```js
const matches = ALL_TOOLS.filter(t => t.name.startsWith("mcp__t3_code__") &&
  /delegate_task|task_status|orchestrator_capabilities/.test(t.name));
text(matches.map(t => ({name: t.name, summary: t.description.split("\n")[0].slice(0,180)})));
// Next call: inspect only the chosen tool's description/schema, in bounded slices.
```

Call `orchestrator_capabilities({search:"MODEL"})` for current providers, models,
option descriptors and inherited settings. A catalog listing is not evidence that
a provider has quota. Validate the returned selection and actual task status.
If T3 tools are initially absent, make one direct
`tools.mcp__t3_code__orchestrator_capabilities({})` attempt before declaring them unavailable.

For ACP environments that do not expose the injected tools, use the documented
`T3_ACP_MCP_NODE` transport; do not guess an executable path. PowerShell:

```powershell
$env:ELECTRON_RUN_AS_NODE = '1'
$t3Args = @()
if ($env:T3_ACP_MCP_ENTRYPOINT) { $t3Args += $env:T3_ACP_MCP_ENTRYPOINT }
$t3Args += @('acp-mcp-call', 'orchestrator_capabilities', '{}')
& $env:T3_ACP_MCP_NODE @t3Args
```

## Choose the correct ownership boundary

Before delegation, handoff updates, quota/context recovery or review, read
`~/.agents/tools/agent-task.md`.

- Child work: `delegate_task`. Supply the complete scoped brief; conversation
  history is not copied. Use `isolation:"worktree"` when the child needs a separate
  checkout. It starts at the parent's local commit, excluding uncommitted edits.
- Model options: put supported IDs/values in `target.options`. For Codex,
  `{reasoningEffort:"medium"}` is an example, only after checking descriptors.
  Options inherited for the same provider/model also require T3 delegation.
- Ordinary top-level conversation: `t3_thread_launch`, only when the user asks
  for a separate thread. Select its workspace explicitly. Omitting workspace
  strategy selects the project root, not the caller's worktree.
- `create_threads` batches top-level conversations in the caller's checkout;
  it is not a substitute for child delegation or isolated worktrees.
- `t3_worktree_handoff` moves the calling thread. A shell `cd` or
  `git worktree add` in another agent's prompt does not change T3's binding.
- Independent review round: call `delegate_task` again with the original brief,
  findings, responses and unresolved objections. Use a new request ID per round,
  stable on retries. Do not send the next review round to `childThreadId`.

## Recover delegated work without duplicating it

Retain `taskId`, `childThreadId`, `childRunId`, request ID, selected provider/model
and options. Application-owned tasks survive the parent's tool-memory reset.

1. Follow the tool result's `next` and completion wakeup; inspect `task_status`
   only when permitted by that mechanism, not as a running-task poll. `status` and `summary` describe
   the original task; a published result remains stable.
2. Inspect `workState`, `hasPendingChildRuns`, `latestTerminalRunId`,
   `latestTerminalStatus` and latest result/summary fields. A completed turn with
   pending work is not a completed assignment. A different later terminal run may
   supersede an original failure; a null latest summary can mean it equals the original.
3. If evidence is inconsistent, read the matching `childThreadId` using
   `t3_thread_read` with bounded `runLimit`, `limit` and `maxCharsPerItem`.
   Recover truncated text via `itemId` and `nextTextOffset`. An active run or
   queued work is a reason to wait, not launch a duplicate.
4. A usage-limit message alone does not prove that an automatic resume is scheduled.
   A resume notification may contain a different task ID: retain that ID explicitly.
   The current schema exposes no general successor-task or scheduled-resume field.
   If neither task nor matching thread exposes the successor, report recovery as
   unresolved; do not synthesize success or assume a retry is running.
5. Retry only after establishing there is no active work, using an authorized
   provider/model and a compact fresh brief. Preserve completed findings.

In Notifly, classify captured responses with the existing helper:

```powershell
python tools/task_result.py temp/task.json --details
python tools/task_result.py temp/task.json --thread temp/thread.json --details
```

The helper separates execution from result readiness and rejects mismatched
thread IDs. It consumes saved evidence; it cannot discover or resume T3 work.

When a child asks a question, use the pending-request tools on that exact child
thread. A pending approval is not permission for the parent to approve it.
Read the fresh request and respect the original approval holder.

## Report progress once, finish once

Keep the parent's plan/progress record authoritative: completed scopes, active
task IDs, pending scopes and blockers. During work, publish concise commentary
when the state changes. Do not repeat each child report as a final audit.

Async tasks wake the parent on completion. If no independent work remains, end
the turn with one short waiting status identifying the remaining scope; do not
poll or manufacture a final report. On wake, incorporate the result and continue.
Publish one consolidated result when required scopes are complete. The API has
no separate agent-facing “waiting summary” card; this workflow reduces duplicate
messages but does not change T3's renderer or scheduler.

## Browser, visuals and devices

- Browser: `preview_status`, then `preview_open` if no automation-capable tab
  exists. Use snapshot locators. Inspect user tabs by their `tabId`; while
  ownership is `human`, read snapshots or open your own tab. Mutating a user tab
  requires it to be unclaimed. Use saved `profileId` only when appropriate.
- Correct actionable preview errors. Fall back only when tools are absent,
  opening is explicitly unsupported, the requested workflow names another
  browser, or the same step fails twice; report the raw failure.
- Inline visuals: validate with `html_preview`, then publish with `html_render`.
  Preview does not publish. Files/media stay in their native output channel.
- Devices: inventory with `device_list`; ownership comes from the repository
  claim workflow, not the panel. After a claim, `device_open` returns the exact
  `agent-device` launcher and host/session flags. Keep them on every command.
  `device_close(shutdown:true)` is reserved for a device this session launched
  and still owns. In Notifly follow `docs/agents/workflow.md` and use `debug`.

## PRs, schedules and secrets

- Register every PR worked on with `link_pull_request` immediately, including
  each stack layer. Before finishing, reconcile `list_thread_pull_requests`.
  Creating a PR through GitHub/gh does not register it with T3.
- When asked to monitor, use `watch_pull_request` and end the turn. T3 wakes the
  parent; children return head SHA and pending state without watching.
  Call `unwatch_pull_request` when handing monitoring back.
- Schedules are persistent external actions. Pass `schedule` as a structured
  object: interval `{type:"interval",everyMs:3600000}`, wall clock
  `{type:"fixed_time",timeOfDay:"09:00",weekdays:[1,2,3,4,5]}`, or
  `{type:"webhook"}`. Report returned cadence/next run or the webhook URL.
  Default runs return to this thread; use a fresh thread only when requested.
- Obtain secrets with `request_secret`, never in chat. Pass the single-use
  `secretRef` directly to the consuming tool. Never echo or persist a secret.
- Project deletion, queue cancellation, configuration changes and remote messages
  are mutations. Tool availability grants no extra authority.
