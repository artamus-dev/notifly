import json
from pathlib import Path
import shutil
import tempfile
import unittest

from check_agent_config import ROOT, check


class AgentConfigTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        for name in ('.mcp.json', '.claude/settings.json', '.codex/config.toml', '.serena/project.yml'):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)

    def update_claude(self, update):
        path = self.root / '.mcp.json'
        value = json.loads(path.read_text())
        update(value['mcpServers']['serena'])
        path.write_text(json.dumps(value))

    def test_project_configuration(self):
        self.assertEqual(check(), [])

    def test_python_context_and_worktree_drift(self):
        def change(server):
            server['args'] = [a.replace('3.13', '3.14').replace('claude-code', 'codex')
                              for a in server['args'] if a != '--project-from-cwd']
        self.update_claude(change)
        errors = '\n'.join(check(self.root))
        self.assertIn('Python 3.13', errors)
        self.assertIn('claude-code context', errors)
        self.assertIn('current worktree', errors)

    def test_floating_or_different_source_rejected(self):
        def change(server):
            index = server['args'].index('--from') + 1
            server['args'][index] = 'git+https://github.com/oraios/serena'
        self.update_claude(change)
        self.assertIn('full Git commit', '\n'.join(check(self.root)))
        def different_commit(server):
            server['args'][server['args'].index('--from') + 1] = 'git+https://github.com/oraios/serena@' + '0' * 40
        self.update_claude(different_commit)
        self.assertIn('differ between clients', '\n'.join(check(self.root)))

    def test_timeout_units_and_boolean_rejected(self):
        for value in (240, True, -1):
            with self.subTest(timeout=value):
                self.update_claude(lambda server: server.update(timeout=value))
                self.assertIn('milliseconds', '\n'.join(check(self.root)))

    def test_invalid_input_reports_error_instead_of_crashing(self):
        (self.root / '.mcp.json').write_text('{')
        self.assertIn('cannot read configuration', '\n'.join(check(self.root)))
        (self.root / '.mcp.json').write_text('{"mcpServers":[]}')
        self.assertIn('must use uvx', '\n'.join(check(self.root)))

    def test_missing_kotlin_pin_rejected(self):
        (self.root / '.serena/project.yml').write_text('ls_specific_settings: {}\n')
        self.assertIn('explicit Kotlin LSP version', '\n'.join(check(self.root)))

    def test_duplicate_keys_rejected(self):
        path = self.root / '.serena/project.yml'
        path.write_text(path.read_text() + '\nls_specific_settings: {}\n')
        self.assertIn('explicit Kotlin LSP version', '\n'.join(check(self.root)))
        (self.root / '.mcp.json').write_text('{"mcpServers":{},"mcpServers":{}}')
        self.assertIn('cannot read configuration', '\n'.join(check(self.root)))


if __name__ == '__main__':
    unittest.main()
