"""Diagnose agent-device registration; archive a proven stale legacy lock safely."""
import argparse
import ctypes
import json
import os
from pathlib import Path
import subprocess
import uuid


def pid_alive(pid):
    if not isinstance(pid, int) or isinstance(pid, bool) or pid <= 0:
        raise ValueError('Invalid daemon PID')
    if os.name == 'nt':
        kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        kernel.OpenProcess.restype = ctypes.c_void_p
        handle = kernel.OpenProcess(0x1000, False, pid)
        if not handle:
            if ctypes.get_last_error() == 87:  # ERROR_INVALID_PARAMETER: PID absent
                return False
            raise RuntimeError('Cannot verify daemon process ownership')
        kernel.CloseHandle.argtypes = [ctypes.c_void_p]
        kernel.CloseHandle(handle)
        return True
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False


def diagnose(state_dir):
    state_dir = Path(state_dir).expanduser().absolute()
    lock = state_dir / 'daemon.lock'
    if state_dir.is_symlink() or lock.is_symlink():
        raise ValueError('Refusing symlinked state or lock')
    if not lock.exists():
        return {'stateDir': str(state_dir), 'status': 'unregistered'}
    if lock.is_dir():
        return {'stateDir': str(state_dir), 'status': 'current-lock-directory'}
    data = json.loads(lock.read_text(encoding='utf-8-sig'))
    alive = pid_alive(data.get('pid'))
    return {'stateDir': str(state_dir), 'status': 'legacy-lock-file',
            'pid': data['pid'], 'version': data.get('version'), 'processAlive': alive}


def repair(state_dir, legacy_cli, node='node'):
    state_dir = Path(state_dir).expanduser().absolute()
    before = diagnose(state_dir)
    if before['status'] != 'legacy-lock-file':
        raise ValueError('Repair only handles the legacy regular-file lock')
    lock = state_dir / 'daemon.lock'
    original = lock.read_bytes()
    version = subprocess.check_output([node, str(legacy_cli), '--version'], text=True, timeout=30).strip()
    if version.removeprefix('v') != before['version']:
        raise ValueError('Use the original CLI version recorded in the lock')
    response = subprocess.run([node, str(legacy_cli), 'daemon', 'stop', '--state-dir', str(state_dir), '--json'],
                              capture_output=True, text=True, timeout=45, check=True)
    result = json.loads(response.stdout)
    if not result.get('success') or result.get('data', {}).get('warnings'):
        raise RuntimeError('Original CLI did not confirm a clean daemon stop')
    if pid_alive(before['pid']):
        raise RuntimeError('Daemon PID still exists; recovery is incomplete')
    if not lock.exists():
        return {'status': 'stopped-and-cleared', 'stateDir': str(state_dir)}
    if lock.is_symlink() or not lock.is_file() or lock.read_bytes() != original:
        raise RuntimeError('Registration changed during recovery; retry diagnosis')
    backup = lock.with_name('daemon.lock.legacy-' + uuid.uuid4().hex + '.bak')
    lock.rename(backup)
    return {'status': 'legacy-lock-archived', 'backup': str(backup), 'stateDir': str(state_dir)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--state-dir', type=Path, required=True)
    parser.add_argument('--repair-legacy-lock', action='store_true')
    parser.add_argument('--legacy-cli', type=Path)
    parser.add_argument("--serial", help="Also check readiness of an explicitly selected Android emulator")
    args = parser.parse_args()
    if args.repair_legacy_lock and not args.legacy_cli:
        parser.error('--legacy-cli is required for repair')
    try:
        result = repair(args.state_dir, args.legacy_cli) if args.repair_legacy_lock else diagnose(args.state_dir)
        if args.serial:
            try:
                probe = subprocess.run(["adb", "-s", args.serial, "shell", "getprop", "sys.boot_completed"],
                                       capture_output=True, text=True, timeout=5)
                ready = probe.returncode == 0 and probe.stdout.strip() == "1"
            except subprocess.TimeoutExpired:
                ready = False
            result["emulator"] = {"serial": args.serial, "ready": ready,
                "recovery": "No action required" if ready else "Follow the ownership workflow and use tools/android_device_claim.py boot with your session UUID. Leave existing emulators and locks alone."}
        print(json.dumps(result, indent=2))
        return 0
    except (ValueError, OSError, RuntimeError, subprocess.SubprocessError) as error:
        print(json.dumps({'status': 'blocked', 'error': str(error)}))
        return 1

if __name__ == '__main__':
    raise SystemExit(main())
