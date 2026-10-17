"""Check portable Serena launch settings and timeout parity without starting MCP."""
import json
from pathlib import Path
import re
import tomllib


ROOT = Path(__file__).resolve().parents[1]
PIN = re.compile(r'git\+https://github\.com/oraios/serena@[0-9a-f]{40}\Z')


def mapping(value):
    return value if isinstance(value, dict) else {}


def unique_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('duplicate configuration key')
        result[key] = value
    return result


def flag_value(args, flag):
    if args.count(flag) != 1:
        return None
    index = args.index(flag) + 1
    return args[index] if index < len(args) else None


def check(root=ROOT):
    root = Path(root)
    errors = []
    configs = {}
    for name in ('.mcp.json', '.claude/settings.json', '.codex/config.toml'):
        try:
            text = (root / name).read_text(encoding='utf-8-sig')
            config = tomllib.loads(text) if name.endswith('.toml') else json.loads(text, object_pairs_hook=unique_pairs)
            if not isinstance(config, dict):
                raise ValueError('expected an object')
            configs[name] = config
        except (OSError, ValueError) as exc:
            errors.append(f'{name}: cannot read configuration ({type(exc).__name__})')
    if errors:
        return errors
    claude = mapping(mapping(configs['.mcp.json'].get('mcpServers')).get('serena'))
    codex = mapping(mapping(configs['.codex/config.toml'].get('mcp_servers')).get('serena'))
    launches = []
    for name, server, context in (('.mcp.json', claude, 'claude-code'),
                                  ('.codex/config.toml', codex, 'codex')):
        args = server.get('args')
        if server.get('command') != 'uvx' or not isinstance(args, list) or not all(isinstance(a, str) for a in args):
            errors.append(f'{name}: Serena must use uvx with a string argument list')
            continue
        if flag_value(args, '--python') != '3.13':
            errors.append(f'{name}: pin Python 3.13')
        source = flag_value(args, '--from') or ''
        if not PIN.fullmatch(source):
            errors.append(f'{name}: pin Serena to a full Git commit')
        if flag_value(args, '--context') != context:
            errors.append(f'{name}: expected {context} context')
        if args.count('--project-from-cwd') != 1 or '--project' in args:
            errors.append(f'{name}: activate the current worktree with --project-from-cwd')
        if 'start-mcp-server' not in args:
            errors.append(f'{name}: missing start-mcp-server')
        launches.append(args)
    if len(launches) == 2:
        normalized = [['<context>' if a in {'codex', 'claude-code'} else a for a in args]
                      for args in launches]
        if normalized[0] != normalized[1]:
            errors.append('Serena launch arguments differ between clients beyond their context')
    startup = codex.get('startup_timeout_sec')
    tool = codex.get('tool_timeout_sec')
    for name, seconds in (('startup_timeout_sec', startup), ('tool_timeout_sec', tool)):
        if type(seconds) is not int or seconds <= 0:
            errors.append(f'.codex/config.toml: {name} must be a positive integer')
    timeout = claude.get('timeout')
    if type(timeout) is not int or timeout <= 0 or type(tool) is not int or timeout != tool * 1000:
        errors.append('.mcp.json: tool timeout must match Codex seconds converted to milliseconds')
    env = mapping(configs['.claude/settings.json'].get('env'))
    if type(startup) is not int or env.get('MCP_TIMEOUT') != str(startup * 1000):
        errors.append('.claude/settings.json: MCP_TIMEOUT must match Codex startup milliseconds')
    if claude.get('type') != 'stdio':
        errors.append('.mcp.json: Serena must use stdio')
    try:
        project = (root / '.serena/project.yml').read_text(encoding='utf-8-sig')
        if (len(re.findall(r'(?m)^ls_specific_settings:', project)) != 1 or
                not re.search(r'(?m)^ls_specific_settings:\s*\n  kotlin:\s*\n    kotlin_lsp_version: ["\']?\d+(?:\.\d+){2}["\']?\s*$', project)):
            errors.append('.serena/project.yml: keep an explicit Kotlin LSP version under ls_specific_settings.kotlin')
    except OSError:
        errors.append('.serena/project.yml: cannot read Kotlin LSP pin')
    return errors


def main():
    errors = check()
    for error in errors:
        print(error)
    if not errors:
        print('Serena client configuration checks passed.')
    return bool(errors)


if __name__ == '__main__':
    raise SystemExit(main())
