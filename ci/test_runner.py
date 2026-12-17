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
                patch.object(runner, 'adb', side_effect=['device', 'true']), contextlib.redirect_stdout(output):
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

    def test_a_device_that_never_appears_leaves_readable_diagnostics(self):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, 'emulator.log').write_text('FATAL | /dev/kvm: Permission denied secret')
            output = io.StringIO()
            env = dict(GITHUB_ACTIONS='true', RUNNER_ENVIRONMENT='github-hosted', RUNNER_TEMP=tmp)
            with patch.dict(os.environ, env), contextlib.redirect_stdout(output), \
                    patch.object(runner, 'adb', side_effect=runner.sp.TimeoutExpired('adb', 180)):
                with self.assertRaises(runner.sp.TimeoutExpired):
                    runner.main([])
            for text in (output.getvalue(), Path(tmp, 'filtered-android.txt').read_text()):
                self.assertIn('Permission denied', text)
                self.assertNotIn('secret', text)


if __name__ == '__main__':
    unittest.main()
