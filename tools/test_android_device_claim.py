import contextlib
import io
import json
import socket
from pathlib import Path
import tempfile
import subprocess
import unittest
from unittest.mock import Mock, patch

import android_device_claim as device

SESSION = "90a08438-f75f-42ce-a448-49c8f3f41bda"
OTHER = "2ed9ad25-048b-40af-bacc-2e94b98c3042"
BOOT = "397efb1e-19ac-4b3b-8707-8e4c0c940bac"
SERIAL = "emulator-5580"
AVD = "notifly_agent_1"


class DeviceClaimTest(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(tempfile.TemporaryDirectory())
        self.state = Path(directory)
        self.enterContext(patch.object(device, "STATE", self.state))
        self.connected = self.enterContext(patch.object(device, "devices", return_value={}))
        self.identity = self.enterContext(patch.object(device, "identity", return_value=(AVD, BOOT, "1")))

    def bound(self):
        device.reserve(AVD, SERIAL, SESSION)
        device.bind(SERIAL, SESSION)
        self.connected.return_value = {SERIAL: "device"}

    def test_only_owner_can_use_or_release_and_launch_controls_shutdown(self):
        self.bound()
        self.assertTrue(device.require_claim(SERIAL, SESSION, shutdown=True)["launched"])
        for action in (lambda: device.require_claim(SERIAL, OTHER), lambda: device.release(SERIAL, OTHER),
                       lambda: device.reserve(AVD, "emulator-5582", OTHER), lambda: device.release(SERIAL, SESSION)):
            with self.assertRaises(RuntimeError):
                action()
        self.connected.return_value = {}
        device.release(SERIAL, SESSION)
        self.assertEqual({}, device.read_claims())

    def test_adb_disconnect_does_not_release_a_running_launched_emulator(self):
        device.reserve(AVD, SERIAL, SESSION)
        device.bind(SERIAL, SESSION, 12345)
        self.assertEqual(12345, device.read_claims()[AVD]["pid"])
        with patch.object(device, "process_alive", return_value=True) as alive:
            with self.assertRaisesRegex(RuntimeError, "still running"):
                device.release(SERIAL, SESSION)
            alive.assert_called_once_with(12345)
            self.assertIn(AVD, device.read_claims())
            alive.return_value = False
            device.release(SERIAL, SESSION)
        self.assertEqual({}, device.read_claims())

    def test_running_and_offline_emulators_cannot_be_reserved(self):
        for connected in ({SERIAL: "device"}, {SERIAL: "offline"}, {"emulator-5554": "device"},
                          {"emulator-5554": "offline"}):
            with self.subTest(connected=connected):
                self.connected.return_value = connected
                with patch.object(device, "avd_name", return_value=AVD), self.assertRaises(RuntimeError):
                    device.reserve(AVD, SERIAL, SESSION)
                self.assertEqual({}, device.read_claims())

    def test_assignment_requires_attestation_and_preserves_borrowed_emulator(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            device.main(["assign", "--serial", SERIAL, "--session", SESSION])
        self.identity.assert_not_called()
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, device.main(["assign", "--serial", SERIAL, "--session", SESSION, "--user-assigned"]))
        self.connected.return_value = {SERIAL: "device"}
        self.assertFalse(device.require_claim(SERIAL, SESSION)["launched"])
        with self.assertRaisesRegex(RuntimeError, "did not launch"):
            device.require_claim(SERIAL, SESSION, shutdown=True)
        device.release(SERIAL, SESSION)

    def test_serial_reuse_or_reboot_rejects_check_rebind_and_release(self):
        self.bound()
        for identity in (("personal_avd", BOOT, "1"), (AVD, OTHER, "1"), (AVD, BOOT, "2")):
            self.identity.return_value = identity
            for action in (lambda: device.require_claim(SERIAL, SESSION), lambda: device.bind(SERIAL, SESSION),
                           lambda: device.release(SERIAL, SESSION)):
                with self.subTest(identity=identity), self.assertRaises(RuntimeError):
                    action()
        self.assertIn(AVD, device.read_claims())

    def test_unbound_and_wrong_avd_cannot_be_used(self):
        device.reserve(AVD, SERIAL, SESSION)
        with self.assertRaisesRegex(RuntimeError, "not bound"):
            device.require_claim(SERIAL, SESSION)
        self.identity.return_value = ("personal", BOOT, "1")
        with self.assertRaises(RuntimeError):
            device.bind(SERIAL, SESSION)
        self.assertIsNone(device.read_claims()[AVD]["boot"])

    def test_no_session_or_claim_stops_before_device_probe(self):
        with patch.dict(device.os.environ, {}, clear=True):
            with self.assertRaises(RuntimeError):
                device.require_claim(SERIAL)
        with self.assertRaises(RuntimeError):
            device.require_claim(SERIAL, SESSION)
        self.identity.assert_not_called()

    def test_lock_contention_and_corrupt_registry_fail_closed(self):
        with device.edit_claims():
            with self.assertRaisesRegex(RuntimeError, "busy"):
                device.reserve(AVD, SERIAL, SESSION)
        for content in ("{", "[]", '{"bad": {}}'):
            (self.state / "claims.json").write_text(content)
            with self.assertRaisesRegex(RuntimeError, "Invalid device registry"):
                device.reserve(AVD, SERIAL, SESSION)
            self.assertEqual(content, (self.state / "claims.json").read_text())
            self.assertFalse((self.state / "registry.lock").exists())

    def test_corrupt_record_values_fail_closed(self):
        self.bound()
        original = device.read_claims()
        for key, value in (("session", None), ("serial", []), ("boot", 12), ("launched", "false"), ("transport", None)):
            with self.subTest(key=key):
                record = {AVD: dict(original[AVD], **{key: value})}
                (self.state / "claims.json").write_text(json.dumps(record))
                with self.assertRaises(RuntimeError):
                    device.require_claim(SERIAL, SESSION)

    def test_failed_atomic_write_preserves_claim_and_releases_lock(self):
        self.bound()
        original = (self.state / "claims.json").read_bytes()
        self.connected.return_value = {}
        with patch.object(device.os, "replace", side_effect=OSError("disk full")), self.assertRaises(OSError):
            device.release(SERIAL, SESSION)
        self.assertEqual(original, (self.state / "claims.json").read_bytes())
        self.assertFalse((self.state / "registry.lock").exists())
        self.assertEqual([], list(self.state.glob("*.tmp")))

    def test_pool_and_serial_exclusivity(self):
        with self.assertRaisesRegex(RuntimeError, "dedicated agent pool"):
            device.reserve("personal", SERIAL, SESSION)
        device.reserve(AVD, SERIAL, SESSION)
        with self.assertRaises(RuntimeError):
            device.reserve("notifly_agent_2", SERIAL, OTHER)
        self.assertEqual([AVD], list(device.read_claims()))


class DeviceBootTest(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(device, "ROOT", root))
        self.enterContext(patch.object(device, "STATE", root / "claims"))
        self.enterContext(patch.dict(device.os.environ, {"ANDROID_HOME": str(root / "sdk")}))
        self.run = self.enterContext(patch.object(device.subprocess, "run", side_effect=self.run_command))
        self.connected = {}
        self.devices = self.enterContext(patch.object(device, "devices", side_effect=lambda: dict(self.connected)))
        self.enterContext(patch.object(device, "avd_name", return_value=AVD))
        self.ports = self.enterContext(patch.object(device, "port_available", return_value=True))
        self.identity = self.enterContext(patch.object(device, "identity", side_effect=lambda serial: (self.name, BOOT, "1")))
        self.alive = False
        self.foreign = False
        self.enterContext(patch.object(device, "process_alive", side_effect=lambda pid: self.alive))
        self.process = Mock(pid=12345)
        self.process.poll.side_effect = lambda: None if self.alive else 0
        self.process.terminate.side_effect = self.stop
        self.popen = self.enterContext(patch.object(device.subprocess, "Popen", side_effect=self.launch))
        self.adb = self.enterContext(patch.object(device, "adb", side_effect=self.probe))
        self.enterContext(patch.object(device.time, "sleep"))

    def launch(self, args, **kwargs):
        self.name = args[args.index("-avd") + 1]
        self.serial = "emulator-" + args[args.index("-port") + 1]
        reservation = device.read_claims()[self.name]
        self.assertEqual(SESSION, reservation["session"])
        self.assertIsNone(reservation["boot"])
        report_port = int(args[args.index("-report-console") + 1].split(":")[1].split(",")[0])
        with socket.create_connection(("127.0.0.1", report_port)) as report:
            report.sendall(b"9999" if self.foreign else self.serial.split("-")[1].encode("ascii"))
        self.connected[self.serial] = "device"
        self.alive = True
        return self.process

    def run_command(self, args, **kwargs):
        if args[0] == "taskkill":
            self.assertEqual(["taskkill", "/PID", "12345", "/T", "/F"], args)
            self.process.terminate()
        else:
            self.assertEqual("-list-avds", args[-1])
        return subprocess.CompletedProcess(args, 0, "notifly_agent_1\nnotifly_agent_2\n", "")

    def stop(self):
        self.alive = False
        if not self.foreign:
            self.connected.pop(self.serial, None)

    def probe(self, *args):
        self.assertEqual(("-s", self.serial, "shell", "getprop"), args[:4])
        self.assertEqual("sys.boot_completed", args[-1])
        return "1"

    def test_boot_reserves_before_launch_and_binds_unique_identity(self):
        self.ports.side_effect = [False, True]
        result = device.boot(session=SESSION)
        self.assertEqual("emulator-5582", result["serial"])
        self.assertTrue(result["launched"])
        self.assertEqual(SESSION, device.read_claims()[AVD]["session"])
        self.assertIn("-no-snapshot", self.popen.call_args.args[0])
        self.process.terminate.assert_not_called()
        with self.assertRaises(RuntimeError):
            device.require_claim(self.serial, OTHER)

    def test_skips_a_running_pool_avd_without_touching_it(self):
        self.connected["emulator-5554"] = "device"
        result = device.boot(session=SESSION)
        self.assertEqual("notifly_agent_2", result["avd"])
        self.assertIn("emulator-5554", self.connected)
        self.assertTrue(all(c.args[1] == self.serial for c in self.adb.call_args_list))

    def test_wrong_reported_port_stops_only_launched_process_and_retains_claim(self):
        self.foreign = True
        with self.assertRaisesRegex(RuntimeError, "cleanup incomplete"):
            device.boot(session=SESSION)
        self.process.terminate.assert_called_once()
        self.assertIn(self.serial, self.connected)
        self.assertIn(AVD, device.read_claims())
        self.assertIsNone(device.read_claims()[AVD]["boot"])

    def test_timeout_stops_owned_process_and_releases_reservation(self):
        with self.assertRaisesRegex(RuntimeError, "boot timed out"):
            device.boot(session=SESSION, timeout=0)
        self.process.terminate.assert_called_once()
        self.adb.assert_not_called()
        self.assertEqual({}, device.read_claims())

    def test_cleanup_waits_for_adb_transport_to_disconnect(self):
        stale_probes = []

        def connected():
            if hasattr(self, "serial") and not self.alive:
                stale_probes.append(True)
                if len(stale_probes) <= 2:
                    return {self.serial: "offline"}
            return dict(self.connected)

        self.devices.side_effect = connected
        with self.assertRaisesRegex(RuntimeError, "boot timed out") as error:
            device.boot(session=SESSION, timeout=0)
        self.assertNotIn("cleanup incomplete", str(error.exception))
        self.assertGreaterEqual(len(stale_probes), 3)
        self.assertEqual({}, device.read_claims())

    def test_failed_spawn_releases_reservation(self):
        self.popen.side_effect = OSError("failed to spawn")
        with self.assertRaisesRegex(RuntimeError, "failed to spawn"):
            device.boot(session=SESSION)
        self.process.terminate.assert_not_called()
        self.assertEqual({}, device.read_claims())

    def test_rejected_binding_cleans_up_launched_process(self):
        self.identity.side_effect = lambda serial: ("personal", BOOT, "1")
        with self.assertRaisesRegex(RuntimeError, "does not match"):
            device.boot(session=SESSION)
        self.process.terminate.assert_called_once()
        self.assertEqual({}, device.read_claims())

    def test_cleanup_failure_retains_reservation(self):
        self.process.terminate.side_effect = OSError("cannot stop process")
        with self.assertRaisesRegex(RuntimeError, "cleanup incomplete"):
            device.boot(session=SESSION, timeout=0)
        self.assertIn(AVD, device.read_claims())
        self.adb.assert_not_called()

    def test_busy_pool_or_no_ports_never_launches(self):
        with patch.object(device, "read_claims", return_value={"notifly_agent_1": {}, "notifly_agent_2": {}}):
            with self.assertRaisesRegex(RuntimeError, "No stopped"):
                device.boot(session=SESSION)
        self.ports.return_value = False
        with self.assertRaisesRegex(RuntimeError, "No free"):
            device.boot(session=SESSION)
        self.popen.assert_not_called()
        self.assertEqual({}, device.read_claims())

    def test_boot_refuses_missing_session_and_nonpool_avd(self):
        with patch.dict(device.os.environ, {}, clear=True), self.assertRaises(RuntimeError):
            device.boot()
        for name in ("personal", "notifly_ci"):
            with self.assertRaises(RuntimeError):
                device.boot(name, SESSION)
        self.popen.assert_not_called()


class DeviceProbeTest(unittest.TestCase):
    def test_avd_name_accepts_windows_console_blank_lines(self):
        with patch.object(device, "adb", return_value="notifly_agent_1\n\nOK\n\n"):
            self.assertEqual(AVD, device.avd_name(SERIAL))

    def test_identity_uses_explicit_serial_and_rejects_bad_boot_id(self):
        listing = f"List of devices attached\n{SERIAL} device product:sdk transport_id:1\n"
        with patch.object(device, "adb", side_effect=[AVD + "\nOK", BOOT, listing]) as adb:
            self.assertEqual((AVD, BOOT, "1"), device.identity(SERIAL))
            self.assertTrue(all(c.args[:2] == ("-s", SERIAL) for c in adb.call_args_list[:2]))
        with patch.object(device, "adb", side_effect=[AVD + "\nOK", ""]), self.assertRaises(RuntimeError):
            device.identity(SERIAL)


class GuardedWrapperTest(unittest.TestCase):
    def test_sync_probe_rechecks_claim_and_uses_its_transport(self):
        script = (device.ROOT / "tools/sync-prototype/run-android.ps1").read_text(encoding="utf-8")
        self.assertIn("$claim.transport", script)
        self.assertIn("& $adb -t $claim.transport @args", script)
        self.assertNotIn("& $adb -s $Serial", script)

    def test_ci_cleans_launch_process_and_waits_for_serial_before_release(self):
        workflow = (device.ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        cleanup = workflow.split("cleanup() {", 1)[1].split("trap cleanup EXIT", 1)[0]
        self.assertIn('kill "$emulator_pid"', cleanup)
        self.assertIn('wait "$emulator_pid"', cleanup)
        self.assertLess(cleanup.index("adb devices"),
                        cleanup.index("android_device_claim.py release"))
        self.assertIn("retaining its claim", cleanup)
        self.assertNotIn("emu kill", cleanup)


if __name__ == "__main__":
    unittest.main()
