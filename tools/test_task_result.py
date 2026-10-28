import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from task_result import classify, details


TASK = {'taskId': 'task', 'childRunId': 'original', 'childThreadId': 'child',
        'status': 'failed', 'summary': 'original failure',
        'resultContextTransferId': 'old-context'}


def thread_response(run_status, run_id='resume', **fields):
    return {'thread': {'threadId': 'child', 'status': run_status,
                       'activeRunId': run_id if run_status in {'queued', 'running'} else None,
                       'latestRunId': run_id, 'pendingRequestCount': 0, **fields},
            'recentRuns': [{'runId': run_id, 'status': run_status}]}


class TaskResultTest(unittest.TestCase):
    def test_legacy_responses(self):
        cases = [({'taskId': 'one'}, 'unknown'),
                 ({'taskId': 'one', 'status': 'queued'}, 'queued'),
                 ({'taskId': 'one', 'status': 'running'}, 'running'),
                 ({'taskId': 'one', 'status': 'completed'}, 'completed'),
                 ({'taskId': 'one', 'status': 'cancelled'}, 'failed'),
                 ({'taskId': 'one', 'status': 'running', 'latestTerminalStatus': 'failed'}, 'failed'),
                 ({'content': [{'type': 'text', 'text': 'Claude API rate limit reached.'}]}, 'unknown'),
                 ({'content': [{'type': 'text', 'text': '{"taskId":"x","status":"running"}'}]}, 'running')]
        for response, expected in cases:
            with self.subTest(response=response):
                self.assertEqual(expected, classify(response))

    def test_recovery_from_original_failure(self):
        for state in ('queued', 'preparing', 'starting', 'running', 'waiting', 'completed'):
            with self.subTest(state=state):
                report = details(TASK, thread_response(state))
                self.assertEqual(state, report['classification'])
                self.assertEqual('failed', report['original']['status'])
                self.assertEqual('original', report['original']['runId'])
                self.assertEqual('resume', report['currentExecution']['runId'])
                self.assertEqual('unknown' if state == 'completed' else 'pending',
                                 report['resultReadiness'])
                self.assertEqual('unknown', report['followUp']['resumeScheduling'])

    def test_same_run_completion_after_active_snapshot(self):
        for state in ('queued', 'preparing', 'starting', 'waiting', 'running'):
            with self.subTest(state=state):
                task = {**TASK, 'status': state, 'summary': 'unpublished progress'}
                report = details(task, thread_response('completed', 'original'))
                self.assertEqual(state, report['original']['status'])
                self.assertEqual('unpublished progress', report['original']['summary'])
                self.assertEqual('old-context', report['original']['resultContextTransferId'])
                self.assertEqual('completed', report['classification'])
                self.assertEqual('completed', report['currentExecution']['status'])
                self.assertEqual('completed', report['latest']['status'])
                self.assertEqual('original', report['latest']['runId'])
                self.assertIsNone(report['latest']['summary'])
                self.assertIsNone(report['latest']['resultContextTransferId'])
                self.assertEqual('unknown', report['resultReadiness'])

    def test_result_readiness_requires_published_evidence_for_selected_run(self):
        published = {**TASK, 'latestTerminalRunId': 'resume',
                     'latestTerminalStatus': 'completed', 'latestTerminalSummary': None}
        cases = [({**TASK, 'status': 'completed'}, thread_response('completed', 'original'), 'available'),
                 (published, thread_response('completed'), 'available'),
                 (published, thread_response('completed', 'newer'), 'unknown'),
                 (TASK, thread_response('failed'), 'unknown'),
                 ({'taskId': 'legacy', 'status': 'completed'}, None, 'available')]
        for task, snapshot, expected in cases:
            with self.subTest(task=task, snapshot=snapshot):
                self.assertEqual(expected, details(task, snapshot)['resultReadiness'])

    def test_thread_queue_without_new_run(self):
        for state, pending in (('queued', 0), ('idle', 1)):
            with self.subTest(state=state):
                snapshot = thread_response('failed', 'original', status=state,
                                           pendingRequestCount=pending)
                report = details(TASK, snapshot)
                self.assertEqual('queued', report['classification'])
                self.assertIsNone(report['currentExecution']['runId'])
                self.assertEqual('original failure', report['original']['summary'])

    def test_missing_schedule_preserves_failure(self):
        for snapshot in (None, thread_response('failed', 'original')):
            report = details(TASK, snapshot)
            self.assertEqual('failed', report['classification'])
            self.assertEqual('unknown', report['followUp']['resumeScheduling'])

    def test_pending_children_never_complete(self):
        for fields in ({'hasPendingChildRuns': True}, {'workState': 'waiting_for_children'},
                       {'workState': 'working'}):
            for snapshot in (None, thread_response('completed')):
                with self.subTest(fields=fields, snapshot=snapshot):
                    report = details({**TASK, 'status': 'completed', **fields}, snapshot)
                    self.assertNotEqual('completed', report['classification'])
                    self.assertNotEqual('available', report['resultReadiness'])
                    self.assertEqual('completed', report['original']['status'])

    def test_distinct_later_terminal_result(self):
        response = {**TASK, 'latestTerminalRunId': 'resume', 'latestTerminalStatus': 'completed',
                    'latestTerminalSummary': 'recovered',
                    'latestTerminalResultContextTransferId': 'new-context'}
        report = details(response)
        self.assertEqual('completed', report['classification'])
        self.assertEqual('original failure', report['original']['summary'])
        self.assertEqual('recovered', report['latest']['summary'])
        self.assertEqual('new-context', report['latest']['resultContextTransferId'])
        for run_id in (None, 'original'):
            self.assertEqual('failed', classify({**response, 'latestTerminalRunId': run_id}))
        self.assertEqual('failed', classify(TASK, thread_response('completed', 'original')))

    def test_null_latest_fields_mean_same_published_result(self):
        report = details({**TASK, 'latestTerminalRunId': 'resume',
                          'latestTerminalStatus': 'completed', 'latestTerminalSummary': None,
                          'latestTerminalResultContextTransferId': None})
        self.assertEqual('original failure', report['latest']['summary'])
        self.assertEqual('old-context', report['latest']['resultContextTransferId'])

    def test_thread_success_does_not_reuse_stale_failure_summary(self):
        report = details({**TASK, 'latestTerminalRunId': 'old-resume',
                          'latestTerminalStatus': 'failed', 'latestTerminalSummary': 'stale'},
                         thread_response('completed'))
        self.assertEqual('completed', report['classification'])
        self.assertEqual('resume', report['latest']['runId'])
        self.assertIsNone(report['latest']['summary'])
        self.assertIsNone(report['latest']['resultContextTransferId'])
        self.assertEqual('original failure', report['original']['summary'])

    def test_only_selected_run_determines_thread_state(self):
        snapshot = thread_response('completed')
        snapshot['recentRuns'].insert(0, {'runId': 'old', 'status': 'failed'})
        self.assertEqual('completed', classify(TASK, snapshot))
        snapshot['thread']['latestRunId'] = 'not-returned'
        self.assertEqual('unknown', classify(TASK, snapshot))

    def test_interrupted_is_not_success(self):
        for response, snapshot in (({**TASK, 'status': 'interrupted'}, None),
                                   (TASK, thread_response('interrupted')),
                                   ({**TASK, 'latestTerminalStatus': 'interrupted'}, None)):
            self.assertEqual('interrupted', classify(response, snapshot))

    def test_errors_override_recovery(self):
        for response in ({'isError': True, 'structuredContent': TASK},
                         {**TASK, 'error': 'provider failed'},
                         {'structuredContent': {**TASK, 'isError': True}}):
            self.assertEqual('failed', classify(response, thread_response('completed')))
        self.assertEqual('failed', classify(TASK, {'isError': True}))

    def test_mismatched_thread_refused(self):
        report = details(TASK, thread_response('completed', threadId='unrelated'))
        self.assertEqual('unknown', report['classification'])
        self.assertEqual('mismatched_or_missing_thread', report['currentExecution']['evidence'])
        self.assertEqual('failed', report['original']['status'])

    def test_malformed_payloads(self):
        cases = [None, [], 'text', {'content': [None]}, {'content': 'bad'},
                 {'content': [{'type': 'text', 'text': None}]},
                 {'content': [{'type': 'text', 'text': '{bad json'}]},
                 {'structuredContent': None}, {**TASK, 'status': []},
                 {**TASK, 'latestTerminalStatus': []}, {**TASK, 'hasPendingChildRuns': 'false'},
                 {**TASK, 'workState': []}, {**TASK, 'taskId': []}]
        for response in cases:
            with self.subTest(response=response):
                self.assertEqual('unknown', classify(response))
        for status in ([], {}):
            self.assertEqual('unknown', classify({**TASK, 'status': status},
                             thread_response('completed', 'original')))
        for snapshot in ({}, {'thread': []}, {'thread': {'threadId': 'child'}, 'recentRuns': [None]}):
            with self.subTest(snapshot=snapshot):
                self.assertEqual('unknown', classify(TASK, snapshot))
        for field, value in (('pendingRequestCount', -1), ('pendingRequestCount', True),
                             ('latestRunId', [])):
            self.assertEqual('unknown', classify(TASK, thread_response('completed', **{field: value})))
        snapshot = thread_response('completed')
        snapshot['recentRuns'][0]['status'] = []
        self.assertEqual('unknown', classify(TASK, snapshot))

    def test_wrapped_thread_and_task(self):
        self.assertEqual('completed', classify({'structuredContent': TASK},
                         {'content': [{'type': 'text', 'text': json.dumps(thread_response('completed'))}]}))

    def test_cli(self):
        cases = [(TASK, None, [], 'failed', 1),
                 ({'taskId': 'x', 'status': 'completed'}, None, [], 'completed', 0),
                 (TASK, thread_response('running'), [], 'running', 0),
                 ({**TASK, 'status': []}, thread_response('completed', 'original'),
                  ['--details'], 'unknown', 1),
                 ({**TASK, 'status': {}}, thread_response('completed', 'original'),
                  [], 'unknown', 1),
                 (TASK, thread_response('completed'), ['--details'], 'completed', 0),
                 (TASK, thread_response('interrupted'), ['--details'], 'interrupted', 1),
                 (TASK, thread_response('completed', threadId='other'), ['--details'], 'unknown', 1),
                 ('{broken', None, ['--details'], 'unknown', 1),
                 (TASK, '{broken', [], 'unknown', 1),
                 (TASK, 'null', [], 'unknown', 1)]
        with tempfile.TemporaryDirectory() as directory:
            for response, snapshot, flags, expected, code in cases:
                with self.subTest(expected=expected, response=response, flags=flags):
                    path = Path(directory) / 'response.json'
                    path.write_text(response if isinstance(response, str) else json.dumps(response), encoding='utf-8-sig')
                    args = [sys.executable, str(Path(__file__).with_name('task_result.py')), str(path), *flags]
                    if snapshot is not None:
                        thread_path = Path(directory) / 'thread.json'
                        thread_path.write_text(snapshot if isinstance(snapshot, str) else json.dumps(snapshot), encoding='utf-8')
                        args += ['--thread', str(thread_path)]
                    result = subprocess.run(args, capture_output=True, text=True)
                    self.assertEqual(code, result.returncode, result.stderr)
                    actual = json.loads(result.stdout)['classification'] if '--details' in flags else result.stdout.strip()
                    self.assertEqual(expected, actual)


if __name__ == '__main__':
    unittest.main()
