import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock
from device_doctor import diagnose, repair

class DeviceDoctorTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.lock = self.root / 'daemon.lock'
        self.lock.write_text(json.dumps({'pid': 123456, 'version': '0.21.12'}))

    @patch('device_doctor.pid_alive', return_value=False)
    @patch('device_doctor.subprocess.check_output', return_value='0.21.12\n')
    @patch('device_doctor.subprocess.run', return_value=Mock(stdout='{"success":true,"data":{"mode":"not-running"}}'))
    def test_archive_retains_bytes(self, *_):
        original = self.lock.read_bytes()
        result = repair(self.root, 'old-cli')
        self.assertFalse(self.lock.exists())
        self.assertEqual(original, Path(result['backup']).read_bytes())

    @patch('device_doctor.pid_alive', return_value=True)
    @patch('device_doctor.subprocess.check_output', return_value='0.21.12')
    @patch('device_doctor.subprocess.run', return_value=Mock(stdout='{"success":true,"data":{}}'))
    def test_live_pid_never_archived(self, *_):
        with self.assertRaises(RuntimeError):
            repair(self.root, 'old-cli')
        self.assertTrue(self.lock.exists())

    @patch('device_doctor.pid_alive', return_value=False)
    @patch('device_doctor.subprocess.check_output', return_value='0.21.25')
    def test_wrong_cli_rejected(self, *_):
        with self.assertRaises(ValueError):
            repair(self.root, 'new-cli')
        self.assertTrue(self.lock.exists())

    @patch('device_doctor.pid_alive', return_value=True)
    @patch('device_doctor.subprocess.check_output', return_value='0.21.12')
    def test_disappearing_lock_does_not_prove_stopped(self, *_):
        def stop(*args, **kwargs):
            self.lock.unlink()
            return Mock(stdout='{"success":true,"data":{}}')
        with patch('device_doctor.subprocess.run', side_effect=stop):
            with self.assertRaises(RuntimeError):
                repair(self.root, 'old-cli')

    def test_current_directory_untouched(self):
        self.lock.unlink()
        self.lock.mkdir()
        self.assertEqual('current-lock-directory', diagnose(self.root)['status'])
        with self.assertRaises(ValueError):
            repair(self.root, 'cli')

if __name__ == '__main__':
    unittest.main()
