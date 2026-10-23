"""Reserve an agent AVD before launch, or claim a device explicitly assigned by the user.

Claims are shared across worktrees under ~/.agents/android-devices. Set
NOTIFLY_DEVICE_SESSION to the handoff UUID. No implicit selection or stale-claim takeover.
"""
import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import time
import uuid

ROOT = Path(__file__).resolve().parents[1]
STATE = Path.home() / ".agents" / "android-devices"
POOL = Path(__file__).with_name("agent_avds.json")


def session_id(value=None):
    value = value or os.environ.get("NOTIFLY_DEVICE_SESSION", "")
    try:
        return str(uuid.UUID(value))
    except ValueError:
        raise RuntimeError("Set NOTIFLY_DEVICE_SESSION to this session's handoff UUID") from None


def adb(*args):
    result = subprocess.run(["adb", *args], capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=15)
    if result.returncode:
        raise RuntimeError(f"ADB ownership probe failed: {result.stderr.strip()}")
    return result.stdout.strip()


def devices():
    return {parts[0]: parts[1] for line in adb("devices").splitlines()
            if len(parts := line.split()) >= 2 and not line.startswith("List of devices")}


def avd_name(serial):
    lines = [line.strip() for line in adb("-s", serial, "emu", "avd", "name").splitlines() if line.strip()]
    if len(lines) != 2 or lines[1].strip() != "OK" or not lines[0].strip():
        raise RuntimeError(f"Cannot establish AVD identity for {serial}")
    return lines[0].strip()


def identity(serial):
    name = avd_name(serial)
    try:
        boot = str(uuid.UUID(adb("-s", serial, "shell", "cat", "/proc/sys/kernel/random/boot_id")))
    except ValueError:
        raise RuntimeError(f"Cannot establish boot identity for {serial}") from None
    for line in adb("devices", "-l").splitlines():
        parts = line.split()
        if parts[:2] == [serial, "device"]:
            transport = next((p.removeprefix("transport_id:") for p in parts if p.startswith("transport_id:")), "")
            if transport.isdigit():
                return name, boot, transport
    raise RuntimeError(f"Cannot establish ADB transport identity for {serial}")


def read_claims():
    path = STATE / "claims.json"
    if not path.exists():
        return {}
    try:
        claims = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(claims, dict) or any(
            not isinstance(c, dict) or c.get("avd") != name or
            not all(k in c for k in ("session", "serial", "boot", "transport", "launched"))
            for name, c in claims.items()
        ):
            raise ValueError("Invalid claim records")
        serials = set()
        for claim in claims.values():
            if (not isinstance(claim["avd"], str) or not claim["avd"] or
                str(uuid.UUID(claim["session"])) != claim["session"] or
                not re.fullmatch(r"emulator-\d+", claim["serial"]) or
                type(claim["launched"]) is not bool or claim["serial"] in serials):
                raise ValueError("Invalid claim identity")
            serials.add(claim["serial"])
            if claim.get("pid") is not None and (type(claim["pid"]) is not int or claim["pid"] <= 0):
                raise ValueError("Invalid launch process")
            if claim["boot"] is None:
                if claim["transport"] is not None or claim["launched"]:
                    raise ValueError("Invalid reservation")
            elif (str(uuid.UUID(claim["boot"])) != claim["boot"] or
                  not isinstance(claim["transport"], str) or not claim["transport"].isdigit()):
                raise ValueError("Invalid bound claim")
        return claims
    except (ValueError, TypeError, AttributeError) as error:
        raise RuntimeError(f"Invalid device registry at {path}; retain it for manual recovery") from error


@contextmanager
def edit_claims():
    STATE.mkdir(parents=True, exist_ok=True)
    lock = STATE / "registry.lock"
    try:
        lock.mkdir()
    except FileExistsError:
        raise RuntimeError(f"Device registry is busy: {lock}; retry, never remove another session's lock") from None
    temporary = STATE / f"claims-{uuid.uuid4()}.tmp"
    try:
        claims = read_claims()
        yield claims
        temporary.write_text(json.dumps(claims, indent=2) + "\n", encoding="utf-8")
        os.replace(temporary, STATE / "claims.json")
    finally:
        temporary.unlink(missing_ok=True)
        lock.rmdir()


def owned(claims, serial, session):
    claim = next((c for c in claims.values() if c["serial"] == serial), None)
    if not claim or claim["session"] != session:
        raise RuntimeError(f"{serial} is not claimed by this session; reserve/bind it or obtain an explicit user assignment")
    return claim


def verify_identity(claim, shutdown=False):
    if not claim["boot"]:
        raise RuntimeError("AVD is reserved but not bound; bind only after this session launched it")
    if shutdown and not claim["launched"]:
        raise RuntimeError("This session did not launch this emulator; leave it running")
    if identity(claim["serial"]) != (claim["avd"], claim["boot"], claim["transport"]):
        raise RuntimeError("Emulator identity changed; do not reuse its serial or silently rebind")
    return claim


def require_claim(serial, session=None, shutdown=False):
    """Check ownership before device access, including serial reuse after a reboot."""
    return verify_identity(owned(read_claims(), serial, session_id(session)), shutdown)


def reserve(avd, serial, session):
    if avd not in json.loads(POOL.read_text(encoding="utf-8")):
        raise RuntimeError(f"{avd} is not in the dedicated agent pool: {POOL}")
    with edit_claims() as claims:
        if avd in claims or any(c["serial"] == serial for c in claims.values()):
            raise RuntimeError("AVD or serial already claimed; claims never expire automatically")
        connected = devices()
        if serial in connected:
            raise RuntimeError("Selected serial is already running or offline; it is not available")
        for current, state in connected.items():
            if current.startswith("emulator-"):
                if state != "device":
                    raise RuntimeError("An emulator is offline; cannot safely establish which AVDs are running")
                if avd_name(current) == avd:
                    raise RuntimeError("Selected AVD is already running; it is not available")
        claims[avd] = dict(avd=avd, serial=serial, session=session, boot=None, transport=None, launched=False)
        return claims[avd]


def bind(serial, session, pid=None):
    with edit_claims() as claims:
        claim = owned(claims, serial, session)
        if claim["boot"]:
            return verify_identity(claim)
        name, boot, transport = identity(serial)
        if name != claim["avd"]:
            raise RuntimeError("Started AVD does not match the reservation")
        claim.update(boot=boot, transport=transport, launched=True, pid=pid)
        return claim


def assign(serial, session):
    with edit_claims() as claims:
        name, boot, transport = identity(serial)
        if name in claims or any(c["serial"] == serial for c in claims.values()):
            raise RuntimeError("AVD or serial already claimed; its owner must release it first")
        claims[name] = dict(avd=name, serial=serial, session=session, boot=boot, transport=transport, launched=False)
        return claims[name]


def process_alive(pid):
    """Whether pid is still an emulator process; a reused pid with another image name counts as exited."""
    command = (["tasklist", "/FI", f"PID eq {pid}", "/FO", "CSV", "/NH"] if os.name == "nt"
               else ["ps", "-p", str(pid), "-o", "comm="])
    output = subprocess.run(command, capture_output=True, text=True, timeout=15).stdout.lower()
    return "emulator" in output or "qemu" in output


def release(serial, session):
    with edit_claims() as claims:
        claim = owned(claims, serial, session)
        connected = devices()
        if serial in connected:
            verify_identity(claim)
            if claim["launched"]:
                raise RuntimeError("Shut down the emulator this session launched before releasing its claim")
        elif claim["launched"] and claim.get("pid") and process_alive(claim["pid"]):
            # ADB can drop a running emulator; its serial vanishing does not prove it stopped.
            raise RuntimeError("Launched emulator process is still running; stop it before releasing its claim")
        del claims[claim["avd"]]


def port_available(port):
    with socket.socket() as console, socket.socket() as transport:
        try:
            console.bind(("127.0.0.1", port))
            transport.bind(("127.0.0.1", port + 1))
            return True
        except OSError:
            return False


def boot(avd=None, session=None, timeout=300):
    session = session_id(session)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise RuntimeError("Set ANDROID_HOME to the Android SDK before booting an agent AVD")
    binary = str(Path(sdk) / "emulator" / ("emulator.exe" if os.name == "nt" else "emulator"))
    installed = subprocess.run([binary, "-list-avds"], capture_output=True, text=True,
                               timeout=30, check=True).stdout.split()
    pool = [name for name in json.loads(POOL.read_text(encoding="utf-8")) if name != "notifly_ci"]
    if avd and avd not in pool:
        raise RuntimeError("Choose a local agent pool AVD; notifly_ci is reserved for CI")
    claims, connected = read_claims(), devices()
    running = set()
    for serial, state in connected.items():
        if serial.startswith("emulator-"):
            if state != "device":
                raise RuntimeError("An emulator is offline; cannot safely select an AVD")
            running.add(avd_name(serial))
    available = [name for name in ([avd] if avd else pool)
                 if name in installed and name not in claims and name not in running]
    if not available:
        raise RuntimeError("No stopped, unclaimed pool AVD is available; leave running devices alone")
    name = available[0]
    claimed_serials = {c["serial"] for c in claims.values()}
    port = next((p for p in range(5580, 5682, 2) if f"emulator-{p}" not in connected and
                 f"emulator-{p}" not in claimed_serials and port_available(p)), None)
    if port is None:
        raise RuntimeError("No free emulator console/ADB port pair; leave running devices alone")
    serial = f"emulator-{port}"
    reserve(name, serial, session)
    token = uuid.uuid4().hex
    log = ROOT / "temp" / "emulators" / f"{session}-{token}.log"
    process = None
    try:
        log.parent.mkdir(parents=True, exist_ok=True)
        launch_options = {"start_new_session": True}
        if os.name == "nt":
            startup = subprocess.STARTUPINFO()
            startup.dwFlags |= subprocess.STARTF_USESHOWWINDOW
            startup.wShowWindow = subprocess.SW_HIDE
            launch_options = dict(startupinfo=startup, creationflags=subprocess.DETACHED_PROCESS |
                                  subprocess.CREATE_NEW_PROCESS_GROUP)
        with socket.socket() as report, log.open("x", encoding="utf-8") as output:
            report.bind(("127.0.0.1", 0))
            report.listen(1)
            report.settimeout(30)
            process = subprocess.Popen([binary, "-avd", name, "-port", str(port), "-no-window",
                                        "-no-audio", "-no-boot-anim", "-no-snapshot",
                                        "-report-console", f"tcp:{report.getsockname()[1]},max=10"],
                                       stdin=subprocess.DEVNULL, stdout=output,
                                       stderr=subprocess.STDOUT, **launch_options)
            connection, _ = report.accept()
            with connection:
                connection.settimeout(10)
                with connection.makefile("rb") as response:
                    if response.read(16).strip() != str(port).encode("ascii"):
                        raise RuntimeError("Launched emulator reported a different console port")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError(f"Emulator process exited ({process.returncode})")
            try:
                ready = adb("-s", serial, "shell", "getprop", "sys.boot_completed") == "1"
            except (RuntimeError, subprocess.TimeoutExpired):
                ready = False
            if ready:
                claim = bind(serial, session, process.pid)
                if process.poll() is not None:
                    raise RuntimeError("Emulator exited while binding its claim")
                return dict(claim, log=str(log))
            time.sleep(2)
        raise RuntimeError("Emulator boot timed out")
    except BaseException as error:
        try:
            if process is not None and process.poll() is None:
                if os.name == "nt":
                    # emulator.exe owns a QEMU child; terminating only the parent leaks the device.
                    subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                                   capture_output=True, text=True, timeout=15, check=True)
                    process.wait(timeout=10)
                else:
                    process.terminate()
                    try:
                        process.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait(timeout=10)
                # ADB can briefly list the stopped process while its transport disconnects.
                for _ in range(20):
                    if serial not in devices():
                        break
                    time.sleep(0.5)
            # Retain the reservation if a child process or another device still occupies the serial.
            release(serial, session)
        except (RuntimeError, OSError, subprocess.SubprocessError) as cleanup_error:
            raise RuntimeError(f"{error}; cleanup incomplete, retain claim for {serial}: {cleanup_error}. Log: {log}") from error
        if isinstance(error, (KeyboardInterrupt, SystemExit)):
            raise
        raise RuntimeError(f"{error}. Log: {log}") from error


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("boot", "reserve", "bind", "assign", "check", "release", "list"))
    parser.add_argument("--serial")
    parser.add_argument("--session", help="Defaults to NOTIFLY_DEVICE_SESSION")
    parser.add_argument("--avd", help="Dedicated AVD name: optional for boot, required for reserve")
    parser.add_argument("--user-assigned", action="store_true", help="Attest that the user explicitly assigned this running device")
    parser.add_argument("--shutdown", action="store_true", help="check also verifies this session launched the emulator")
    args = parser.parse_args(argv)
    try:
        if args.command == "list":
            print(json.dumps(dict(pool=json.loads(POOL.read_text(encoding="utf-8")), claims=read_claims()), indent=2))
            return 0
        if args.command == "boot":
            if args.serial:
                parser.error("boot selects and reserves its serial; omit --serial")
            print(json.dumps(boot(args.avd, args.session), indent=2))
            return 0
        if not args.serial or not re.fullmatch(r"emulator-\d+", args.serial):
            parser.error("--serial must be an explicit emulator-NNNN serial")
        session = session_id(args.session)
        if args.command == "reserve":
            if not args.avd:
                parser.error("reserve requires --avd")
            result = reserve(args.avd, args.serial, session)
        elif args.command == "bind":
            result = bind(args.serial, session)
        elif args.command == "assign":
            if not args.user_assigned:
                parser.error("assign requires --user-assigned and an explicit assignment from the user")
            result = assign(args.serial, session)
        elif args.command == "check":
            result = require_claim(args.serial, session, args.shutdown)
        else:
            result = release(args.serial, session)
        print(json.dumps(result, indent=2))
        return 0
    except (RuntimeError, OSError, ValueError, subprocess.SubprocessError) as error:
        print(error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
