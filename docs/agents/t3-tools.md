# T3 Code tools for agents

Reference snapshot: 2026-10-27, 83 tools exposed to this session. Names below omit the
harness prefix `mcp__t3_code__`. This is a routing guide, not an API schema:
availability, model IDs, arguments and permissions come from the live catalog.
Listing a tool does not establish authorization to use it.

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

## Tool inventory

Read the live schema for arguments before calling a tool. The groups below cover
all 83 T3 tools in the snapshot; they do not include GitHub connector or native
Codex tools.

### Delegation

- `orchestrator_capabilities` — List the V2 provider instances, a short list of their models from the same live catalog as the composer, inherited runtime settings, and app-owned orchestration features available to this caller.
- `delegate_task` — Create a child task with explicit model/options and optional isolated worktree; retain its task ID.
- `task_status` — Read original result, current work state, pending child work and later terminal-run evidence.
- `task_cancel` — Stop the delegated task and its queued/live child work; dispose automatic parent delivery.

### Threads and worktrees

- `create_threads` — Needs an agent running inside a T3 thread.
- `t3_thread_configuration` — Read a thread's provider/model selection and modes.
- `t3_thread_configure` — Set a thread's provider, model and options with the existing selection command.
- `t3_thread_fork` — Fork a thread from a stable run or checkpoint using the existing fork command.
- `t3_thread_interrupt` — Request interruption of a running turn in any T3 thread in this environment.
- `t3_thread_launch` — Create an ordinary TOP-LEVEL thread with an explicit workspace binding before its agent starts.
- `t3_thread_list` — List T3 threads in a project, newest first.
- `t3_thread_merge_back` — Merge context from a thread back to a related thread in the same project.
- `t3_thread_organize` — Pin, snooze, settle, archive, or mark a thread unread.
- `t3_thread_read` — Read durable state and a paginated timeline from any T3 thread in this environment.
- `t3_thread_search` — Search active thread titles and content with the app's existing bounded search.
- `t3_thread_send` — Send a message to any T3 thread in this environment.
- `t3_thread_send_attachments` — Send uploaded attachments to this thread or any other thread in this environment.
- `t3_thread_transfers` — Read context transfer status for a thread.
- `t3_thread_update` — Update metadata for a thread.
- `t3_thread_wait` — Wait for a T3 thread run to reach a terminal durable state.
- `t3_worktree_handoff` — Move the calling thread into a new Git worktree; does not move another thread.
- `t3_worktree_list` — List branch refs and their associated checkout paths for a thread's workspace (omit threadId for this thread) using the app's ref inventory.
- `t3_worktree_status` — Read the calling thread's workspace binding, branch and project root.

### Browser

- `preview_click` — Click exactly one target in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_dialog` — Accept or dismiss the server browser dialog reported by preview_status.
- `preview_drag` — Drag one element onto another in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_evaluate` — Evaluate JavaScript in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_hover` — Move the mouse over exactly one target in the tab selected by tabId, or this agent session's current tab when omitted, to reveal hover menus and tooltips.
- `preview_navigate` — Navigate a collaborative browser tab.
- `preview_open` — Initialize a collaborative browser tab and open its thread-bound inline preview by default.
- `preview_press` — Press one keyboard key in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_recording_start` — Start recording the collaborative browser tab selected by tabId, or this agent session's current tab when omitted.
- `preview_recording_stop` — Stop recording the collaborative browser tab selected by tabId, or this agent session's current tab when omitted, and transfer the compressed recording once (up to 50 MiB) to an evidence file readable in this agent's environment.
- `preview_resize` — Resize a collaborative browser tab, optionally selected by tabId.
- `preview_scroll` — Scroll the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_select` — Choose options in one native <select> in the tab selected by tabId, or this agent session's current tab when omitted, by option value or visible label.
- `preview_set_appearance` — Emulate prefers-color-scheme in a collaborative browser tab, optionally selected by tabId.
- `preview_snapshot` — Inspect a page before interacting.
- `preview_status` — Report whether a collaborative browser tab is automation-capable, including its control owner, pending dialog, URL, title, visibility, loading state, viewport mode, and measured CSS-pixel size.
- `preview_type` — Insert literal text into one input in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_upload` — Give files on the environment to the page in the tab selected by tabId, or this agent session's current tab when omitted.
- `preview_wait_for` — Wait in the tab selected by tabId, or this agent session's current tab when omitted, until all supplied locator, selector, text, and URL conditions match.
- `t3_preview_close` — Close one preview tab owned by this thread through the normal server/host tab lifecycle.
- `t3_preview_list` — List this thread's preview tabs.

### Devices and inline visuals

- `device_close` — Remove a device from this thread's Device panel.
- `device_list` — List iOS Simulators and Android Emulators on this environment's device hosts, which platforms each host can run, and which devices are already open in this thread's Device panel.
- `device_open` — Open a simulator or emulator for this thread: boots it if needed, starts its live stream, and shows it in the user's Device panel so they can watch.
- `device_screenshot` — Capture the current screen of an open device as a PNG image.
- `html_preview` — Render an HTML page in T3's headless browser and get back a PNG screenshot, contentHeight (the height the page needs at this width), and its console output: log, info, warning, error, and uncaught exceptions, with stack traces pointing into page.html.
- `html_render` — Show a finished HTML page (chart, table, diagram, collage, mockup) inline in this thread, above your final text reply; call it before writing that reply.

### Pull requests

- `link_pull_request` — Register every pull request you open for this thread, including each layer of a stack, right after creating it.
- `list_thread_pull_requests` — List the pull requests linked to a thread (omit threadId for this thread) with their last known host state, and how they chain into stacks (bottom to top).
- `read_pull_request_guide` — Read a pull request's stored review guide and its run: run.Running while one is being written, run.Failed with the reason when the last one failed, guide null when none was written.
- `unlink_pull_request` — Remove a pull request link from this thread, for example after closing a pull request you opened by mistake.
- `unwatch_pull_request` — Stop T3 Code from watching a pull request for this thread.
- `watch_pull_request` — Have T3 Code watch an open pull request for this thread, linking it first if needed.
- `write_pull_request_guides` — Write review guides for up to 20 pull requests, the tour a maintainer reads in a pull request's Guide tab.

### Schedules and secrets

- `delete_scheduled_task` — Permanently delete a scheduled task by scheduledTaskId (from list_scheduled_tasks).
- `list_scheduled_tasks` — List recurring scheduled tasks in a project (omit projectId for the calling thread's project, or every project when there is no calling thread), including their id, schedule, prompt, enabled state, bound thread, next run time, and last run status.
- `request_secret` — Ask the user for a secret (a token, API key, signing secret, password) through a private card in this thread, and wait for them to answer.
- `run_scheduled_task_now` — Run a scheduled task now through the existing scheduler.
- `schedule_task` — Create persistent work in the app scheduler that runs even when no turn is active.
- `update_scheduled_task` — Update an existing scheduled task by scheduledTaskId (from list_scheduled_tasks).

### Projects, environment, attachments and queues

- `t3_attachment_discard` — Discard a pending upload.
- `t3_attachment_prepare_upload` — Create the app's signed upload URL.
- `t3_environment_preferences_update` — Update selected environment-wide preferences through normal settings persistence and notifications.
- `t3_environment_read` — Read this server's identity and selected environment preferences.
- `t3_pending_request_list` — List pending user questions in a thread.
- `t3_pending_request_read` — Read a pending user question.
- `t3_pending_request_respond` — Answer a pending user-input request using the existing runtime response command.
- `t3_project_clone` — Clone a repository using the app's source-control service.
- `t3_project_create` — Register a project directory through the existing project service.
- `t3_project_delete` — Delete a project using the existing project deletion lifecycle.
- `t3_project_list` — List registered projects in this environment.
- `t3_project_read` — Read a registered project in this environment, including its workspace and saved scripts.
- `t3_project_update` — Update a registered project's settings.
- `t3_queue_cancel` — Cancel a queued run using the existing queue command.
- `t3_queue_edit` — Replace a queued message's text, preserving its attachments.
- `t3_queue_list` — List queued messages in delivery order.
- `t3_queue_promote_to_steer` — Deliver a queued message as steering to the specified active run.
- `t3_queue_read` — Read up to 16,000 characters of a queued message.
- `t3_queue_reorder` — Move a queued run before another queued run, or to the end with beforeRunId=null.
- `t3_workflow_stop` — Stop one running Claude workflow in a T3 thread.

