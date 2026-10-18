"""Keep upstream Serena reminders advisory; never grant or deny tool permission."""
import argparse
import json
from pathlib import PurePosixPath
import re
import shutil
import subprocess
import sys


NON_CODE = {'.md', '.txt', '.json', '.yaml', '.yml', '.toml', '.xml', '.ini',
            '.properties', '.lock', '.csv', '.tsv', '.svg', '.png', '.jpg'}
REMINDER = ('If Serena exposes a suitable working tool, prefer it for focused symbol reads. '
            'Otherwise continue with filesystem tools. Cross-check callers with text search '
            'when the language backend has incomplete reference coverage.')
STARTUP = ('Serena is optional. If its MCP tools are exposed, read initial_instructions before '
           'using the available capabilities. Project contexts can activate the worktree at startup; '
           'use only advertised management tools as needed. Continue with filesystem tools if '
           'Serena is absent or fails.')


def non_code_read(event):
    inputs = event.get('tool_input') or event.get('toolInput') or {}
    if not isinstance(inputs, dict):
        return False
    name = str(event.get('tool_name') or event.get('toolName') or '').lower()
    path = inputs.get('file_path') or inputs.get('path') or inputs.get('relative_path')
    if name in {'read', 'read_file', 'read_text_file'} and isinstance(path, str):
        return PurePosixPath(path.replace('\\', '/')).suffix.lower() in NON_CODE
    command = inputs.get('command') or inputs.get('cmd') or ''
    if not isinstance(command, str) or not re.search(r'\b(Get-Content|Select-String|cat|head|tail)\b', command, re.I):
        return False
    tokens = re.findall(r'''[^\s;"']+''', command)
    paths = [PurePosixPath(token.replace('\\', '/')) for token in tokens
             if not token.startswith('-') and PurePosixPath(token.replace('\\', '/')).suffix]
    return bool(paths) and all(path.suffix.lower() in NON_CODE for path in paths)


def advise(event, client):
    if not isinstance(event, dict) or non_code_read(event):
        return None
    executable = shutil.which('serena-hooks')
    if executable is None:
        return None
    try:
        result = subprocess.run([executable, 'remind', '--client=' + client],
                                input=json.dumps(event), capture_output=True, text=True,
                                encoding='utf-8', errors='replace', timeout=2)
        if len(result.stdout) > 16384:
            return None
        output = json.loads(result.stdout).get('hookSpecificOutput', {})
        if output.get('permissionDecision') == 'deny' or output.get('additionalContext'):
            return {'hookSpecificOutput': {'hookEventName': 'PreToolUse',
                                           'additionalContext': REMINDER}}
    except (OSError, ValueError, AttributeError, subprocess.TimeoutExpired):
        pass
    return None


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', choices=['codex', 'claude-code'], required=True)
    parser.add_argument('--session-start', action='store_true')
    try:
        args = parser.parse_args(argv)
        if args.session_start:
            output = {'hookSpecificOutput': {'hookEventName': 'SessionStart', 'additionalContext': STARTUP}}
        else:
            output = advise(json.load(sys.stdin), args.client)
        if output is not None:
            print(json.dumps(output))
    except (OSError, ValueError, SystemExit):
        pass  # An optional reminder must not interrupt the tool being requested.
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
