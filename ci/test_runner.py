"""Offline checks for the GitHub-hosted instrumentation driver."""
import contextlib
import importlib.util
import io
import json
import os
import re
import sys
import tempfile
from pathlib import Path
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('runner', Path(__file__).with_name('android-tests.py'))
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class Clock:
    """A fake clock that moves only when the code under test sleeps."""
    def __init__(self):
        self.now = 0.0

    def sleep(self, seconds):
        self.now += seconds

    def monotonic(self):
        return self.now


SOUND = 'content://media/internal/audio/media/27?title=Secret%20Tone&canonical=1'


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

    def test_the_restart_check_follows_its_setup_directly(self):
        setup = (runner.BEFORE_REBOOT, runner.REBOOTED[1])
        for suite in ('full', 'class:' + runner.REBOOT):
            cases = runner.plan(suite)
            checks = [case for case in cases if case[0] == runner.REBOOT]
            self.assertTrue(checks)
            self.assertEqual(cases[cases.index(checks[0]) - 1], setup)
        self.assertEqual(runner.plan('class:' + runner.REBOOT)[0], setup)

    def test_a_failed_restart_setup_blocks_the_check_after_the_restart(self):
        seen = []
        def execute(name, method):
            seen.append(name)
            if name == runner.BEFORE_REBOOT:
                raise RuntimeError('private')
        output = io.StringIO()
        with patch.dict(os.environ, GITHUB_STEP_SUMMARY=''), patch.object(runner, 'diagnostics'), \
                patch.object(runner, 'adb', side_effect=['device', 'RUNNING_UNLOCKED']), contextlib.redirect_stdout(output):
            with self.assertRaisesRegex(RuntimeError, 'Incomplete'):
                runner.exercise([(runner.BEFORE_REBOOT, runner.REBOOTED[1]),
                                 (runner.REBOOT, runner.REBOOTED[0])], execute)
        self.assertEqual(seen, [runner.BEFORE_REBOOT])
        self.assertIn('BLOCKED ' + runner.REBOOT, output.getvalue())

    def test_the_check_after_a_restart_runs_on_a_new_boot_without_resetting_the_app(self):
        calls = []
        boots = iter(['old', 'old', 'old', 'new', 'new'])
        def adb(*args, timeout=30):
            calls.append(args)
            if args == ('shell', 'cat', '/proc/sys/kernel/random/boot_id'):
                return next(boots)
            if args == ('get-state',):
                return 'device'
            if args == ('shell', 'getprop', 'sys.boot_completed'):
                return '1'
            if args == ('shell', 'am', 'get-started-user-state', '0'):
                return 'RUNNING_UNLOCKED'
            if 'instrument' in args:
                return 'OK (1 test)\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1'
            return ''
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'):
            runner.run_case(runner.REBOOT, runner.REBOOTED[0], 'Etc/UTC')
        self.assertIn(('reboot',), calls)
        self.assertFalse([call for call in calls if call[:3] == ('shell', 'pm', 'clear')
                          or call[:3] == ('shell', 'appops', 'reset')])
        restart = calls.index(('reboot',))
        new_boot = max(i for i, call in enumerate(calls) if call[-1:] == ('/proc/sys/kernel/random/boot_id',))
        barrier = calls.index(('shell', 'am', 'wait-for-broadcast-barrier'))
        start = next(i for i, call in enumerate(calls) if 'instrument' in call)
        self.assertLess(restart, new_boot)
        self.assertLess(new_boot, barrier)
        self.assertLess(barrier, start)

    def test_the_app_alarm_summary_names_only_types_and_receivers(self):
        dump = (
            '  RTC_WAKEUP #0: Alarm{1a type 0 origWhen 17 window 0 com.harshtandon.alarmmcp}\n'
            '    tag=*walarm*:com.harshtandon.alarmmcp/.ringing.AlarmReceiver\n'
            '    type=RTC_WAKEUP origWhen=2026-12-18 secret\n'
            '  RTC_WAKEUP #1: Alarm{2b type 0 origWhen 18 window 0 com.harshtandon.alarmmcp}\n'
            '    tag=*walarm*:com.harshtandon.alarmmcp/.ringing.AlarmReceiver\n'
            '  RTC #2: Alarm{3c type 1 origWhen 19 window 600000 com.harshtandon.alarmmcp}\n'
            '    tag=*alarm*:com.harshtandon.alarmmcp/.ringing.AlarmReceiver\n'
            '  RTC_WAKEUP #3: Alarm{4d type 0 origWhen 20 window 0 com.other}\n'
            '    tag=*walarm*:com.other/.Secret\n')
        self.assertEqual(runner.app_alarms(dump),
                         '2 RTC_WAKEUP *walarm*:com.harshtandon.alarmmcp/.ringing.AlarmReceiver; '
                         '1 RTC *alarm*:com.harshtandon.alarmmcp/.ringing.AlarmReceiver')
        self.assertEqual(runner.app_alarms(''), 'none')
        self.assertEqual(runner.stopped('  User 0: ceDataInode=1 installed=true hidden=false suspended=false'
                                        ' distractionFlags=0 stopped=true notLaunched=false enabled=0'), 'true')
        self.assertEqual(runner.stopped('nothing'), 'unknown')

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


    def test_the_alarm_sound_is_timed_from_the_audio_log(self):
        dump = (
            'playback activity as reported through PlayerBase:\n'
            '12-17 22:01:00:000 new player piid:7 uid/pid:10154/300 type:android.media.MediaPlayer'
            ' attr:AudioAttributes: usage=USAGE_ALARM content=CONTENT_TYPE_SONIFICATION session:1\n'
            '12-17 22:01:01:000 player piid:7 event:started port id:3\n'
            '12-17 22:01:30:000 player piid:7 event:released\n'
            '12-17 23:59:50:000 new player piid:9 uid/pid:10154/300 type:android.media.MediaPlayer'
            ' attr:AudioAttributes: usage=USAGE_ALARM content=CONTENT_TYPE_SONIFICATION session:2\n'
            '12-17 23:59:51:500 player piid:9 event:started port id:3\n'
            '12-17 23:59:51:600 new player piid:8 uid/pid:10077/41 type:android.media.MediaPlayer'
            ' attr:AudioAttributes: usage=USAGE_ALARM content=CONTENT_TYPE_SONIFICATION session:3\n'
            '12-17 23:59:52:000 player piid:8 event:started port id:3\n'
            '12-18 00:09:52:000 player piid:9 event:stopped port id:3\n'
            '12-18 00:09:52:100 player piid:9 event:released\n')
        # Only the newest of the app's alarm sounds, across midnight, ignoring other apps.
        self.assertEqual(runner.alarm_sound(dump, 10154), '600.5 s')
        # Some Android versions write u/pid as the current player list does.
        self.assertEqual(runner.alarm_sound(dump.replace('uid/pid', 'u/pid'), 10154), '600.5 s')
        # Without a match, the shape of the app's lines is shown, with letters only.
        self.assertEqual(runner.alarm_sound('12-17 piid:3 u:10999 usage=USAGE_ALARM (note!)', 10999),
                         'not found; 12-17 piid:3 u:10999 usage=USAGE_ALARM note')
        self.assertEqual(runner.alarm_sound(dump, 10999), 'not found')
        self.assertEqual(runner.alarm_sound(dump.replace('event:stopped', 'event:paused')
                                            .replace('event:released', 'event:idle'), 10154),
                         '600.5 s')
        self.assertEqual(runner.alarm_sound(dump.split('12-18 00:09')[0], 10154), 'still playing')
        # Newer Android versions put a dot before the milliseconds.
        dotted = dump.replace(':000 ', '.000 ').replace(':500 ', '.500 ').replace(':600 ', '.600 ').replace(':100 ', '.100 ')
        self.assertEqual(runner.alarm_sound(dotted, 10154), '600.5 s')
        year_end = dump.replace('12-17 23:59', '12-31 23:59').replace('12-18 00:09', '01-01 00:09')
        self.assertEqual(runner.alarm_sound(year_end, 10154), '600.5 s')

    def test_the_ten_minute_case_reports_how_long_the_alarm_sound_played(self):
        def adb(*args, timeout=30):
            if args[:2] == ('shell', 'pm') and args[2] == 'clear':
                return 'Success'
            if 'instrument' in args:
                return 'FAILURES!!! (secret)'
            if args[:3] == ('shell', 'cmd', 'package'):
                return ('package:com.harshtandon.alarmmcp.test uid:10155\n'
                        'package:com.harshtandon.alarmmcp uid:10154\n')
            if args == ('shell', 'dumpsys', 'audio'):
                return ('12-17 22:01:00:000 new player piid:7 uid/pid:10154/3 type:x'
                        ' attr:AudioAttributes: usage=USAGE_ALARM session:1\n'
                        '12-17 22:01:01:000 player piid:7 event:started\n'
                        '12-17 22:11:01:250 player piid:7 event:stopped\n')
            return ''
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), contextlib.redirect_stdout(output):
            with self.assertRaises(RuntimeError):
                runner.run_case('ringing.RingingTest', 'tenUnattendedMinutesStop', 'Etc/UTC')
        self.assertIn('Alarm sound played 600.2 s', output.getvalue())
        self.assertNotIn('secret', output.getvalue())
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), contextlib.redirect_stdout(output):
            with self.assertRaises(RuntimeError):
                runner.run_case('ringing.RingingTest', 'anotherCase', 'Etc/UTC')
        self.assertNotIn('Alarm sound', output.getvalue())

    def test_the_first_case_waits_until_the_new_phone_has_its_default_sounds(self):
        # A brand-new phone has no default alarm, ringtone or notification sound until its
        # media scan finishes, about two minutes after boot (#66).
        clock = Clock()
        def adb(*args, timeout=30):
            if args[:4] == ('shell', 'settings', 'get', 'system'):
                return SOUND if clock.now >= 100 else 'null'
            if args == ('get-state',):
                return 'device'
            if args == ('shell', 'am', 'get-started-user-state', '0'):
                return 'RUNNING_UNLOCKED'
            if args == ('shell', 'pm', 'path', 'android'):
                return 'package:/system/framework/framework-res.apk'
            if args == ('shell', 'cat', '/proc/loadavg'):
                return '0.50 0.90 1.10 1/600 4321'
            if args == ('shell', 'cat', '/proc/uptime'):
                return f'{clock.now + 60:.2f} 50.00'
            return ''
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep', clock.sleep), \
                patch.object(runner.time, 'monotonic', clock.monotonic), contextlib.redirect_stdout(output):
            runner.settle()
        self.assertGreaterEqual(clock.now, 100)
        self.assertIn('Ready: default sounds', output.getvalue())
        self.assertNotIn('Secret', output.getvalue())
        self.assertNotIn('content://', output.getvalue())

    def test_a_phone_that_never_settles_starts_the_tests_after_a_bounded_wait(self):
        clock = Clock()
        refused = runner.sp.CalledProcessError(255, 'adb')
        def adb(*args, timeout=30):
            if args[:4] == ('shell', 'settings', 'get', 'system'):
                return 'null'
            if args == ('shell', 'cat', '/proc/loadavg'):
                return '9.00 9.00 9.00 9/600 4321'
            raise refused
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep', clock.sleep), \
                patch.object(runner.time, 'monotonic', clock.monotonic), contextlib.redirect_stdout(output):
            runner.settle()
        self.assertIn('Not ready: default sounds after 300 s, starting anyway', output.getvalue())
        self.assertIn('Not ready: user unlocked', output.getvalue())
        self.assertIn('Not ready: package manager', output.getvalue())
        self.assertIn('Not ready: system load', output.getvalue())
        # Every wait has its own limit, so a stuck phone costs minutes, not the whole job.
        self.assertLess(clock.now, 15 * 60)

    def test_the_tests_start_only_after_the_installed_phone_has_settled(self):
        steps = []
        def adb(*args, timeout=30):
            steps.append(args[0])
            if args == ('shell', 'getprop', 'sys.boot_completed'):
                return '1'
            if args == ('emu', 'avd', 'name'):
                return 'alarm-ci\nOK'
            if args[0] == 'install':
                return 'Success'
            return ''
        with patch.dict(os.environ, GITHUB_ACTIONS='true', RUNNER_ENVIRONMENT='github-hosted'), \
                patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                patch.object(runner, 'settle', side_effect=lambda: steps.append('settle')), \
                patch.object(runner, 'exercise', side_effect=lambda cases, execute: steps.append('cases')):
            runner.main([('Other', 'case')])
        self.assertEqual(steps[-2:], ['settle', 'cases'])
        self.assertLess(max(i for i, step in enumerate(steps) if step == 'install'), steps.index('settle'))

    def test_a_full_run_splits_into_shards_that_run_every_case_exactly_once(self):
        full = runner.plan('full')
        shards = runner.shards(full, 5)
        self.assertEqual(len(shards), 5)
        self.assertTrue(all(shards))
        self.assertEqual(sorted(case for shard in shards for case in shard), sorted(full))
        self.assertEqual(len(full), len(set(full)))
        for shard in shards:
            # Each shard keeps the full run's order.
            self.assertEqual(shard, [case for case in full if case in shard])

    def test_cases_that_depend_on_each_other_run_next_to_each_other_on_one_phone(self):
        full = runner.plan('full')
        chains = [
            [case for case in full if case[0] in (runner.DELIVERY, runner.ASSISTANT)],
            [case for case in full if case[0] in (runner.BEFORE_REBOOT, runner.REBOOT)],
            [case for case in full if case[0] == 'LocalAlarmTest'],
        ]
        for count in (1, 2, 5, 9):
            for chain in chains:
                holders = [shard for shard in runner.shards(full, count) if chain[0] in shard]
                self.assertEqual(len(holders), 1)
                start = holders[0].index(chain[0])
                self.assertEqual(holders[0][start:start + len(chain)], chain)

    def test_the_ten_minute_case_gets_a_shard_of_its_own_and_the_rest_are_no_longer(self):
        full = runner.plan('full')
        ten = ('ringing.RingingTest', 'tenUnattendedMinutesStopTheGroupAndReportEachAlarmMissed')
        shards = runner.shards(full, runner.SHARDS)
        self.assertIn([ten], shards)
        # Measured in run 50311953253: the ten-minute case took 625 s.
        self.assertTrue(all(sum(map(runner.seconds, shard)) <= 625 for shard in shards))

    def test_the_restart_mid_ring_case_also_gets_a_shard_of_its_own(self):
        full = runner.plan('full')
        restart = ('devicetest.RestartWhileRingingTest',
                   'tenUnattendedMinutesCountFromTheFirstRingWhenTheAppRestartsMidRing')
        self.assertIn([restart], runner.shards(full, runner.SHARDS))

    def test_only_a_full_run_fans_out_to_several_phones(self):
        self.assertEqual(runner.matrix('full'), list(range(runner.SHARDS)))
        for suite in ('editor', 'class:DeliveryTest', 'class:' + runner.REBOOT):
            self.assertEqual(runner.matrix(suite), [0])
            self.assertEqual(runner.selected(suite, 0, 1), runner.plan(suite))

    def test_each_phone_runs_only_its_own_shard(self):
        full = runner.plan('full')
        ran = [runner.selected('full', index, runner.SHARDS) for index in range(runner.SHARDS)]
        self.assertEqual(ran, runner.shards(full, runner.SHARDS))
        # A job that disagrees with the plan about the number of phones must not run anything.
        for index, count in ((0, 1), (0, runner.SHARDS + 1), (runner.SHARDS, runner.SHARDS)):
            with self.assertRaises(ValueError):
                runner.selected('full', index, count)
        with self.assertRaises(ValueError):
            runner.selected('editor', 0, 2)

    def test_each_phone_keeps_a_report_with_one_line_per_case(self):
        def execute(name, method):
            if method == runner.LAST:
                raise RuntimeError('private')
        cases = [('Other', 'passes'), (runner.DELIVERY, runner.LAST), (runner.ASSISTANT, 'unreached'),
                 ('Other', 'alsoUnreached')]
        with tempfile.TemporaryDirectory() as tmp:
            with patch.dict(os.environ, GITHUB_STEP_SUMMARY='', RUNNER_TEMP=tmp), \
                    patch.object(runner, 'diagnostics'), patch.object(runner, 'adb', side_effect=['offline']), \
                    contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaisesRegex(RuntimeError, 'offline'):
                    runner.exercise(cases, execute)
            report = Path(tmp, 'report.tsv').read_text()
        self.assertEqual(report.splitlines(), [
            'result\ttest',
            'PASS\tOther#passes',
            'FAIL\tDeliveryTest#' + runner.LAST,
            'NOT RUN\t' + runner.ASSISTANT + '#unreached',
            'NOT RUN\tOther#alsoUnreached',
        ])
        self.assertNotIn('private', report)

    def test_the_combined_result_passes_only_when_every_planned_case_passed_once(self):
        full = runner.plan('full')
        def report(cases, result='PASS'):
            return 'result\ttest\n' + ''.join(f'{result}\t{n}#{m}\n' for n, m in cases)
        shards = runner.shards(full, runner.SHARDS)
        reports = [report(shard) for shard in shards]
        combined = runner.verify('full', reports)
        self.assertEqual(combined.splitlines()[0], 'result\ttest')
        self.assertEqual(len(combined.splitlines()), len(full) + 1)
        failed = report(shards[0][:1], 'FAIL') + report(shards[0][1:]).split('\n', 1)[1]
        broken = {
            'missing': reports[1:],
            'twice': reports + [report(shards[0][:1])],
            'failed': [failed] + reports[1:],
            'blocked': [report(shards[0], 'BLOCKED')] + reports[1:],
            'not run': [report(shards[0], 'NOT RUN')] + reports[1:],
            'unplanned': reports + [report([('Other', 'unplanned')])],
            'empty': [],
        }
        for problem, texts in broken.items():
            with self.assertRaises(ValueError, msg=problem):
                runner.verify('full', texts)

    def test_a_full_run_writes_its_shard_plan_to_the_run_summary(self):
        script = Path(__file__).with_name('android-tests.py')
        with tempfile.TemporaryDirectory() as tmp:
            summary = Path(tmp, 'summary.md')
            env = {key: value for key, value in os.environ.items() if key != 'GITHUB_ACTIONS'}
            env.update(PR_TITLE='X [emulator-full]', GITHUB_STEP_SUMMARY=str(summary))
            done = runner.sp.run([sys.executable, '-I', str(script), 'matrix'], env=env, text=True,
                                 capture_output=True, cwd=script.parent.parent)
            self.assertEqual(done.returncode, 0, done.stderr)
            lines = [line for line in summary.read_text().splitlines() if line.startswith('- Shard ')]
        planned = runner.shards(runner.plan('full'), runner.SHARDS)
        self.assertEqual(len(lines), runner.SHARDS)
        for index, (line, cases) in enumerate(zip(lines, planned)):
            self.assertIn(f'Shard {index + 1}: {len(cases)} cases, about '
                          f'{sum(map(runner.seconds, cases)) // 60} min', line)
            for name in dict.fromkeys(name.rsplit('.', 1)[-1] for name, _ in cases):
                self.assertIn(name, line)

    def test_the_workflow_reads_the_matrix_and_each_shard_from_the_command_line(self):
        script = Path(__file__).with_name('android-tests.py')
        def run(mode, title, **shard):
            env = {key: value for key, value in os.environ.items()
                   if key not in ('SHARD_INDEX', 'SHARD_COUNT', 'GITHUB_ACTIONS')}
            env.update(PR_TITLE=title, **shard)
            return runner.sp.run([sys.executable, '-I', str(script), mode], env=env, text=True,
                                 capture_output=True, cwd=script.parent.parent)
        self.assertEqual(json.loads(run('matrix', 'X [emulator-full]').stdout), list(range(runner.SHARDS)))
        self.assertEqual(json.loads(run('matrix', 'X [emulator-editor]').stdout), [0])
        listed = run('select', 'X [emulator-full]', SHARD_INDEX='2', SHARD_COUNT=str(runner.SHARDS))
        self.assertEqual(listed.stdout.splitlines(),
                         [n + '#' + m for n, m in runner.shards(runner.plan('full'), runner.SHARDS)[2]])
        # A full run on one phone without its shard would silently skip most cases.
        self.assertNotEqual(run('selected', 'X [emulator-full]').returncode, 0)
        with tempfile.TemporaryDirectory() as tmp:
            for index, shard in enumerate(runner.shards(runner.plan('full'), runner.SHARDS)):
                Path(tmp, f'android-report-{index}').mkdir()
                Path(tmp, f'android-report-{index}', 'report.tsv').write_text(
                    'result\ttest\n' + ''.join(f'PASS\t{n}#{m}\n' for n, m in shard))
            verified = run('verify', 'X [emulator-full]', REPORTS=tmp)
            self.assertEqual(verified.returncode, 0, verified.stderr)
            self.assertIn(f'{len(runner.plan("full"))}/{len(runner.plan("full"))} passed on '
                          f'{runner.SHARDS} phones', verified.stdout)
            Path(tmp, 'android-report-0', 'report.tsv').unlink()
            self.assertNotEqual(run('verify', 'X [emulator-full]', REPORTS=tmp).returncode, 0)

    def test_the_workflow_runs_every_shard_at_once_and_fails_if_any_shard_fails(self):
        workflow = Path(__file__).parent.parent.joinpath('.github/workflows/android-emulator.yml').read_text()
        jobs = workflow.split('\njobs:\n', 1)[1]
        job = {name: body for name, body in re.findall(r'^  ([\w-]+):\n((?:    .*\n|\n)*)', jobs, re.M)}
        self.assertEqual(set(job), {'plan', 'instrument', 'result', 'gradle-cache'})
        self.assertIn('android-tests.py matrix', job['plan'])
        self.assertIn('fromJSON(needs.plan.outputs.shards)', job['instrument'])
        self.assertIn('fail-fast: false', job['instrument'])
        self.assertIn('SHARD_INDEX: ${{ matrix.shard }}', job['instrument'])
        self.assertIn('SHARD_COUNT: ${{ strategy.job-total }}', job['instrument'])
        # A per-job concurrency group would make the shards wait for each other.
        self.assertNotIn('concurrency:', job['instrument'])
        self.assertIn('\nconcurrency:\n', workflow.split('\njobs:\n', 1)[0])
        self.assertIn('name: android-report-${{ matrix.shard }}', job['instrument'])
        self.assertIn('name: android-diagnostics-${{ matrix.shard }}', job['instrument'])
        self.assertIn('needs: [plan, instrument]', job['result'])
        self.assertIn('always()', job['result'])
        self.assertIn('android-tests.py verify', job['result'])
        self.assertIn('${{ needs.instrument.result }}', job['result'])
        self.assertIn("!= 'success'", job['result'])

    def test_pushes_to_integration_only_seed_the_gradle_cache_that_pull_requests_read(self):
        workflow = Path(__file__).parent.parent.joinpath('.github/workflows/android-emulator.yml').read_text()
        trigger, jobs = workflow.split('\njobs:\n', 1)
        # Caches saved by a pull request stay with it; one saved on the base branch reaches them all.
        self.assertRegex(trigger, r'\n  push:\n    branches: \[integration/agent-alarm\]\n')
        job = {name: body for name, body in re.findall(r'^  ([\w-]+):\n((?:    .*\n|\n)*)', jobs, re.M)}
        self.assertIn("if: github.event_name == 'push'", job['gradle-cache'])
        self.assertIn('cache: gradle', job['gradle-cache'])
        self.assertIn(':app:assembleDebugAndroidTest', job['gradle-cache'])
        # The emulator jobs run only for a marked pull request, never for a push.
        self.assertIn("github.event_name == 'pull_request'", job['plan'])


    def fake_phone(self, focus=(), anrs=(), results=('OK',), xml=''):
        """A phone whose window in front, ANR log and instrumentation results follow the lists given."""
        calls = []
        focus, anrs, results = list(focus), list(anrs), list(results)
        def adb(*args, timeout=30):
            calls.append(args)
            if args == ('shell', 'dumpsys', 'window', 'displays'):
                title = focus.pop(0) if focus else None
                return f'  mCurrentFocus=Window{{4f2a u0 {title}}}\n' if title else ''
            if args[:4] == ('logcat', '-d', '-b', 'events'):
                return anrs.pop(0) if anrs else ''
            if args[:3] == ('shell', 'uiautomator', 'dump'):
                return 'UI hierchary dumped to: /sdcard/anr-dialog.xml'
            if args[:2] == ('shell', 'cat') and args[2].endswith('.xml'):
                return xml
            if args[:3] == ('shell', 'pm', 'clear'):
                return 'Success'
            if 'instrument' in args:
                if results.pop(0) == 'OK':
                    return 'OK (1 test)\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1'
                return 'FAILURES!!!\nINSTRUMENTATION_CODE: -1'
            return ''
        return adb, calls

    ANR = ('12-20 10:24:51.000   633  2072 I am_anr  : [0,1308,{},-1597325755,Input dispatching '
           'timed out (secret window)]')
    WAIT = ('<node index="1" text="Wait" resource-id="android:id/aerr_wait" class="android.widget.Button" '
            'package="android" bounds="[100,900][980,1040]" /><node index="0" text="Close app" '
            'resource-id="android:id/aerr_close" class="android.widget.Button" package="android" '
            'bounds="[100,760][980,900]" />')

    def test_the_emulator_gets_all_four_of_the_runners_cores(self):
        # Two cores and 3 GB left Google's apps, System UI and system unresponsive under screen tests.
        workflow = Path(__file__).parent.parent.joinpath('.github/workflows/android-emulator.yml').read_text()
        self.assertIn('-cores 4 -memory 4096', workflow)

    def test_another_apps_isnt_responding_dialog_is_answered_wait_before_a_case(self):
        adb, calls = self.fake_phone(
            focus=['Application Not Responding: com.android.systemui', 'Agent Alarm'], xml=self.WAIT)
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                contextlib.redirect_stdout(output):
            runner.run_case('settings.SettingsTest', 'aCase', 'Etc/UTC')
        tap = calls.index(('shell', 'input', 'tap', '540', '970'))
        start = next(i for i, call in enumerate(calls) if 'instrument' in call)
        self.assertLess(tap, start)
        self.assertIn('com.android.systemui is not responding; answering Wait', output.getvalue())
        # Close app on the system process would restart the whole phone.
        self.assertNotIn(('shell', 'input', 'tap', '540', '830'), calls)

    def test_this_apps_own_isnt_responding_dialog_is_left_for_its_test_to_fail_on(self):
        adb, calls = self.fake_phone(
            focus=['Application Not Responding: com.harshtandon.alarmmcp'], xml=self.WAIT)
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'):
            runner.run_case('settings.SettingsTest', 'aCase', 'Etc/UTC')
        self.assertFalse([call for call in calls if call[:3] == ('shell', 'input', 'tap')])

    def test_a_case_that_fails_while_another_app_stops_responding_runs_once_more_and_says_why(self):
        adb, calls = self.fake_phone(
            anrs=['', self.ANR.format('com.android.systemui')], results=['FAIL', 'OK'])
        output = io.StringIO()
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                contextlib.redirect_stdout(output):
            runner.run_case('settings.SettingsTest', 'aCase', 'Etc/UTC')
        self.assertEqual(len([call for call in calls if 'instrument' in call]), 2)
        self.assertIn('settings.SettingsTest#aCase failed while com.android.systemui stopped responding; '
                      'running it once more', output.getvalue())
        self.assertNotIn('secret', output.getvalue())

    def test_a_case_runs_only_once_when_nothing_else_or_only_this_app_stopped_responding(self):
        for anrs in (['', ''], ['', self.ANR.format('com.harshtandon.alarmmcp')],
                     [self.ANR.format('com.android.systemui')] * 2):
            adb, calls = self.fake_phone(anrs=anrs, results=['FAIL', 'OK'])
            with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                    contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaisesRegex(RuntimeError, 'Failed or skipped'):
                    runner.run_case('settings.SettingsTest', 'aCase', 'Etc/UTC')
            self.assertEqual(len([call for call in calls if 'instrument' in call]), 1, anrs)

    def test_a_case_run_once_more_still_fails_if_it_fails_again(self):
        adb, calls = self.fake_phone(
            anrs=['', self.ANR.format('com.android.systemui')], results=['FAIL', 'FAIL'])
        with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError, 'Failed or skipped'):
                runner.run_case('settings.SettingsTest', 'aCase', 'Etc/UTC')
        self.assertEqual(len([call for call in calls if 'instrument' in call]), 2)

    def test_cases_that_build_on_the_case_before_are_never_run_again(self):
        for name, method in ((runner.DELIVERY, 'aCase'), (runner.ASSISTANT, 'aCase'),
                             (runner.BEFORE_REBOOT, runner.REBOOTED[1])):
            adb, calls = self.fake_phone(
                anrs=['', self.ANR.format('com.android.systemui')], results=['FAIL', 'OK'])
            with patch.object(runner, 'adb', side_effect=adb), patch.object(runner.time, 'sleep'), \
                    contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaisesRegex(RuntimeError, 'Failed or skipped'):
                    runner.run_case(name, method, 'Etc/UTC')
            self.assertEqual(len([call for call in calls if 'instrument' in call]), 1, name)

if __name__ == '__main__':
    unittest.main()
