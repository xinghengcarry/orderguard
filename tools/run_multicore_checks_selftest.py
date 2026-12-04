"""Baseline matrix guards without Java, Forge, a game world or a build."""
from copy import deepcopy
from pathlib import Path
import hashlib
import json
import tempfile
import unittest

import run_multicore_checks as matrix


class MatrixBaselineTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix='orderguard-matrix-selftest-')
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.profiles = {profile: hashlib.sha256(profile.encode()).hexdigest()
                         for profile in ['test3', 'modern', 'public13', 'public13-hotfix1']}
        release = self.root / 'baseline.jar'
        release.write_bytes(b'controlled candidate identity')
        tables = {'profession': ['NONE', 'ALPHA'], 'talent': ['CORE', 'extra'], 'tags': ['TAG']}
        text = ''.join('[' + table + ']\n' + ''.join(str(i) + ':' + key + '\n' for i, key in enumerate(keys))
                       for table, keys in tables.items())
        self.cases = {case: {'actual': deepcopy(tables), 'frozen': deepcopy(tables),
                            'fingerprint': 'og1-' + hashlib.sha256(text.encode()).hexdigest()[:16]}
                      for case in matrix.LAYOUT_CASES}
        self.summary = {'status': 'PASS', 'complete': True, 'release': str(release),
                        'releaseSha256': matrix.sha256_file(release), 'cores': [], 'groups': []}
        for index, (profile, core_sha) in enumerate(self.profiles.items()):
            name = 'fixture-' + str(index)
            self.summary['cores'].append({'name': name, 'profile': profile, 'status': 'PASS', 'input': {'sha256': core_sha}})
            self.summary['groups'].append({'name': name + '-menu-layouts', 'status': 'PASS'})
            self.write(self.root / name / 'menu-layouts.json', self.cases)
        self.save_summary()

    def write(self, path, value):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value), encoding='utf-8')

    def save_summary(self):
        self.write(self.root / 'result.json', self.summary)

    def test_profile_identity_matches_when_fixture_labels_differ(self):
        evidence, snapshots = matrix.load_baseline_matrix(self.root, self.profiles)
        self.assertEqual(set(snapshots), set(self.profiles))
        self.assertEqual(sum(len(cases) for cases in snapshots.values()), 64)
        self.assertEqual(evidence['releaseSha256'], self.summary['releaseSha256'])

    def test_missing_or_duplicate_current_profile_cannot_pass(self):
        profiles = list(self.profiles)
        for actual in [profiles[:-1], profiles + profiles[:1]]:
            with self.subTest(actual=actual), self.assertRaisesRegex(ValueError, 'every supported profile'):
                matrix.require_profile_coverage(self.profiles, actual)

    def test_missing_baseline_profile_cannot_pass(self):
        self.summary['cores'].pop()
        self.save_summary()
        with self.assertRaisesRegex(ValueError, 'every supported profile'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_incomplete_baseline_cannot_pass(self):
        self.summary['complete'] = False
        self.save_summary()
        with self.assertRaisesRegex(ValueError, 'complete PASS'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_skipped_layout_group_cannot_pass(self):
        self.summary['groups'][0]['status'] = 'SKIP'
        self.save_summary()
        with self.assertRaisesRegex(ValueError, 'did not pass'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_changed_baseline_candidate_cannot_pass(self):
        Path(self.summary['release']).write_bytes(b'replaced candidate')
        with self.assertRaisesRegex(ValueError, 'candidate differs'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_raw_core_mismatch_cannot_pass(self):
        current = dict(self.profiles, test3='0' * 64)
        with self.assertRaisesRegex(ValueError, 'Raw core SHA-256'):
            matrix.load_baseline_matrix(self.root, current)

    def test_missing_case_cannot_pass(self):
        cases = dict(self.cases)
        cases.pop(next(iter(cases)))
        self.write(self.root / 'fixture-0/menu-layouts.json', cases)
        with self.assertRaisesRegex(ValueError, '16 legal cases'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_same_count_with_wrong_case_cannot_pass(self):
        cases = dict(self.cases)
        cases['unknown/semantic=true'] = cases.pop('pins/semantic=true')
        self.write(self.root / 'fixture-0/menu-layouts.json', cases)
        with self.assertRaisesRegex(ValueError, '16 legal cases'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_invalid_fingerprint_cannot_pass(self):
        cases = deepcopy(self.cases)
        cases['pins/semantic=true']['fingerprint'] = 'og1-' + '0' * 16
        self.write(self.root / 'fixture-0/menu-layouts.json', cases)
        with self.assertRaisesRegex(ValueError, 'Fingerprint'):
            matrix.load_baseline_matrix(self.root, self.profiles)

    def test_each_changed_layout_field_is_reported(self):
        self.assertEqual(matrix.layout_differences(self.cases, self.cases), [])
        for field in matrix.LAYOUT_FIELDS:
            current = deepcopy(self.cases)
            current['pins/semantic=true'][field] = 'changed' if field == 'fingerprint' else {}
            with self.subTest(field=field):
                self.assertEqual(matrix.layout_differences(self.cases, current),
                                 [{'case': 'pins/semantic=true', 'fields': [field]}])


if __name__ == '__main__':
    unittest.main()
