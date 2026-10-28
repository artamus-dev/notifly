"""Classify saved T3 responses and optionally correlate a child thread's resumed work."""
import argparse
import json
from pathlib import Path


ACTIVE = {'queued', 'preparing', 'starting', 'waiting', 'running'}
TERMINAL = {'completed', 'failed', 'cancelled', 'interrupted', 'rolled_back'}


def _payload(result):
    if not isinstance(result, dict):
        return {}, 'unknown'
    if result.get('isError') or result.get('error'):
        return {}, 'failed'
    if 'structuredContent' in result:
        return _payload(result['structuredContent'])
    if 'content' in result:
        content = result['content']
        if not isinstance(content, list) or any(not isinstance(b, dict) for b in content):
            return {}, 'unknown'
        texts = [b.get('text') for b in content if b.get('type') == 'text']
        if len(texts) != 1:
            return {}, 'unknown'
        try:
            return _payload(json.loads(texts[0]))
        except (ValueError, TypeError):
            return {}, 'unknown'
    return result, None


def details(result, thread=None):
    """Separate immutable original status, latest result, and current execution.

    Thread evidence must match childThreadId. Missing resume scheduling evidence
    never implies that a failed task will resume.
    """
    task, error = _payload(result)
    original = {
        'taskId': task.get('taskId'), 'runId': task.get('childRunId'),
        'threadId': task.get('childThreadId'), 'status': task.get('status'),
        'summary': task.get('summary'),
        'resultContextTransferId': task.get('resultContextTransferId'),
    }
    latest = dict(original)
    current = {key: original[key] for key in ('taskId', 'runId', 'threadId', 'status')}
    current['evidence'] = 'task_status'
    pending = task.get('hasPendingChildRuns', False)
    work = task.get('workState')
    if not isinstance(pending, bool) or (work is not None and work not in (
            'working', 'waiting_for_children', 'result_available')):
        error = error or 'unknown'
    status = task.get('status')
    if not isinstance(status, str) or status not in ACTIVE | TERMINAL or not task.get('taskId'):
        error = error or 'unknown'
        current['status'] = 'unknown'
    for key in ('taskId', 'childRunId', 'childThreadId', 'latestTerminalRunId'):
        if task.get(key) is not None and not isinstance(task[key], str):
            error = error or 'unknown'

    terminal_status = task.get('latestTerminalStatus')
    terminal_run = task.get('latestTerminalRunId')
    if terminal_status is not None:
        if not isinstance(terminal_status, str) or terminal_status not in TERMINAL:
            error = error or 'unknown'
        else:
            latest.update(status=terminal_status, runId=terminal_run,
                          summary=task.get('latestTerminalSummary') if task.get('latestTerminalSummary')
                          is not None else task.get('summary'),
                          resultContextTransferId=task.get('latestTerminalResultContextTransferId')
                          if task.get('latestTerminalResultContextTransferId') is not None
                          else task.get('resultContextTransferId'))
            # Success supersedes failure only with a distinct later run identity.
            if terminal_status != 'completed' or (
                    terminal_run and original['runId'] and terminal_run != original['runId']):
                current.update(status=terminal_status, runId=terminal_run)

    if thread is not None:
        snapshot, thread_error = _payload(thread)
        info = snapshot.get('thread')
        runs = snapshot.get('recentRuns', [])
        if thread_error:
            error = 'failed' if thread_error == 'failed' else error or thread_error
        elif (not isinstance(info, dict) or not original['threadId']
              or info.get('threadId') != original['threadId']):
            error = error or 'unknown'
            current['evidence'] = 'mismatched_or_missing_thread'
        elif (not isinstance(runs, list) or any(not isinstance(r, dict) for r in runs)
              or type(info.get('pendingRequestCount', 0)) is not int
              or info.get('pendingRequestCount', 0) < 0
              or any(info.get(k) is not None and not isinstance(info[k], str)
                     for k in ('activeRunId', 'latestRunId'))):
            error = error or 'unknown'
        else:
            run_id = info.get('activeRunId') or info.get('latestRunId')
            matches = [r for r in runs if r.get('runId') == run_id and run_id]
            run = matches[0] if len(matches) == 1 else {}
            run_status = run.get('status')
            thread_status = info.get('status')
            if len(matches) > 1 or (run and (
                    not isinstance(run_status, str) or run_status not in ACTIVE | TERMINAL)):
                error = error or 'unknown'
            if run.get('isError') or run.get('error'):
                error = 'failed'
            if isinstance(thread_status, str) and thread_status in ACTIVE and (
                    not isinstance(run_status, str) or run_status not in ACTIVE):
                current.update(status=thread_status, runId=info.get('activeRunId'), evidence='thread_state')
            elif info.get('pendingRequestCount', 0) > 0 and (
                    not isinstance(run_status, str) or run_status not in ACTIVE):
                current.update(status='queued', runId=None, evidence='thread_pending_requests')
            elif isinstance(run_status, str) and run_status in ACTIVE | TERMINAL:
                current.update(status=run_status, runId=run_id, evidence='thread_run')
                if (run_id == original['runId'] and isinstance(status, str)
                        and status in {'failed', 'cancelled', 'interrupted'}
                        and run_status == 'completed'):
                    current['status'] = status
                if run_status in TERMINAL:
                    # Thread runs do not expose the published task result summary.
                    if run_id == original['runId']:
                        latest = dict(original)
                        if isinstance(status, str) and status in ACTIVE:
                            latest.update(status=run_status, summary=None,
                                          resultContextTransferId=None)
                    else:
                        latest.update(status=run_status, runId=run_id)
                    if run_id != terminal_run and run_id != original['runId']:
                        latest.update(summary=None, resultContextTransferId=None)
            elif isinstance(thread_status, str) and thread_status in ACTIVE:
                current.update(status=thread_status, runId=run_id, evidence='thread_state')
            elif info.get('activeRunId') or run_id != original['runId']:
                current.update(status='unknown', runId=run_id, evidence='thread_run_unavailable')

    waiting = pending is True or work == 'waiting_for_children'
    if waiting and current['status'] not in ACTIVE:
        current.update(status='waiting', evidence='pending_child_work')
    elif work == 'working' and current['status'] in TERMINAL:
        current.update(status='unknown', evidence='workState')
    state = current['status']
    if state == 'cancelled':
        state = 'failed'  # Preserve the legacy cancellation classification.
    if error:
        state = error
    published = (
        current['runId'] == original['runId'] and isinstance(status, str) and status in TERMINAL
        or terminal_run is not None and current['runId'] == terminal_run
        and isinstance(terminal_status, str) and terminal_status in TERMINAL
    )
    ready = not error and not waiting and current['status'] in TERMINAL and published
    return {
        'classification': state, 'original': original, 'latest': latest,
        'currentExecution': current,
        'resultReadiness': 'available' if ready else 'pending' if not error and (
            waiting or current['status'] in ACTIVE) else 'unknown',
        'followUp': {
            'hasPendingChildRuns': pending, 'workState': work,
            'hasPendingQuestion': task.get('hasPendingQuestion', False),
            'pendingApproval': task.get('pendingApproval'),
            'resumeScheduling': 'unknown',
        },
    }


def classify(result, thread=None):
    return details(result, thread)['classification']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('response', type=Path)
    parser.add_argument('--details', action='store_true', help='Print structured state as JSON')
    parser.add_argument('--thread', type=Path, help='Saved t3_thread_read response for childThreadId')
    args = parser.parse_args()
    try:
        result = json.loads(args.response.read_text(encoding='utf-8-sig'))
        thread = json.loads(args.thread.read_text(encoding='utf-8-sig')) if args.thread else None
        # A supplied JSON null thread is invalid, rather than an omitted snapshot.
        report = details(result, {} if args.thread and thread is None else thread)
    except (ValueError, OSError):
        report = details(None)
    state = report['classification']
    print(json.dumps(report) if args.details else state)
    return int(state in {'unknown', 'failed', 'interrupted', 'rolled_back'})


if __name__ == '__main__':
    raise SystemExit(main())
