import io
import json
import unittest
from unittest.mock import Mock, patch

from serena_reminder import advise, main, non_code_read


class SerenaReminderTest(unittest.TestCase):
    def test_non_code_reads_bypass_upstream(self):
        events = [
            {'tool_name': 'Read', 'tool_input': {'file_path': 'docs/agents/workflow.md'}},
            {'toolName': 'read_file', 'toolInput': {'path': r'C:\repo\.mcp.json'}},
            {'tool_name': 'Bash', 'tool_input': {'command': "Get-Content -LiteralPath 'a.md'; Get-Content 'b.toml'"}},
        ]
        with patch('serena_reminder.subprocess.run') as run:
            for event in events:
                self.assertTrue(non_code_read(event))
                self.assertIsNone(advise(event, 'codex'))
            run.assert_not_called()

    def test_mixed_code_read_is_not_classified_as_non_code(self):
        self.assertFalse(non_code_read({'tool_name': 'Bash', 'tool_input': {
            'command': "Get-Content 'guide.md'; Get-Content 'worker.py'"}}))

    @patch('serena_reminder.shutil.which', return_value='serena-hooks')
    @patch('serena_reminder.subprocess.run')
    def test_denial_becomes_advice_without_permission_decision(self, run, _):
        run.return_value = Mock(stdout=json.dumps({'hookSpecificOutput': {
            'permissionDecision': 'deny', 'permissionDecisionReason': 'counter exceeded'}}))
        result = advise({'tool_name': 'Read', 'tool_input': {'file_path': 'code.py'}}, 'claude-code')
        self.assertEqual(set(result['hookSpecificOutput']), {'hookEventName', 'additionalContext'})
        self.assertIn('If Serena exposes', result['hookSpecificOutput']['additionalContext'])

    @patch('serena_reminder.shutil.which', return_value='serena-hooks')
    @patch('serena_reminder.subprocess.run')
    def test_allow_is_not_forwarded_as_permission(self, run, _):
        run.return_value = Mock(stdout='{"hookSpecificOutput":{"permissionDecision":"allow"}}')
        self.assertIsNone(advise({'tool_name': 'Read'}, 'codex'))

    @patch('serena_reminder.shutil.which', return_value=None)
    def test_missing_upstream_is_silent(self, _):
        self.assertIsNone(advise({'tool_name': 'Read'}, 'codex'))

    @patch('serena_reminder.shutil.which', return_value='serena-hooks')
    @patch('serena_reminder.subprocess.run', side_effect=OSError('unavailable'))
    def test_unavailable_upstream_is_silent(self, *_):
        self.assertIsNone(advise({'tool_name': 'Read'}, 'codex'))

    def test_bad_payload_never_blocks(self):
        with patch('sys.stdin', io.StringIO('invalid')), patch('sys.stdout', new_callable=io.StringIO) as out:
            self.assertEqual(main(['--client', 'codex']), 0)
            self.assertEqual(out.getvalue(), '')

    def test_startup_is_conditional_and_does_not_call_upstream(self):
        with patch('serena_reminder.subprocess.run') as run, patch('sys.stdout', new_callable=io.StringIO) as out:
            self.assertEqual(main(['--client', 'codex', '--session-start']), 0)
            output = json.loads(out.getvalue())['hookSpecificOutput']
            self.assertEqual(set(output), {'hookEventName', 'additionalContext'})
            self.assertEqual(output['hookEventName'], 'SessionStart')
            self.assertIn('If its MCP tools are exposed', output['additionalContext'])
            run.assert_not_called()


if __name__ == '__main__':
    unittest.main()
