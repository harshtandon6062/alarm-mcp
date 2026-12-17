"""Run each instrumentation method on a disposable GitHub runner. No live services."""
from pathlib import Path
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
        'alarm.StoredAlarmsTest', 'alarm.SnoozeTest', 'alarm.EditTest', DELIVERY, ASSISTANT,
        'devicetest.ExactAlarmAccessTest', 'devicetest.PermissionGuidanceTest',
        'ringing.RingingTest', 'LocalAlarmTest', 'CreateAndEditAlarmTest',
    ]
    order = [name for name in preferred if name in groups] + sorted(groups.keys() - set(preferred))
    local = groups['LocalAlarmTest']
    local.sort()
    local.insert(0, local.pop(local.index('anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart')))
    return [(name, method) for name in order for method in groups[name]]


def adb(*args, timeout=30):
    return sp.check_output(['adb', '-s', 'emulator-5554', *args], text=True,
                           timeout=timeout, errors='replace').strip()


def run_case(name, method, zone):
    device = name.startswith('devicetest.')
    runner = PKG + ('.devicetest' if device else '.test')
    if name == DELIVERY and method in RESTARTS:
        adb('shell', 'am', 'force-stop', PKG)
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
    options = []
    if name == DELIVERY:
        options = ['-e', 'localWorker', 'true']
    if name == ASSISTANT:
        options = ['-e', 'assistantAlarm', 'true']
    key = f'{name}#{method}'
    output = adb('shell', 'am', 'instrument', '-w', '-r', *options, '-e', 'class',
                 PKG + '.' + key, runner + '/androidx.test.runner.AndroidJUnitRunner',
                 timeout=780 if method.startswith('tenUnattended') else 240)
    if not all(marker in output for marker in (
            'OK (1 test)', 'INSTRUMENTATION_STATUS_CODE: 0', 'INSTRUMENTATION_CODE: -1')):
        print(output[-3000:])
        raise RuntimeError('Failed or skipped ' + key)


def main(cases):
    if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('RUNNER_ENVIRONMENT') != 'github-hosted':
        raise SystemExit('Only for a disposable GitHub-hosted runner')
    adb('wait-for-device', timeout=180)
    for _ in range(150):
        if adb('shell', 'getprop', 'sys.boot_completed') == '1':
            break
        time.sleep(2)
    else:
        raise RuntimeError('Emulator boot timed out')
    if adb('emu', 'avd', 'name').splitlines()[0] != 'alarm-ci':
        raise RuntimeError('Wrong emulator')
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    adb('shell', 'wm', 'dismiss-keyguard')
    zone = adb('shell', 'getprop', 'persist.sys.timezone') or 'Etc/UTC'
    for apk in ('app/build/outputs/apk/debug/app-debug.apk',
                'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk',
                'devicetest/build/outputs/apk/debug/devicetest-debug.apk'):
        if 'Success' not in adb('install', '-t', 'android/' + apk, timeout=120):
            raise RuntimeError('Install failed for ' + apk)
    driver = None
    with tempfile.TemporaryDirectory() as tmp:
        log = Path(tmp, 'worker.log')
        try:
            for index, (name, method) in enumerate(cases, 1):
                print(f'[{index}/{len(cases)}] {name}#{method}')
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
                if name == ASSISTANT:
                    adb('reverse', '--remove', 'tcp:8787')
                    driver.terminate()
                    driver.wait(timeout=15)
                    driver = None
                run_case(name, method, zone)
                print('PASS', name + '#' + method)
        finally:
            if driver is not None:
                driver.kill()
                driver.wait()


if __name__ == '__main__':
    if sys.argv[1:] not in (['full'], ['editor'], ['list']):
        raise SystemExit('Expected full, editor or list')
    cases = plan(sys.argv[1])
    if sys.argv[1] == 'list':
        for name, method in cases:
            print(name + '#' + method)
    else:
        main(cases)
