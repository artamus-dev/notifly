import json
import queue
import shutil
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from serena_doctor import CALLER, ROOT, StdioClient, arguments, contains_symbol, diagnose, probe, reference_count, selected_server, value


class FakeClient:
    def __init__(self, refs=None, session_required=True, tools=None, instructions=True, instructions_text=None):
        self.calls = []
        self.refs = {} if refs is None else refs
        self.session_required = session_required
        self.instructions_text = instructions_text
        self.schemas = tools or {
            'initial_instructions': {'properties': {}},
            'get_symbols_overview': {'properties': {'relative_path': {}, 'session_id': {}},
                                     'required': ['relative_path', 'session_id'] if session_required else ['relative_path']},
            'find_referencing_symbols': {'properties': {'relative_path': {}, 'name_path': {}, 'session_id': {}}},
        }
        if not instructions:
            self.schemas.pop('initial_instructions', None)

    def send(self, message):
        pass

    def request(self, method, params, **kwargs):
        if method == 'initialize':
            return {}
        if method == 'tools/list':
            return {'tools': [{'name': name, 'inputSchema': schema} for name, schema in self.schemas.items()]}
        self.calls.append(params)
        name = params['name']
        if name == 'initial_instructions':
            result = self.instructions_text or 'Your Serena session id is `demo-session`.'
        elif name == 'get_symbols_overview':
            if self.session_required:
                assert params['arguments']['session_id'] == 'demo-session'
            result = {'Enum': ['TransactionType'], 'Struct': [{'Transaction': {}}]}
        else:
            result = self.refs
        return {'structuredContent': {'result': result if isinstance(result, str) else json.dumps(result)}}


class SerenaDoctorTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        path = self.root / CALLER
        path.parent.mkdir(parents=True)
        path.write_text('import ph.notifly.domain.model.Transaction\n')
        self.report = {'connection': {'status': 'not_run'}, 'symbols': {'status': 'not_run'},
                       'references': {'status': 'not_run'}}

    def test_context_without_management_tools_and_required_session(self):
        client = FakeClient(refs={'caller.kt': {'Method': [{'name_path': 'Example/caller',
                                                          'body_location': {'start_line': 1, 'end_line': 2}}]}})
        probe(client, self.root, self.report)
        self.assertEqual(self.report['references']['status'], 'pass')
        self.assertNotIn('get_current_config', [call['name'] for call in client.calls])
        self.assertNotIn('depth', client.calls[1]['arguments'])

    def test_absent_optional_initial_instructions_continues_without_session(self):
        refs = {'caller.kt': {'Method': [{'name_path': 'Example/caller'}]}}
        client = FakeClient(refs=refs, session_required=False, instructions=False)

        probe(client, self.root, self.report)

        self.assertEqual(self.report['references']['status'], 'pass')
        self.assertNotIn('initial_instructions', [call['name'] for call in client.calls])

    def test_required_session_without_instructions_has_a_clear_error(self):
        client = FakeClient(instructions=False, session_required=True)

        with self.assertRaisesRegex(RuntimeError, 'requires session_id.*did not provide one'):
            probe(client, self.root, self.report)

    def test_required_session_without_returned_id_has_a_clear_error(self):
        client = FakeClient(session_required=True, instructions_text='Instructions without a session identifier.')

        with self.assertRaisesRegex(RuntimeError, 'requires session_id.*did not provide one'):
            probe(client, self.root, self.report)

    def test_empty_references_are_not_success(self):
        with self.assertRaisesRegex(RuntimeError, 'known caller'):
            probe(FakeClient(), self.root, self.report)
        self.assertEqual(self.report['symbols']['status'], 'pass')

    def test_empty_groups_are_not_positive_references(self):
        for data in ({}, {'file.kt': []}, {'file.kt': {'Method': []}},
                     {'file.kt': {'Method': [{'name_path': 1}]}}, {'error': 'unavailable'}):
            with self.subTest(data=data):
                self.assertEqual(reference_count(data), 0)

    def test_symbols_only_explicitly_reports_untested_references(self):
        probe(FakeClient(), self.root, self.report, symbols_only=True)
        self.assertEqual(self.report['references']['status'], 'not_run')

    def test_unknown_required_schema_field_is_not_guessed(self):
        with self.assertRaisesRegex(RuntimeError, 'new_required_field'):
            arguments({'properties': {}, 'required': ['new_required_field']}, {}, None)

    def test_optional_or_absent_session_schema(self):
        self.assertEqual(arguments({'properties': {'path': {}}}, {'path': 'x', 'depth': 1}, 'session'), {'path': 'x'})

    @patch('serena_doctor.time.monotonic', side_effect=[0, 241])
    def test_timeout_cannot_be_extended_by_notifications(self, _):
        client = StdioClient.__new__(StdioClient)
        client.number = 0
        client.tool_timeout = 240
        client.send = Mock()
        client.responses = queue.Queue()
        client.responses.put({'jsonrpc': '2.0', 'method': 'progress'})
        with self.assertRaises(TimeoutError):
            client.request('tools/call', {})

    def test_enum_prefix_does_not_prove_model_symbol_exists(self):
        self.assertFalse(contains_symbol({'Enum': ['TransactionType']}, 'Transaction'))

    def test_structured_result_selected_once_and_errors_bounded(self):
        self.assertEqual(value({'structuredContent': {'result': {'ok': 1}},
                                'content': [{'type': 'text', 'text': 'duplicate'}]}), {'ok': 1})
        with self.assertRaises(RuntimeError) as error:
            value({'isError': True, 'content': [{'type': 'text', 'text': 'initialize ' + 'x' * 10000}]})
        self.assertLessEqual(len(str(error.exception)), 300)

    @patch('serena_doctor.check', return_value=[])
    @patch('serena_doctor.selected_server', side_effect=RuntimeError('project server pending approval'))
    def test_pending_approval_does_not_launch_or_claim_connection(self, *_):
        factory = Mock()
        result = diagnose(self.root, client='claude', factory=factory)
        self.assertEqual(result['selection']['status'], 'blocked')
        self.assertEqual(result['connection']['status'], 'not_run')
        factory.assert_not_called()

    def selection_fixture(self):
        for name in ('.codex/config.toml', '.mcp.json'):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)
        return json.loads((self.root / '.mcp.json').read_text())['mcpServers']['serena']['args']

    @patch('serena_doctor.shutil.which', return_value='claude')
    @patch('serena_doctor.subprocess.run')
    def test_native_claude_scope_and_status_are_checked(self, run, _):
        args = self.selection_fixture()
        for scope, status in [('Local config', '√ Connected'), ('Project config', 'Pending approval'),
                              ('Project config', 'Not Connected'), ('User config', 'Failed to connect')]:
            with self.subTest(scope=scope, status=status):
                run.return_value = Mock(returncode=0, stdout=f'Scope: {scope}\nStatus: {status}\nCommand: uvx\nArgs: ' + ' '.join(args))
                with self.assertRaisesRegex(RuntimeError, 'entry is not connected'):
                    selected_server(self.root, 'claude')

    @patch('serena_doctor.shutil.which', return_value='claude')
    @patch('serena_doctor.subprocess.run')
    def test_selected_claude_command_must_match_project(self, run, _):
        args = self.selection_fixture()
        for scope in ('Project config', 'User config (available in all your projects)'):
            with self.subTest(scope=scope):
                for stdout in (f'Scope: {scope}\nStatus: √ Connected\nCommand: uvx\nArgs: other-command',
                               f'Scope: {scope}\nStatus: √ Connected\nCommand: serena\nArgs: ' + ' '.join(args),
                               f'Scope: {scope}\nStatus: √ Connected\nCommand: uvx\nArgs: ' + ' '.join(args) + ' --extra'):
                    run.return_value = Mock(returncode=0, stdout=stdout)
                    with self.assertRaisesRegex(RuntimeError, 'different Serena'):
                        selected_server(self.root, 'claude')
                run.return_value.stdout = f'Scope: {scope}\nStatus: √ Connected\nCommand: uvx\nArgs: ' + ' '.join(args)
                selected = selected_server(self.root, 'claude')
                self.assertEqual(selected['args'], args)
                self.assertEqual(selected['source'], scope.split()[0].lower())


if __name__ == '__main__':
    unittest.main()
