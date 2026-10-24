"""Read-only PR129 prerequisite snapshot; never install, boot or clean anything."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess


def existing_parent(path):
    path = Path(path).absolute()
    while not path.exists() and path != path.parent:
        path = path.parent
    return path


def capture(command):
    try:
        result = subprocess.run(command, capture_output=True, text=True,
                                encoding='utf-8', errors='replace', timeout=20)
        return {'exit': result.returncode,
                'output': (result.stdout + result.stderr).replace('\x00', '').strip()[:4000]}
    except (OSError, subprocess.TimeoutExpired) as error:
        return {'unavailable': str(error)}


def capacity(path):
    try:
        free = shutil.disk_usage(existing_parent(path)).free
        return {'freeBytes': free,
                'historical7372_80MiBAvailable': free >= 7372.80 * 1024 * 1024}
    except OSError as error:
        return {'unavailable': str(error)}


def self_check():
    import tempfile
    from types import SimpleNamespace
    from unittest.mock import patch
    with tempfile.TemporaryDirectory() as directory:
        root = Path(directory)
        assert existing_parent(root / 'absent' / 'child') == root
        assert existing_parent(root) == root
        with patch.object(shutil, 'disk_usage', side_effect=OSError('drive unavailable')):
            assert capacity(root) == {'unavailable': 'drive unavailable'}
        with patch.object(shutil, 'disk_usage', return_value=SimpleNamespace(free=0)):
            assert capacity(root)['historical7372_80MiBAvailable'] is False
    print('self-check passed')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--avd-root', type=Path)
    parser.add_argument('--sdk', type=Path)
    parser.add_argument('--self-check', action='store_true')
    args = parser.parse_args()
    if args.self_check:
        self_check()
        return
    if args.avd_root is None or args.sdk is None:
        parser.error('--avd-root and --sdk must come from the current workflow/runner')
    parent = existing_parent(args.avd_root)
    print(json.dumps({
        'account': os.environ.get('USERNAME') or os.environ.get('USER'),
        'platform': os.name,
        'avdRoot': str(args.avd_root.absolute()),
        'measuredAt': str(parent),
        'capacity': capacity(parent),
        'sdkFiles': {name: (args.sdk / name).is_file() for name in (
            'emulator/emulator.exe', 'platform-tools/adb.exe',
            'system-images/android-37.0/google_apis/x86_64/package.xml')},
        'java': capture(['java', '-version']),
        'registeredWsl': capture(['wsl.exe', '--list', '--quiet']) if os.name == 'nt'
                         else {'unavailable': 'Windows WSL probe requires Windows'},
        'unverified': ['runner service account equivalence', 'AVD write permission',
                       'WSL uv/Python/semgrep execution', 'network/package availability',
                       'emulator boot and tests', 'capacity during concurrent jobs'],
    }, indent=2))


if __name__ == '__main__':
    main()
