import hashlib
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import share_test_image as image


class CleanupTest(unittest.TestCase):
    def setUp(self):
        self.claim = self.enterContext(patch.object(image, 'require_claim', return_value={"transport": "9"}))

    def test_adb_wrappers_pin_each_command_to_verified_transport(self):
        with patch.object(image.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, b"", b"")) as run:
            image.adb("emulator-5580", "shell", "input", "tap", "1", "1")
            image.remote_exists("emulator-5580", image.REMOTE)
        self.assertEqual(["adb", "-t", "9", "shell", "input", "tap", "1", "1"], run.call_args_list[0].args[0])
        self.assertEqual(["adb", "-t", "9", "shell", "test", "-e", image.REMOTE], run.call_args_list[1].args[0])

    def test_unclaimed_device_blocks_input_screenshots_and_cleanup(self):
        self.claim.side_effect = RuntimeError('device is not claimed')
        with patch.object(image.subprocess, 'run') as run:
            for action in (lambda: image.adb('emulator-5580', 'shell', 'input', 'tap', '1', '1'),
                           lambda: image.adb('emulator-5580', 'exec-out', 'screencap', '-p'),
                           lambda: image.remote_exists('emulator-5580', image.REMOTE)):
                with self.assertRaises(RuntimeError):
                    action()
            run.assert_not_called()

    def test_remote_exists_distinguishes_missing_path_from_adb_failure(self):
        with patch.object(image.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, b"", b"")):
            self.assertTrue(image.remote_exists("emulator-5556", image.REMOTE))
        with patch.object(image.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, b"", b"")):
            self.assertFalse(image.remote_exists("emulator-5556", image.REMOTE))
        with patch.object(image.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, b"", b"device offline")):
            with self.assertRaises(subprocess.CalledProcessError):
                image.remote_exists("emulator-5556", image.REMOTE)
        with patch.object(image.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, b"device offline", b"")):
            with self.assertRaises(subprocess.CalledProcessError):
                image.remote_exists("emulator-5556", image.REMOTE)

    def test_share_refuses_to_overwrite_existing_image(self):
        device_image = [b"user image"]
        original_hash = hashlib.sha256(device_image[0]).hexdigest()

        def fake_adb(args, **kwargs):
            if args[3:5] == ["shell", "test"]:
                return subprocess.CompletedProcess(args, 0, b"", b"")
            if args[3] == "push":
                device_image[0] = Path(args[-1]).read_bytes()
            return subprocess.CompletedProcess(args, 0, b"", b"")

        with patch.object(image.subprocess, "run", side_effect=fake_adb) as adb:
            with self.assertRaisesRegex(SystemExit, "already exists"):
                image.share("emulator-5556", 0)
        self.assertEqual(hashlib.sha256(device_image[0]).hexdigest(), original_hash)
        self.assertEqual(adb.call_count, 1)

    def test_scale_prefers_override_size_and_falls_back_to_physical(self):
        self.assertEqual(image.parse_wm_size("Physical size: 720x1600\nOverride size: 1000x2200"), (1000, 2200))
        self.assertEqual(image.parse_wm_size("Physical size: 720x1600"), (720, 1600))

    def test_cleanup_matches_canonical_media_path_after_verifying_bytes(self):
        content = b"synthetic image"
        with tempfile.TemporaryDirectory() as directory:
            stamp = Path(directory) / "stamp"
            stamp.write_text(hashlib.sha256(content).hexdigest())
            with patch.object(image, "STAMP", stamp), patch.object(image, "adb") as adb:
                adb.side_effect = [content, "/storage/emulated/0/Pictures/test.png\r\n", "", ""]
                image.cleanup("emulator-5556")
                self.assertEqual(adb.call_args_list[-1].args[-1],
                                 "_data='/storage/emulated/0/Pictures/test.png'")
                self.assertFalse(stamp.exists())

    def test_cleanup_preserves_image_and_stamp_on_hash_or_path_mismatch(self):
        for content, canonical in ((b"other image", ""), (b"synthetic image", ""),
                                   (b"synthetic image", "/storage/bad'path")):
            with self.subTest(content=content, canonical=canonical), tempfile.TemporaryDirectory() as directory:
                stamp = Path(directory) / "stamp"
                stamp.write_text(hashlib.sha256(b"synthetic image").hexdigest())
                with patch.object(image, "STAMP", stamp), patch.object(image, "adb") as adb:
                    adb.side_effect = [content, canonical]
                    with self.assertRaises(SystemExit):
                        image.cleanup("emulator-5556")
                    self.assertTrue(stamp.exists())
                    self.assertTrue(all(call.args[2] not in ("rm", "content")
                                        for call in adb.call_args_list))


class ShareTest(unittest.TestCase):
    def test_existing_destination_aborts_before_stamp_or_push(self):
        with tempfile.TemporaryDirectory() as directory:
            stamp = Path(directory) / "stamp"
            with patch.object(image, "STAMP", stamp), patch.object(image, "remote_exists", return_value=True), patch.object(image, "adb") as adb:
                with self.assertRaises(SystemExit):
                    image.share("emulator-5556", 0)
                self.assertFalse(stamp.exists())
                self.assertFalse(any(call.args[1] == "push" for call in adb.call_args_list))
