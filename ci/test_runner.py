"""Offline checks for the GitHub-hosted instrumentation driver."""
import contextlib
import importlib.util
import io
import os
import tempfile
from pathlib import Path
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('runner', Path(__file__).with_name('android-tests.py'))
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class RunnerTest(unittest.TestCase):
    def test_selection(self):
        for marker in ('full', 'editor', 'class:DeliveryTest'):
            self.assertEqual(runner.selection(f'Check [emulator-{marker}]'), marker)
        for title in ('', '[emulator-full] [emulator-editor]', '[emulator-class:a;echo]'):
            with self.assertRaises(ValueError):
                runner.selection(title)
        with self.assertRaises(ValueError):
            runner.plan('class:Missing')

    def test_dependencies(self):
        delivery = runner.plan('class:DeliveryTest')
        for second, first in runner.RESTARTS.items():
            self.assertEqual(delivery[delivery.index((runner.DELIVERY, first)) + 1],
                             (runner.DELIVERY, second))
        assistant = runner.plan('class:' + runner.ASSISTANT)
        self.assertEqual(assistant[0], (runner.DELIVERY, runner.LAST))
        self.assertEqual(assistant[1][0], runner.ASSISTANT)

    def test_failure_blocks_dependent_but_continues(self):
        seen = []
        def execute(name, method):
            seen.append(method)
            if method == runner.LAST:
                raise RuntimeError('private')
        output = io.StringIO()
        with patch.dict(os.environ, GITHUB_STEP_SUMMARY=''), patch.object(runner, 'diagnostics'), \
                patch.object(runner, 'adb', side_effect=['device', 'RUNNING_UNLOCKED']), contextlib.redirect_stdout(output):
            with self.assertRaisesRegex(RuntimeError, 'Incomplete'):
                runner.exercise([(runner.DELIVERY, runner.LAST), (runner.ASSISTANT, 'blocked'),
                                 ('Other', 'independent')], execute)
        self.assertEqual(seen, [runner.LAST, 'independent'])
        self.assertIn('BLOCKED', output.getvalue())
        self.assertIn('1/3 passed', output.getvalue())
        self.assertNotIn('private', output.getvalue())

    def test_filter(self):
        self.assertEqual(runner.filtered('AssertionError: secret at x.y(Test.kt:12) token'),
                         'AssertionError\nTest.kt:12')
        startup = ('ERROR | x86_64 emulation currently requires hardware acceleration! secret\n'
                   'FATAL | /dev/kvm: Permission denied')
        self.assertEqual(runner.filtered(startup).splitlines(),
                         ['FATAL', 'ERROR |', 'requires hardware acceleration', 'Permission denied'])

    def test_a_shell_that_is_not_ready_yet_means_still_booting(self):
        not_ready = runner.sp.CalledProcessError(1, 'adb')
        with patch.object(runner, 'adb', side_effect=[not_ready, '', '1']):
            self.assertEqual([runner.booted(), runner.booted(), runner.booted()], [False, False, True])

    def test_the_device_counts_as_usable_only_when_online_and_unlocked(self):
        refused = runner.sp.CalledProcessError(255, 'adb')
        cases = [(['device', 'RUNNING_UNLOCKED'], True),
                 (['device', 'RUNNING_LOCKED', 'false'], False),
                 (['device', refused, 'true'], True),
                 (['device', refused, refused], False),
                 (['offline'], False),
                 ([runner.sp.TimeoutExpired('adb', 30)], False)]
        for replies, expected in cases:
            with patch.object(runner, 'adb', side_effect=replies):
                self.assertEqual(runner.usable(), expected, replies)

    def test_diagnostics_reach_the_job_log(self):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, 'emulator.log').write_text('FATAL | /dev/kvm: Permission denied secret')
            output = io.StringIO()
            with patch.dict(os.environ, RUNNER_TEMP=tmp), contextlib.redirect_stdout(output), \
                    patch.object(runner, 'adb', side_effect=runner.sp.TimeoutExpired('adb', 10)):
                runner.diagnostics()
            for text in (output.getvalue(), Path(tmp, 'filtered-android.txt').read_text()):
                self.assertIn('Permission denied', text)
                self.assertNotIn('secret', text)

    def test_each_case_starts_after_queued_broadcasts_are_delivered(self):
        calls = []
        def adb(*args, timeout=30):
            calls.append(args)
            if args[:3] == ('shell', 'pm', 'clear'):
                return 'Success'
            if 'instrument' in args:
                return 'OK (1 test)\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1'
            return ''
        with patch.object(runner, 'adb', side_effect=adb):
            runner.run_case('devicetest.ExactAlarmAccessTest', 'aCase', 'Etc/UTC')
        barrier = calls.index(('shell', 'am', 'wait-for-broadcast-barrier'))
        start = next(i for i, call in enumerate(calls) if 'instrument' in call)
        self.assertGreater(barrier, max(i for i, call in enumerate(calls) if call[:2] in (
            ('shell', 'pm'), ('shell', 'appops'), ('shell', 'cmd'), ('shell', 'settings'))))
        self.assertLess(barrier, start)

    def test_the_process_behind_an_anr_is_named(self):
        self.assertEqual(runner.filtered('ANR in com.google.android.gms.persistent (secret)').splitlines(),
                         ['ANR in', 'ANR process com.google.android.gms.persistent'])

    def test_the_focused_window_is_reported_by_name_only(self):
        dump = ('  mCurrentFocus=Window{4f2a u0 Application Not Responding: com.android.systemui}\n'
                '  mFocusedApp=ActivityRecord{secret}')
        self.assertEqual(runner.focus(dump), 'Application Not Responding: com.android.systemui')
        self.assertEqual(runner.focus('mCurrentFocus=null'), 'none')
        self.assertEqual(runner.focus('mCurrentFocus=Window{1 u0 System UI isn\u2019t responding}'),
                         'System UI isn?t responding')
        self.assertEqual(runner.focus('no focus line'), 'absent')

    def test_diagnostics_name_the_window_in_front(self):
        with tempfile.TemporaryDirectory() as tmp:
            output = io.StringIO()
            replies = ['ANR in com.android.systemui', 'mCurrentFocus=Window{1 u0 com.android.systemui}',
                       '  mInputShown=true secret']
            with patch.dict(os.environ, RUNNER_TEMP=tmp), contextlib.redirect_stdout(output), \
                    patch.object(runner, 'adb', side_effect=replies):
                runner.diagnostics()
            self.assertIn('Focus com.android.systemui', output.getvalue())
            self.assertIn('Keyboard shown', output.getvalue())
            self.assertNotIn('secret', output.getvalue())

    def test_the_keyboard_is_reported_as_shown_hidden_or_unknown(self):
        self.assertEqual(runner.keyboard('mServedView=x\n  mInputShown=true'), 'shown')
        self.assertEqual(runner.keyboard('mInputShown=false'), 'hidden')
        self.assertEqual(runner.keyboard(''), 'unknown')


if __name__ == '__main__':
    unittest.main()
