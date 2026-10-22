"""Report client selection, MCP connection, symbols and known-positive references separately."""
import argparse
from collections import deque
import json
import os
from pathlib import Path
import queue
import re
import shutil
import signal
import subprocess
import threading
import time
import tomllib

from check_agent_config import ROOT, check


MODEL = 'shared/src/commonMain/kotlin/ph/notifly/domain/model/Transaction.kt'
CALLER = 'shared/src/commonMain/kotlin/ph/notifly/domain/repository/TransactionRepository.kt'


def value(result):
    structured = result.get('structuredContent', {})
    data = structured.get('result') if isinstance(structured, dict) else None
    if data is None:
        data = '\n'.join(block.get('text', '') for block in result.get('content', [])
                         if block.get('type') == 'text')
    if result.get('isError'):
        # Tool errors can contain an entire LSP initialize request; keep one bounded cause.
        lines = str(data).splitlines()
        cause = next((line for line in lines if 'caused by' in line.lower() or 'expired' in line.lower()),
                     lines[0] if lines else 'MCP tool failed')
        raise RuntimeError(cause[:300])
    if isinstance(data, str):
        try:
            return json.loads(data)
        except ValueError:
            pass
    return data


def arguments(schema, supplied, session):
    properties = schema.get('properties', {})
    args = {key: val for key, val in supplied.items() if key in properties}
    if session and 'session_id' in properties:
        args['session_id'] = session
    missing = set(schema.get('required', [])) - args.keys()
    if 'session_id' in missing:
        raise RuntimeError('Advertised tool requires session_id, but initial_instructions did not provide one')
    if missing:
        raise RuntimeError('Advertised tool requires unsupported fields: ' + ', '.join(sorted(missing)))
    return args


def contains_symbol(data, name):
    if isinstance(data, str):
        return data == name
    if isinstance(data, dict):
        return name in data or any(contains_symbol(item, name) for item in data.values())
    return isinstance(data, list) and any(contains_symbol(item, name) for item in data)


def reference_count(data):
    count = 0
    if not isinstance(data, dict):
        return count
    for groups in data.values():
        if not isinstance(groups, dict):
            continue
        for refs in groups.values():
            if isinstance(refs, list):
                count += sum(isinstance(ref, dict) and isinstance(ref.get('name_path'), str)
                             and bool(ref['name_path'].strip()) for ref in refs)
    return count


class StdioClient:
    def __init__(self, server, root):
        executable = shutil.which(server['command'])
        if not executable:
            raise RuntimeError('Serena launcher is not on PATH')
        self.process = subprocess.Popen(
            [executable, *server['args'], '--enable-web-dashboard', 'false', '--enable-gui-log-window', 'false'],
            cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=True, encoding='utf-8', errors='replace', start_new_session=os.name != 'nt')
        self.responses = queue.Queue()
        self.errors = deque(maxlen=8)
        self.number = 0
        self.startup_timeout = server['startup_timeout_sec']
        self.tool_timeout = server['tool_timeout_sec']
        threading.Thread(target=self._read, daemon=True).start()
        threading.Thread(target=self._logs, daemon=True).start()

    def _read(self):
        for line in self.process.stdout:
            try:
                self.responses.put(json.loads(line))
            except ValueError:
                pass
        self.responses.put(None)

    def _logs(self):
        for line in self.process.stderr:
            if any(word in line.lower() for word in ('expired', 'error', 'exception')):
                self.errors.append(line.strip()[:300])

    def send(self, message):
        self.process.stdin.write(json.dumps(message) + '\n')
        self.process.stdin.flush()

    def request(self, method, params, timeout=None):
        self.number += 1
        number = self.number
        self.send(dict(jsonrpc='2.0', id=number, method=method, params=params))
        deadline = time.monotonic() + (self.tool_timeout if timeout is None else timeout)
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError(method + ' timed out')
            try:
                message = self.responses.get(timeout=remaining)
            except queue.Empty:
                raise TimeoutError(method + ' timed out') from None
            if message is None:
                raise RuntimeError(self.errors[-1] if self.errors else 'Serena exited before responding')
            if message.get('id') == number:
                if 'error' in message:
                    raise RuntimeError(str(message['error'].get('message', 'MCP request failed'))[:300])
                return message['result']
            if 'method' in message and 'id' in message:
                reply = dict(jsonrpc='2.0', id=message['id'])
                if message['method'] == 'ping':
                    reply['result'] = {}
                else:
                    reply['error'] = dict(code=-32601, message='Unsupported client request')
                self.send(reply)

    def close(self):
        try:
            self.process.stdin.close()
            self.process.wait(timeout=5)
        except (OSError, subprocess.TimeoutExpired):
            if self.process.poll() is None:
                if os.name == 'nt':
                    subprocess.run(['taskkill', '/PID', str(self.process.pid), '/T', '/F'],
                                   capture_output=True, timeout=15)
                else:
                    os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait(timeout=15)


def selected_server(root, client):
    """Inspect the effective entry; client health checks may start its configured server."""
    codex = tomllib.loads((root / '.codex/config.toml').read_text(encoding='utf-8-sig'))['mcp_servers']['serena']
    server = codex if client == 'codex' else json.loads((root / '.mcp.json').read_text(encoding='utf-8-sig'))['mcpServers']['serena']
    executable = shutil.which('codex.cmd' if os.name == 'nt' and client == 'codex' else client)
    if not executable:
        raise RuntimeError(client + ' CLI is not on PATH')
    command = [executable, 'mcp', 'get', 'serena'] + (['--json'] if client == 'codex' else [])
    result = subprocess.run(command, cwd=root, capture_output=True, text=True,
                            encoding='utf-8', errors='replace', timeout=codex['startup_timeout_sec'])
    if result.returncode:
        raise RuntimeError(client + ' could not read its Serena entry')
    source = 'project'
    if client == 'codex':
        actual = json.loads(result.stdout)
        if not actual.get('enabled') or any(actual.get('transport', {}).get(key) != server[key]
                                            for key in ('command', 'args')):
            raise RuntimeError('Codex is not selecting the project Serena entry')
    else:
        lines = [line.strip() for line in result.stdout.splitlines()]
        status = next((line for line in lines if line.startswith('Status:')), '')
        scope = next((line for line in lines if line.startswith('Scope:')), '')
        # Project approval is per path, so new worktrees fall back to a user entry pinned to the same command.
        source = next((name for name in ('project', 'user') if scope.startswith(f'Scope: {name.title()} config')), None)
        if source is None or not re.match(r'^Status:\s*[√✓✔]?\s*Connected\b', status):
            raise RuntimeError('Claude project or pinned user entry is not connected; approve it in Claude Code and check local overrides')
        if 'Command: ' + server['command'] not in lines or 'Args: ' + ' '.join(server['args']) not in lines:
            raise RuntimeError('Claude is selecting a different Serena launch command')
    return dict(server, source=source, startup_timeout_sec=codex['startup_timeout_sec'],
                tool_timeout_sec=codex['tool_timeout_sec'])


def probe(client, root, report, symbols_only=False):
    client.request('initialize', dict(protocolVersion='2024-11-05', capabilities={},
                                     clientInfo=dict(name='notifly-serena-doctor', version='1')),
                   timeout=getattr(client, 'startup_timeout', 120))
    client.send(dict(jsonrpc='2.0', method='notifications/initialized'))
    tools = {tool['name']: tool['inputSchema'] for tool in client.request('tools/list', {})['tools']}
    report['connection'] = dict(status='pass', tool_count=len(tools))
    session = None

    def call(name, supplied):
        if name not in tools:
            raise RuntimeError('Required capability is not advertised: ' + name)
        args = arguments(tools[name], supplied, session)
        return value(client.request('tools/call', dict(name=name, arguments=args)))

    if 'initial_instructions' in tools:
        manual = call('initial_instructions', {})
        match = re.search(r'session id is `([^`]+)`', str(manual))
        if match:
            session = match.group(1)
    overview = call('get_symbols_overview', dict(relative_path=MODEL, depth=1))
    if not contains_symbol(overview, 'Transaction'):
        raise RuntimeError('Expected Transaction symbol was not returned')
    report['symbols'] = dict(status='pass', symbol='Transaction')
    if symbols_only:
        report['references'] = dict(status='not_run', reason='symbols-only requested')
        return
    if 'import ph.notifly.domain.model.Transaction' not in (root / CALLER).read_text(encoding='utf-8'):
        raise RuntimeError('Known-positive reference control changed; update the diagnostic fixture')
    refs = call('find_referencing_symbols', dict(name_path='Transaction', relative_path=MODEL))
    count = reference_count(refs)
    if count == 0:
        raise RuntimeError('No references returned for Transaction despite a known caller; coverage is incomplete')
    report['references'] = dict(status='pass', count=count)


def diagnose(root=ROOT, client='codex', symbols_only=False, factory=StdioClient):
    root = Path(root)
    report = {'client': client, **{stage: dict(status='not_run') for stage in
                                  ('configuration', 'selection', 'connection', 'symbols', 'references')}}
    errors = check(root)
    if errors:
        report['configuration'] = dict(status='fail', errors=errors)
        return report
    report['configuration'] = dict(status='pass')
    stage = 'selection'
    process = None
    try:
        server = selected_server(root, client)
        report['selection'] = dict(status='pass', source=server['source'])
        stage = 'connection'
        process = factory(server, root)
        probe(process, root, report, symbols_only)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, RuntimeError,
            TimeoutError, subprocess.SubprocessError) as exc:
        if stage == 'connection' and report['connection']['status'] == 'pass':
            stage = 'references' if report['symbols']['status'] == 'pass' else 'symbols'
        report[stage] = dict(status='blocked' if stage == 'selection' else 'fail', reason=str(exc)[:300])
    finally:
        if process is not None:
            try:
                process.close()
            except (OSError, subprocess.SubprocessError):
                report['connection'] = dict(status='fail', reason='Owned diagnostic process did not stop cleanly')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', choices=['codex', 'claude'], default='codex')
    parser.add_argument('--symbols-only', action='store_true')
    parser.add_argument('--output', type=Path, help='Save the concise JSON report, normally under temp/')
    args = parser.parse_args()
    report = diagnose(client=args.client, symbols_only=args.symbols_only)
    failed = any(isinstance(item, dict) and item.get('status') in {'fail', 'blocked'} for item in report.values())
    report['overall'] = 'pass' if all(isinstance(item, str) or item['status'] == 'pass'
                                    for item in report.values()) else 'partial'
    encoded = json.dumps(report, indent=2)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(encoded + '\n', encoding='utf-8')
    print(encoded)
    return int(failed)


if __name__ == '__main__':
    raise SystemExit(main())
