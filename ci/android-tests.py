"""Run each instrumentation method on a disposable GitHub runner. No live services."""
from datetime import datetime
from pathlib import Path
import json
import os
import re
import subprocess as sp
import sys
import tempfile
import time

PKG = 'com.harshtandon.alarmmcp'
ASSISTANT = 'devicetest.AssistantAlarmAccessTest'
DELIVERY = 'DeliveryTest'
LAST = 'aWakeUpSchedulesOneAlarmAndConfirmsItToClaude'
RESTARTS = {
    'afterLostAllowAndRestartClaudeCanSetAnAlarm': 'lostAllowReplyPreservesOnlyTheOwnersDecision',
    'afterRestartARetryRepeatsTheConfirmationWithoutANewAlarm': 'anAlarmIsRemovedAfterItsConfirmationIsLost',
}
# The check after a phone restart runs from the separate test app. Instrumenting Agent Alarm itself
# would stop it, and Android drops a stopped app's alarms, hiding what the restart did.
BEFORE_REBOOT = 'RestartTest'
REBOOT = 'devicetest.RestartRecoveryTest'
REBOOTED = ('afterARestartOnlyFutureRingsReturnAndMissedAlarmsOnlyNotify',
            'beforeARestartAlarmsAreSetSnoozedDisabledAndDueSoon')


def selection(title):
    markers = re.findall(r'\[emulator-([^\]]*)\]', title)
    if len(markers) != 1 or title.count('[emulator-') != 1:
        raise ValueError('Expected one emulator marker')
    suite = markers[0]
    if suite not in ('full', 'editor') and not re.fullmatch(r'class:[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*', suite):
        raise ValueError('Invalid emulator marker')
    return suite


def plan(suite):
    groups = {}
    for folder in ('app/src/androidTest', 'devicetest/src/main'):
        for file in sorted(Path('android', folder).rglob('*.kt')):
            source = file.read_text()
            methods = re.findall(r'@Test\s+fun (\w+)\(', source)
            if len(methods) != len(re.findall(r'@Test\b', source)):
                raise ValueError(f'Update discovery for {file}')
            if not methods:
                continue
            package = re.search(r'^package ([\w.]+)', source, re.M)[1]
            name = (package + '.' + file.stem).removeprefix(PKG + '.')
            if name in groups or len(set(methods)) != len(methods):
                raise ValueError(f'Duplicate tests in {file}')
            groups[name] = methods
    if suite == 'editor':
        return [('CreateAndEditAlarmTest', m) for m in groups['CreateAndEditAlarmTest']]
    if suite.startswith('class:'):
        name = suite.removeprefix('class:')
        if name not in groups:
            raise ValueError('Unknown test class')
        if name == ASSISTANT:
            return [(DELIVERY, LAST)] + [(name, m) for m in groups[name]]
        if name == REBOOT:
            return [(BEFORE_REBOOT, REBOOTED[1]), (name, REBOOTED[0])]
    # Restart tests reuse the previous operation. The external permission test
    # needs the alarm created in the final delivery case, with the driver offline.
    delivery = groups[DELIVERY]
    for second, first in RESTARTS.items():
        delivery.remove(second)
        delivery.insert(delivery.index(first) + 1, second)
    delivery.remove(LAST)
    delivery.append(LAST)
    preferred = [
        'alarm.ControlTest', 'ControlAlarmsTest', 'pairing.ApprovalTest',
        'pairing.PairingScreenTest', 'ConnectAssistantTest', 'alarm.AlarmDeliveryTest',
        'alarm.StoredAlarmsTest', 'alarm.SnoozeTest', 'alarm.EditTest', 'alarm.RecoveryTest', DELIVERY, ASSISTANT,
        'devicetest.ExactAlarmAccessTest', 'devicetest.PermissionGuidanceTest',
        'ringing.RingingTest', 'LocalAlarmTest', 'CreateAndEditAlarmTest', BEFORE_REBOOT, REBOOT,
    ]
    order = [name for name in preferred if name in groups] + sorted(groups.keys() - set(preferred))
    local = groups['LocalAlarmTest']
    local.sort()
    local.insert(0, local.pop(local.index('anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart')))
    if suite.startswith('class:'):
        order = [suite.removeprefix('class:')]
    return [(name, method) for name in order for method in groups[name]]


# Seconds per case on the hosted emulator, from the full run 50311953253 (157 cases, 2 cores).
# Only used to balance shards, so a stale figure makes shards uneven, never wrong.
SECONDS = {
    'ConnectAssistantTest': 9, 'ControlAlarmsTest': 18, 'CreateAndEditAlarmTest': 16,
    'DeliveryTest': 18, 'LocalAlarmTest': 40, 'RecentAlarmsTest': 16, 'RestartTest': 24,
    'devicetest.AssistantAlarmAccessTest': 14, 'devicetest.ExactAlarmAccessTest': 22,
    'devicetest.PermissionGuidanceTest': 22, 'devicetest.RestartRecoveryTest': 116,
    'pairing.ApprovalTest': 7, 'pairing.PairingScreenTest': 9, 'ringing.RingingTest': 28,
    # From #104's single-class run 50599089051: passing cases took 4 to 6 s.
    'access.AlarmVolumeWarningTest': 5,
}
SLOW = {
    'tenUnattendedMinutesStopTheGroupAndReportEachAlarmMissed': 625,
    # Rings for ten real minutes too, with a restart in the middle (#119). Not yet measured.
    'tenUnattendedMinutesCountFromTheFirstRingWhenTheAppRestartsMidRing': 625,
}
UNMEASURED = 15
# Seven phones: each ten-minute case runs alone and the other shards finish before them. Five stopped
# being enough once #25's checks brought the estimate past four shards of ten minutes, and #119
# added a second ten-minute case.
SHARDS = 7


def seconds(case):
    name, method = case
    return SLOW.get(method) or SECONDS.get(name, 1 if name.startswith('alarm.') else UNMEASURED)


def together(case):
    """Cases that must run on one phone, in the full run's order, share a key.

    The delivery cases share one local Worker and the restart pairs reuse the previous case's
    state, and the assistant check needs the alarm from the last delivery case. The restart
    check needs its setup case. Other classes stay whole, as their cases have always run in
    order, except the ten-minute case, which is long enough to balance on its own.
    """
    name, method = case
    if name in (DELIVERY, ASSISTANT):
        return DELIVERY
    if name in (BEFORE_REBOOT, REBOOT):
        return REBOOT
    if method in SLOW:
        return case
    return name


def shards(cases, count):
    """Splits a plan into `count` shards of similar length; every case lands in exactly one."""
    groups = {}
    for case in cases:
        groups.setdefault(together(case), []).append(case)
    totals = [0] * count
    members = [set() for _ in range(count)]
    # Longest group first, each to the shard that is shortest so far.
    for group in sorted(groups.values(), key=lambda g: -sum(map(seconds, g))):
        shortest = totals.index(min(totals))
        totals[shortest] += sum(map(seconds, group))
        members[shortest].update(group)
    return [[case for case in cases if case in shard] for shard in members]



def matrix(suite):
    """The shard numbers for the workflow's matrix: several phones for a full run only."""
    return list(range(SHARDS)) if suite == 'full' else [0]


def selected(suite, index, count):
    """The cases one phone runs. The job's shard count must match the plan's."""
    if count != len(matrix(suite)) or not 0 <= index < count:
        raise ValueError('Shard does not match the plan')
    cases = plan(suite)
    return shards(cases, count)[index] if count > 1 else cases



def verify(suite, reports):
    """Combines the phones' reports and fails unless each planned case passed exactly once."""
    planned = [name + '#' + method for name, method in plan(suite)]
    rows = [line.split('\t') for text in reports for line in text.splitlines()[1:] if line]
    seen = [test for _, test in rows]
    problems = [f'{len(set(planned) - set(seen))} planned cases have no result',
                f'{len(seen) - len(set(seen))} cases reported more than once',
                f'{len(set(seen) - set(planned))} cases were not planned',
                f'{sum(result != "PASS" for result, _ in rows)} cases did not pass']
    problems = [p for p in problems if not p.startswith('0 ')]
    if problems or not planned:
        raise ValueError('; '.join(problems) or 'Nothing planned')
    order = {test: index for index, test in enumerate(planned)}
    return 'result\ttest\n' + ''.join(f'{r}\t{t}\n' for r, t in sorted(rows, key=lambda row: order[row[1]]))


def adb(*args, timeout=30):
    return sp.check_output(['adb', '-s', 'emulator-5554', *args], text=True,
                           timeout=timeout, errors='replace').strip()


# This app and its two test packages. Any other process that stops responding is the phone's.
OURS = (PKG, PKG + '.test', PKG + '.devicetest')
ANR_DIALOG = 'Application Not Responding: '
# These cases build on the case before them, so running one again would test something else.
NEVER_AGAIN = (DELIVERY, ASSISTANT, BEFORE_REBOOT, REBOOT)


def anr_events():
    """Android's event-log lines for processes that stopped responding, since the phone started."""
    try:
        log = adb('logcat', '-d', '-b', 'events', '-s', 'am_anr', timeout=15)
    except sp.SubprocessError:
        return set()
    return {line for line in log.splitlines() if 'am_anr' in line}


def anr_process(event):
    # Only the process name, never the reason, which can name a window.
    found = re.search(r'am_anr\s*:\s*\[\d+,\d+,([\w.:]{1,100}),', event)
    return found and found[1]


def foreign(process):
    return bool(process) and process.split(':')[0] not in OURS


def answer_anr_dialogs(key):
    """Answers Wait when another app's "isn't responding" dialog is in front.

    On the hosted emulator Google Play services, the launcher, System UI and even system have
    stopped responding under load. hide_error_dialogs did not keep those dialogs away, and one left
    in front failed every later case that pressed Back or opened another app. Wait leaves the
    process running; Close app on system would restart the phone. This app's own dialog is left
    in front so that its test fails.
    """
    for _ in range(3):
        try:
            title = focus(adb('shell', 'dumpsys', 'window', 'displays', timeout=10))
        except sp.SubprocessError:
            return
        if not title.startswith(ANR_DIALOG) or not foreign(title[len(ANR_DIALOG):]):
            return
        print(f'Before {key}: {title[len(ANR_DIALOG):]} is not responding; answering Wait')
        try:
            adb('shell', 'uiautomator', 'dump', '/sdcard/anr-dialog.xml', timeout=30)
            dump = adb('shell', 'cat', '/sdcard/anr-dialog.xml')
        except sp.SubprocessError:
            dump = ''
        wait = re.search(r'resource-id="android:id/aerr_wait"[^>]*?'
                         r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', dump)
        if wait:
            left, top, right, bottom = map(int, wait.groups())
            adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(2)


def run_case(name, method, zone):
    """Runs one case, and once more if it failed while another process stopped responding.

    Only a case that starts from a cleared app runs again, and the reason is logged. A case that
    fails twice, or fails with nothing else stuck, fails.
    """
    before = anr_events()
    try:
        return attempt_case(name, method, zone)
    except (RuntimeError, sp.SubprocessError):
        stuck = sorted({p for p in map(anr_process, anr_events() - before) if foreign(p)})
        if not stuck or name in NEVER_AGAIN:
            raise
    reason = (f'{name}#{method} failed while {", ".join(stuck)} stopped responding; '
              'running it once more')
    print(reason)
    if os.getenv('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as out:
            print(f'- {reason}', file=out)
    return attempt_case(name, method, zone)


def attempt_case(name, method, zone):
    device = name.startswith('devicetest.')
    runner = PKG + ('.devicetest' if device else '.test')
    if name == DELIVERY and method in RESTARTS:
        adb('shell', 'am', 'force-stop', PKG)
    elif name == REBOOT:
        restart()
    elif name != ASSISTANT:
        if adb('shell', 'pm', 'clear', PKG) != 'Success':
            raise RuntimeError('App reset failed')
        adb('shell', 'appops', 'reset', PKG)
    adb('shell', 'settings', 'delete', 'system', 'time_12_24')
    adb('shell', 'cmd', 'alarm', 'set-timezone', zone)
    if name == 'LocalAlarmTest':
        adb('shell', 'appops', 'set', PKG, 'USE_FULL_SCREEN_INTENT', 'allow')
    if name == 'devicetest.PermissionGuidanceTest' or method.startswith(('theFirstSave', 'withoutNotifications')):
        perm = 'android.permission.POST_NOTIFICATIONS'
        adb('shell', 'pm', 'revoke', PKG, perm)
        adb('shell', 'pm', 'clear-permission-flags', PKG, perm, 'user-set', 'user-fixed')
    # Right after boot, and after each reset above, Android still has broadcasts queued. A test
    # that waits for the app to react to a broadcast would otherwise wait behind them.
    adb('shell', 'am', 'wait-for-broadcast-barrier', timeout=180)
    if name == REBOOT:
        print('App alarms after restart: ' + app_alarms(adb('shell', 'dumpsys', 'alarm')))
    answer_anr_dialogs(f'{name}#{method}')
    options = []
    if name == DELIVERY:
        options = ['-e', 'localWorker', 'true']
    if name == ASSISTANT:
        options = ['-e', 'assistantAlarm', 'true']
    key = f'{name}#{method}'
    unattended = method.startswith('tenUnattended')
    try:
        output = adb('shell', 'am', 'instrument', '-w', '-r', *options, '-e', 'class',
                     PKG + '.' + key, runner + '/androidx.test.runner.AndroidJUnitRunner',
                     timeout=780 if unattended or name == REBOOT else 240)
    finally:
        if unattended:
            # Android's own record of the sound, so the ten minutes need not be read from the test.
            print('Alarm sound played ' + alarm_sound_now())
    if not all(marker in output for marker in (
            'OK (1 test)', 'INSTRUMENTATION_STATUS_CODE: 0', 'INSTRUMENTATION_CODE: -1')):
        print(filtered(output))
        raise RuntimeError('Failed or skipped ' + key)


def restart():
    """Restarts the phone and waits until a person could use it again."""
    boot = Path('/proc/sys/kernel/random/boot_id')
    before = adb('shell', 'cat', str(boot))
    # Android tells only apps that are not stopped that it has started. Ending a test can stop the
    # app, which a person's app never is, so open it once as a person would have.
    print('App stopped before restart: ' + stopped(adb('shell', 'dumpsys', 'package', PKG)))
    adb('shell', 'am', 'start', '-W', '-n', PKG + '/.MainActivity', timeout=60)
    adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
    adb('reboot', timeout=60)
    for _ in range(150):
        time.sleep(2)
        try:
            if booted() and adb('shell', 'cat', str(boot)) != before and usable():
                break
        except sp.SubprocessError:
            continue
    else:
        raise RuntimeError('Restart timed out')
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    adb('shell', 'wm', 'dismiss-keyguard')


def stopped(dump):
    found = re.search(r'\bstopped=(true|false)\b', dump)
    return found[1] if found else 'unknown'


def app_alarms(dump):
    """How many of the app's alarms Android holds, by type and receiver, and nothing else."""
    lines = dump.splitlines()
    counts = {}
    for index, line in enumerate(lines):
        found = re.match(rf'\s*(RTC_WAKEUP|RTC|ELAPSED_WAKEUP|ELAPSED) #\d+: Alarm\{{.* {re.escape(PKG)}\}}', line)
        if not found:
            continue
        tag = next((l.split('tag=', 1)[1].strip() for l in lines[index + 1:index + 4] if 'tag=' in l), '?')
        key = found[1] + ' ' + re.sub(r'[^\w.*:/$]', '?', tag)[:120]
        counts[key] = counts.get(key, 0) + 1
    return '; '.join(f'{n} {key}' for key, n in counts.items()) or 'none'


def alarm_sound_now():
    try:
        uid = re.search(rf'^package:{re.escape(PKG)} uid:(\d+)$', adb('shell', 'cmd', 'package', 'list', 'packages', '-U', PKG), re.M)
        return alarm_sound(adb('shell', 'dumpsys', 'audio'), int(uid.group(1))) if uid else 'app not listed'
    except (OSError, sp.SubprocessError):
        return 'unavailable'


def alarm_sound(dump, uid):
    """How long the app's newest alarm sound played, from the audio service's event log."""
    stamp = r'(\d\d-\d\d \d\d:\d\d:\d\d[:.]\d{3})'
    players = re.findall(stamp + rf' new player piid:(\d+) u(?:id)?/pid:{uid}/\d+ .*usage=USAGE_ALARM', dump)
    if not players:
        # Show the shape of the app's audio lines so the pattern can be corrected.
        shapes = [' '.join(re.sub(r'[^A-Za-z0-9 :/._=-]', '', line).split())[:200]
                  for line in dump.splitlines() if 'piid' in line and str(uid) in line]
        return '; '.join(['not found'] + shapes[-3:])
    piid = players[-1][1]
    events = re.findall(stamp + rf' player piid:{piid} event:(\w+)', dump)

    def moment(text, year=2000):
        # The log has no year. 2000 allows February 29.
        return datetime.strptime(f'{year}-{text[:14]}.{text[15:]}', '%Y-%m-%d %H:%M:%S.%f')

    start = next((moment(at) for at, event in events if event == 'started'), None)
    if start is None:
        return 'not started'
    # A sound that plays into a new year ends in January of the year after.
    ends = [moment(at) if moment(at) >= start else moment(at, 2001)
            for at, event in events if event in ('paused', 'stopped', 'released', 'idle')]
    if not ends:
        return 'still playing'
    return f'{(min(ends) - start).total_seconds():.1f} s'


def filtered(raw):
    # Keep only source coordinates and known failure categories, never messages.
    frames = re.findall(r'\(([A-Za-z_]\w{0,80}\.(?:kt|java):\d{1,6})\)', raw)
    categories = ['AssertionError', 'SecurityException', 'TimeoutException', 'FATAL EXCEPTION',
                  'ANR in', 'OutOfMemoryError', 'PANIC', 'KVM', 'Segmentation fault',
                  'FATAL', 'ERROR |', 'requires hardware acceleration', 'Permission denied',
                  'No such file', 'Could not', 'qemu']
    # A process name says which app stopped responding without saying anything about the test.
    anr = [f'ANR process {name}' for name in dict.fromkeys(re.findall(r'ANR in ([\w.:]{1,100})', raw))]
    return '\n'.join([c for c in categories if c in raw] + anr[:5] + list(dict.fromkeys(frames))[:60])


def focus(dump):
    # Window titles are app names or system dialog titles. Unusual characters become "?".
    found = re.search(r'mCurrentFocus=(?:Window\{\w+ u\d+ ([^}]{0,200})\}|(null))', dump)
    if not found:
        return 'absent'
    if found[2]:
        return 'none'
    return re.sub(r'[^\w .:/$-]', '?', found[1])[:120]


def keyboard(dump):
    # A keyboard left open can sit over a system dialog that a test needs to tap.
    found = re.search(r'mInputShown=(true|false)', dump)
    return {'true': 'shown', 'false': 'hidden'}.get(found and found[1], 'unknown')


def diagnostics():
    directory = Path(os.environ['RUNNER_TEMP'])
    log = directory / 'emulator.log'
    lines = []
    if log.exists():
        lines.append('Emulator ' + filtered(log.read_text(errors='replace')))
    try:
        lines.append('Logcat ' + filtered(adb('logcat', '-d', '-t', '500', timeout=10)))
    except (OSError, sp.SubprocessError):
        lines.append('Logcat unavailable')
    try:
        lines.append('Focus ' + focus(adb('shell', 'dumpsys', 'window', 'displays', timeout=10)))
    except (OSError, sp.SubprocessError):
        lines.append('Focus unavailable')
    try:
        lines.append('Keyboard ' + keyboard(adb('shell', 'dumpsys', 'input_method', timeout=10)))
    except (OSError, sp.SubprocessError):
        lines.append('Keyboard unavailable')
    with (directory / 'filtered-android.txt').open('a') as out:
        print(*lines, sep='\n', file=out)
    # Artifacts may be unreadable to the reviewer, so the filtered lines also go to the job log.
    print(*lines, sep='\n')


def exercise(cases, execute):
    passed = set()
    failures = []
    results = {}
    try:
        for index, (name, method) in enumerate(cases, 1):
            key = name + '#' + method
            print(f'[{index}/{len(cases)}] {key}')
            prerequisite = ((DELIVERY, LAST) if name == ASSISTANT
                            else (DELIVERY, RESTARTS[method]) if name == DELIVERY and method in RESTARTS
                            else (BEFORE_REBOOT, REBOOTED[1]) if name == REBOOT else None)
            if prerequisite and prerequisite not in passed:
                results[key] = 'BLOCKED'
                failures.append('BLOCKED ' + key)
                print(failures[-1])
                continue
            try:
                execute(name, method)
            except (RuntimeError, sp.SubprocessError) as error:
                results[key] = 'FAIL'
                failures.append('FAIL ' + key + ' ' + type(error).__name__)
                print(failures[-1])
                diagnostics()
                if not usable():
                    raise RuntimeError('Device offline or locked') from None
                continue
            passed.add((name, method))
            results[key] = 'PASS'
            print('PASS', key)
    finally:
        report = f'{len(passed)}/{len(cases)} passed\n' + '\n'.join(failures)
        print(report)
        if os.getenv('RUNNER_TEMP'):
            # One line per planned case, so the shards' reports can be checked against the plan.
            with Path(os.environ['RUNNER_TEMP'], 'report.tsv').open('w') as out:
                print('result\ttest', file=out)
                for name, method in cases:
                    key = name + '#' + method
                    print(results.get(key, 'NOT RUN') + '\t' + key, file=out)
        if os.getenv('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as out:
                print('\n```\n' + report + '\n```', file=out)
    if failures or not cases:
        raise RuntimeError('Incomplete instrumentation suite')


def usable():
    # API 36 has no `cmd user is-user-unlocked`, so ask the activity manager and fall back to
    # the property Android sets once the first user's encrypted storage is unlocked.
    try:
        if adb('get-state') != 'device':
            return False
    except sp.SubprocessError:
        return False
    try:
        if 'RUNNING_UNLOCKED' in adb('shell', 'am', 'get-started-user-state', '0'):
            return True
    except sp.CalledProcessError:
        pass
    try:
        return adb('shell', 'getprop', 'sys.user.0.ce_available') == 'true'
    except sp.CalledProcessError:
        return False


def booted():
    # Right after adb first sees the emulator its shell can still refuse commands.
    try:
        return adb('shell', 'getprop', 'sys.boot_completed') == '1'
    except sp.CalledProcessError:
        return False


SOUNDS = ('alarm_alert', 'ringtone', 'notification_sound')
LOAD_LIMIT = 3.0
SETTLE = 30


def wait_until(what, check, limit, step=2):
    """Waits up to `limit` seconds for `check`, says how long it took, and never fails the run."""
    start = time.monotonic()
    while True:
        try:
            ready = check()
        except (sp.SubprocessError, ValueError, IndexError):
            ready = False
        waited = time.monotonic() - start
        if ready:
            print(f'Ready: {what} after {waited:.0f} s')
            return True
        if waited >= limit:
            print(f'Not ready: {what} after {waited:.0f} s, starting anyway')
            return False
        time.sleep(step)


def sounds_set():
    # Only whether each is set: the values name the phone's sound files.
    return all(adb('shell', 'settings', 'get', 'system', key) not in ('', 'null') for key in SOUNDS)


def load():
    # The one-minute load average of the emulator's cores.
    return float(adb('shell', 'cat', '/proc/loadavg').split()[0])


def settle():
    """Waits until a newly created phone has finished its first-boot work (#69).

    The first case of a class kept timing out on a fresh emulator while later cases passed.
    Each wait has its own limit and is logged, and a phone that never settles still runs the
    tests, so a slow start shows up in the log rather than as a lost run.
    """
    wait_until('user unlocked', usable, 120)
    wait_until('package manager', lambda: adb('shell', 'pm', 'path', 'android').startswith('package:'), 120)
    # The media scan sets the default sounds a minute or two after the first boot (#66).
    wait_until('default sounds', sounds_set, 300)
    # First-boot work such as compiling apps keeps both cores busy for a while longer.
    wait_until(f'system load below {LOAD_LIMIT}', lambda: load() < LOAD_LIMIT, 180, step=5)
    print(f'Settling for {SETTLE} s')
    time.sleep(SETTLE)
    try:
        print(f'Phone up for {float(adb("shell", "cat", "/proc/uptime").split()[0]):.0f} s, '
              f'load {load():.2f} before the first case')
    except (sp.SubprocessError, ValueError, IndexError):
        print('Phone uptime unavailable')


def main(cases):
    if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('RUNNER_ENVIRONMENT') != 'github-hosted':
        raise SystemExit('Only for a disposable GitHub-hosted runner')
    adb('wait-for-device', timeout=180)
    for _ in range(150):
        if booted():
            break
        time.sleep(2)
    else:
        raise RuntimeError('Emulator boot timed out')
    if adb('emu', 'avd', 'name').splitlines()[0] != 'alarm-ci':
        raise RuntimeError('Wrong emulator')
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    adb('shell', 'wm', 'dismiss-keyguard')
    # On this slow software-rendered emulator Google's own apps sometimes stop responding, and the
    # "isn't responding" dialog then covers whichever test is running. Without the dialog Android
    # closes the stuck app instead, and an ANR in Agent Alarm still fails its test.
    adb('shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1')
    # Software graphics leave Android little time for anything else, so turn off
    # window and transition animations as Android's testing guide advises.
    for scale in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
        adb('shell', 'settings', 'put', 'global', scale, '0')
    zone = adb('shell', 'getprop', 'persist.sys.timezone') or 'Etc/UTC'
    for apk in ('app/build/outputs/apk/debug/app-debug.apk',
                'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk',
                'devicetest/build/outputs/apk/debug/devicetest-debug.apk'):
        if 'Success' not in adb('install', '-t', 'android/' + apk, timeout=120):
            raise RuntimeError('Install failed for ' + apk)
    settle()
    driver = None
    with tempfile.TemporaryDirectory() as tmp:
        log = Path(tmp, 'worker.log')
        def execute(name, method):
            nonlocal driver
            if name == DELIVERY and driver is None:
                with log.open('w') as out:
                    driver = sp.Popen(['node', 'test/android.js'], cwd='worker',
                                      stdout=out, stderr=sp.STDOUT)
                for _ in range(120):
                    if 'Local Android delivery test ready' in log.read_text():
                        break
                    if driver.poll() is not None:
                        raise RuntimeError('Worker driver exited')
                    time.sleep(.5)
                else:
                    raise RuntimeError('Worker driver startup timed out')
                adb('reverse', 'tcp:8787', 'tcp:8787')
            if name == ASSISTANT and driver is not None:
                adb('reverse', '--remove', 'tcp:8787')
                driver.terminate()
                driver.wait(timeout=15)
                driver = None
            run_case(name, method, zone)
            if name == DELIVERY and driver.poll() is not None:
                raise RuntimeError('Worker driver exited')

        try:
            exercise(cases, execute)
        finally:
            if driver is not None:
                driver.kill()
                driver.wait()


if __name__ == '__main__':
    mode, = sys.argv[1:]
    if mode not in ('full', 'editor', 'list', 'select', 'selected', 'matrix', 'verify'):
        raise SystemExit('Expected full, editor, list, select, selected, matrix or verify')
    suite = selection(os.environ['PR_TITLE']) if mode in ('select', 'selected', 'matrix', 'verify') else mode
    if mode == 'matrix':
        print(json.dumps(matrix(suite)))
        count = len(matrix(suite))
        if count > 1 and os.getenv('GITHUB_STEP_SUMMARY'):
            # The plan's estimate per phone, to compare with each shard's real time.
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as out:
                for index, cases in enumerate(shards(plan(suite), count)):
                    classes = ', '.join(dict.fromkeys(name.rsplit('.', 1)[-1] for name, _ in cases))
                    print(f'- Shard {index + 1}: {len(cases)} cases, about '
                          f'{sum(map(seconds, cases)) // 60} min: {classes}', file=out)
        raise SystemExit
    if mode == 'verify':
        found = sorted(Path(os.environ['REPORTS']).rglob('report.tsv'))
        try:
            combined = verify(suite, [path.read_text() for path in found])
        except ValueError as error:
            raise SystemExit(f'Combined result from {len(found)} phones: {error}') from None
        if os.getenv('RUNNER_TEMP'):
            Path(os.environ['RUNNER_TEMP'], 'report.tsv').write_text(combined)
        result = f'{len(combined.splitlines()) - 1}/{len(plan(suite))} passed on {len(found)} phones'
        print(result)
        if os.getenv('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as out:
                print(result, file=out)
        raise SystemExit
    shard = None
    if mode == 'selected' or os.getenv('SHARD_COUNT'):
        shard = int(os.getenv('SHARD_INDEX', '0')), int(os.getenv('SHARD_COUNT', '1'))
    cases = selected(suite, *shard) if shard else plan(suite)
    if mode in ('list', 'select'):
        for name, method in cases:
            print(name + '#' + method)
    else:
        if shard and shard[1] > 1:
            print(f'Shard {shard[0] + 1} of {shard[1]}: {len(cases)} cases, '
                  f'about {sum(map(seconds, cases)) // 60} min on the measured emulator')
        try:
            main(cases)
        except Exception:
            if os.getenv('RUNNER_ENVIRONMENT') == 'github-hosted':
                diagnostics()
            raise
