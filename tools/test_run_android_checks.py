import contextlib
import io
import unittest
import json
import subprocess
import tempfile
from pathlib import Path
from unittest.mock import patch
import run_android_checks
from run_android_checks import parse_result

def run_main():
    out = io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
        code = run_android_checks.main()
    return code, out.getvalue()

CLASS = 'ph.notifly.ui.ExactMoneyTest'
def output(code=0, cls=CLASS, count=1):
    classes = cls.split(',')
    def record(name, status):
        return f'INSTRUMENTATION_STATUS: class={name}\nINSTRUMENTATION_STATUS: test=exact\nINSTRUMENTATION_STATUS: numtests={count * len(classes)}\nINSTRUMENTATION_STATUS_CODE: {status}\n'
    return ''.join(record(name, 1) + record(name, code) for name in classes) + 'INSTRUMENTATION_CODE: -1\n'

class DeviceResultTest(unittest.TestCase):
    def test_pass_class_and_method(self):
        self.assertTrue(parse_result(output(), CLASS)['passed'])
        self.assertTrue(parse_result(output(), CLASS+'#exact')['passed'])

    def test_reject_incomplete_or_wrong_results(self):
        for raw, selector in ((output(-2), CLASS), (output(-3), CLASS),
                              (output(-4), CLASS), (output(cls='Other'), CLASS),
                              (output(), CLASS+'#missing'), (output(count=2), CLASS),
                              ('INSTRUMENTATION_CODE: -1', CLASS),
                              (output().replace('INSTRUMENTATION_CODE: -1', 'INSTRUMENTATION_CODE: 0'), CLASS),
                              (output()+'INSTRUMENTATION_FAILED: crash', CLASS)):
            with self.subTest(raw=raw):
                self.assertFalse(parse_result(raw, selector)['passed'])

    def test_combined_run_fails_when_any_class_fails(self):
        raw = output(cls=CLASS).replace('INSTRUMENTATION_CODE: -1\n', '') + output(-2, cls='ph.notifly.ui.OtherTest')
        raw = raw.replace('numtests=1', 'numtests=2')
        self.assertFalse(parse_result(raw, CLASS)['passed'])
        self.assertFalse(parse_result(raw, 'ph.notifly.ui.OtherTest')['passed'])

    def test_combined_run_counts_only_the_selected_classes_tests(self):
        other = 'ph.notifly.ui.OtherTest'
        raw = output(cls=f'{CLASS},{other}')
        self.assertEqual([CLASS], [t['class'] for t in parse_result(raw, CLASS)['tests']])
        self.assertEqual([other], [t['class'] for t in parse_result(raw, other)['tests']])

class DeviceRunnerTest(unittest.TestCase):
    def setUp(self):
        self.claim = self.enterContext(patch.object(run_android_checks, 'require_claim', return_value={"session": "test-session", "transport": "7"}))

    def test_unclaimed_device_stops_before_any_command(self):
        self.claim.side_effect = RuntimeError('device is not claimed')
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            argv = ['runner', '--serial', 'emulator-5580', '--output', str(root/'temp/results')]
            with patch.object(run_android_checks, 'ROOT', root), patch.object(run_android_checks, 'command') as command, patch('sys.argv', argv):
                self.assertEqual(1, run_main()[0])
                command.assert_not_called()
            report = json.loads((root/'temp/results/results.json').read_text())
            self.assertEqual(['device is not claimed'], report['errors'])

    def test_commands_recheck_ownership_before_install_or_instrumentation(self):
        self.claim.side_effect = RuntimeError('identity changed')
        for tail in (['install', '-r', 'test.apk'], ['shell', 'am', 'instrument']):
            with patch.object(run_android_checks.subprocess, 'run') as run:
                with self.assertRaises(RuntimeError):
                    run_android_checks.command(['adb', '-s', 'emulator-5580', *tail])
                run.assert_not_called()

    def test_guarded_commands_use_verified_transport_instead_of_reusable_serial(self):
        with patch.object(run_android_checks.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run:
            run_android_checks.command(['adb', '-s', 'emulator-5580', 'shell', 'input', 'tap', '1', '1'])
        self.assertEqual(['adb', '-t', '7', 'shell', 'input', 'tap', '1', '1'], run.call_args.args[0])

    def test_runs_all_selectors_in_one_instrumentation_and_persists_report(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            selectors = [CLASS, "ph.notifly.ui.OtherTest"]
            calls = []
            def command(args, timeout=60):
                calls.append(args)
                if args[-1] == "get-state":
                    return "device"
                if "wait-for-device" in args:
                    return ""
                if "instrument" in args:
                    return output(cls=args[args.index("class")+1])
                return "fixture"
            argv = ['runner', '--serial', 'test-device', '--no-build', '--output', str(root/'temp/results')]
            for selector in selectors:
                argv += ['--class', selector]
            with patch.object(run_android_checks, 'ROOT', root), patch.object(run_android_checks, 'command', side_effect=command), patch('sys.argv', argv):
                code, text = run_main()
                self.assertEqual(0, code)
                self.assertIn(f'{CLASS}: PASS', text)
            report = json.loads((root/'temp/results/results.json').read_text())
            self.assertTrue(report['passed'])
            instrumentation = [c for c in calls if 'instrument' in c]
            self.assertTrue(any('wait-for-device' in c for c in calls[:2]), 'boot wait precedes install')
            self.assertEqual([','.join(selectors)], [c[c.index('class')+1] for c in instrumentation])

    def test_retries_selector_once_after_startup_crash(self):
        crash = 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n'
        for responses, expected_passed, expected_runs in (([crash, output()], True, 2), ([crash, crash], False, 2)):
            with self.subTest(responses=responses), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                pending = list(responses)
                runs = []
                def command(args, timeout=60):
                    if args[-1] == "get-state":
                        return "device"
                    if "wait-for-device" in args:
                        return ""
                    if "instrument" in args:
                        runs.append(args)
                        return pending.pop(0)
                    return "fixture"
                argv = ['runner', '--serial', 'test-device', '--no-build', '--class', CLASS, '--output', str(root/'temp/results')]
                with patch.object(run_android_checks, 'ROOT', root), patch.object(run_android_checks, 'command', side_effect=command), patch('sys.argv', argv):
                    self.assertEqual(0 if expected_passed else 1, run_main()[0])
                self.assertEqual(expected_runs, len(runs))
                self.assertTrue((root/'temp/results/instrumentation-crashed.txt').exists())

    def test_duplicate_selector_rejected_before_device_access(self):
        argv = ['runner', '--serial', 'test', '--class', CLASS, '--class', CLASS]
        with patch('sys.argv', argv), patch.object(run_android_checks, 'command') as command:
            with self.assertRaises(SystemExit) as error:
                run_main()
            self.assertEqual(2, error.exception.code)
            command.assert_not_called()

    def test_preflight_failure_persists_failed_report(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            argv = ['runner', '--serial', 'test-device', '--output', str(root/'temp/results')]
            with patch.object(run_android_checks, 'ROOT', root), patch.object(run_android_checks, 'command', side_effect=RuntimeError('not ready')), patch('sys.argv', argv):
                self.assertEqual(1, run_main()[0])
            self.assertFalse(json.loads((root/'temp/results/results.json').read_text())['passed'])

if __name__ == '__main__':
    unittest.main()
