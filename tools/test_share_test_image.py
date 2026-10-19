import hashlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import share_test_image as image


class CleanupTest(unittest.TestCase):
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
