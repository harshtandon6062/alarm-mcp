"""Release builds refuse to start without their live values (#118).

Runs Gradle on a temporary copy of android/, so a real ignored firebase.xml in the
checkout is never read, moved or overwritten. Needs JDK 17 and the Android 36 SDK,
so it runs in the hosted `release` job, not in ci/test_runner.py.

    python3 -B ci/release_values_test.py

`python3 -B ci/release_values_test.py placeholders` writes the fake firebase.xml into the
checkout (refusing to replace one that exists) and prints the matching -P flags, for the
hosted job that builds the release variant.
"""
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ANDROID = Path(__file__).resolve().parent.parent / 'android'

# Clearly fake: .invalid never resolves, and the Firebase values match no project.
VALUES = {
    'workerOrigin': 'https://worker.example.invalid',
    'privacyUrl': 'https://example.invalid/privacy/',
    'termsUrl': 'https://example.invalid/terms/',
    'helpUrl': 'https://example.invalid/help/',
    'reportUrl': 'https://example.invalid/report/',
}
FIREBASE = {
    'google_app_id': '1:000000000000:android:0000000000000000',
    'google_api_key': 'placeholder-not-a-real-key',
    'gcm_defaultSenderId': '000000000000',
    'project_id': 'placeholder-not-a-real-project',
}


def firebase_xml(values):
    strings = ''.join(f'  <string name="{name}" translatable="false">{value}</string>\n'
                      for name, value in values.items())
    return f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n{strings}</resources>\n'


class ReleaseValuesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp(prefix='release-values-'))
        cls.android = cls.dir / 'android'
        shutil.copytree(ANDROID, cls.android, ignore=shutil.ignore_patterns(
            'build', '.gradle', '.kotlin', 'firebase.xml'))
        cls.firebase = cls.android / 'app/src/release/res/values/firebase.xml'

    @classmethod
    def tearDownClass(cls):
        subprocess.run(['./gradlew', '--stop'], cwd=cls.android, capture_output=True)
        shutil.rmtree(cls.dir, ignore_errors=True)

    def setUp(self):
        if self.firebase.exists():
            self.firebase.unlink()

    def with_firebase(self, values=FIREBASE):
        self.firebase.parent.mkdir(parents=True, exist_ok=True)
        self.firebase.write_text(firebase_xml(values))

    def gradle(self, task, values=None, *extra):
        args = ['./gradlew', '--console=plain', '--max-workers=2', task]
        args += [f'-P{name}={value}' for name, value in (values or {}).items()]
        args += list(extra)
        done = subprocess.run(args, cwd=self.android, capture_output=True, text=True,
                              env={**os.environ, 'TERM': 'dumb'})
        output = done.stdout + done.stderr
        print(f'\n$ {" ".join(args[3:])}\nexit {done.returncode}\n'
              + '\n'.join(line for line in output.splitlines()
                          if 'release' in line.lower() or line.lstrip().startswith('- ')
                          or 'FAIL' in line or 'BUILD' in line))
        return done.returncode, output

    def test_a_release_build_without_any_live_value_fails_and_names_each_one(self):
        code, output = self.gradle(':app:preReleaseBuild')
        self.assertNotEqual(code, 0, 'the release build started without its live values')
        for name in [*VALUES, 'firebase.xml']:
            self.assertIn(name, output)

    def test_a_release_build_missing_one_page_address_fails_and_names_it(self):
        self.with_firebase()
        code, output = self.gradle(':app:preReleaseBuild',
                                   {k: v for k, v in VALUES.items() if k != 'helpUrl'})
        self.assertNotEqual(code, 0, 'the release build started without -PhelpUrl')
        self.assertIn('helpUrl', output)

    def test_a_release_build_with_an_empty_firebase_value_fails_and_names_it(self):
        self.with_firebase({**FIREBASE, 'google_api_key': ''})
        code, output = self.gradle(':app:preReleaseBuild', VALUES)
        self.assertNotEqual(code, 0, 'the release build started with an empty google_api_key')
        self.assertIn('google_api_key', output)

    def test_a_release_build_with_an_http_worker_origin_fails(self):
        self.with_firebase()
        code, output = self.gradle(':app:preReleaseBuild',
                                   {**VALUES, 'workerOrigin': 'http://worker.example.invalid'})
        self.assertNotEqual(code, 0, 'the release build accepted an http Worker origin')
        self.assertIn('workerOrigin', output)

    def test_a_release_build_with_every_live_value_starts(self):
        self.with_firebase()
        code, output = self.gradle(':app:preReleaseBuild', VALUES)
        self.assertEqual(code, 0, output[-4000:])

    def test_an_explicitly_incomplete_release_build_starts_and_says_what_it_lacks(self):
        code, output = self.gradle(':app:preReleaseBuild', None,
                                   '-PallowMissingReleaseValues=true')
        self.assertEqual(code, 0, output[-4000:])
        for name in [*VALUES, 'firebase.xml']:
            self.assertIn(name, output)

    def test_a_debug_build_needs_no_live_values(self):
        code, output = self.gradle(':app:preDebugBuild')
        self.assertEqual(code, 0, output[-4000:])


def write_placeholders():
    firebase = ANDROID / 'app/src/release/res/values/firebase.xml'
    if firebase.exists():
        raise SystemExit(f'{firebase} exists; placeholders only go into a disposable checkout')
    firebase.parent.mkdir(parents=True, exist_ok=True)
    firebase.write_text(firebase_xml(FIREBASE))
    print(' '.join(f'-P{name}={value}' for name, value in VALUES.items()))


if __name__ == '__main__':
    if sys.argv[1:] == ['placeholders']:
        write_placeholders()
    else:
        unittest.main(verbosity=2)
