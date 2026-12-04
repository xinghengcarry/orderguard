"""Explicit per-core, final-JAR matrix; no game launch, installation or save edits.

--core PATH selects the workflow's primary input. Historical --core NAME PROFILE
JAR triples remain supported; --matrix-core NAME PROFILE JAR adds explicit raw
fixtures. Missing supplied fixtures and profiles with no fixture are SKIP, never
silently replaced by another JAR. Inspect complete/profile coverage separately
from the exit code (which reports failures in executed checks).
--compare-baseline-matrix DIR requires every supported profile and compares all
16 legal layout cases with the completed baseline matrix in DIR.
"""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import subprocess
import zipfile

from core_input import (PROJECT, GAME, describe_core, expected_class_keys,
                        profile_catalog, sha256_file)


LAYOUT_CASES = frozenset(scenario + '/semantic=' + semantic
                       for scenario in ['default', 'pins', 'menu-alpha', 'menu-zulu', 'unlocked', 'audit', 'off', 'disabled']
                       for semantic in ['true', 'false'])
LAYOUT_FIELDS = ('actual', 'frozen', 'fingerprint')


def read_layout_cases(path):
    """Reject incomplete snapshots before considering layout equality."""
    cases = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(cases, dict) or set(cases) != LAYOUT_CASES:
        raise ValueError('Layout snapshot must contain all 16 legal cases: ' + str(path))
    for name, state in cases.items():
        if not isinstance(state, dict) or set(state) != set(LAYOUT_FIELDS):
            raise ValueError('Incomplete layout state: ' + name)
        for field in ['actual', 'frozen']:
            tables = state[field]
            if not isinstance(tables, dict) or any(
                    not isinstance(table, str) or not isinstance(keys, list)
                    or any(not isinstance(key, str) for key in keys) for table, keys in tables.items()):
                raise ValueError('Invalid layout table sequence: ' + name + '/' + field)
        if set(state['actual']) != {'profession', 'talent', 'tags'}:
            raise ValueError('Missing actual core table: ' + name)
        if any(state['actual'].get(table) != keys for table, keys in state['frozen'].items()):
            raise ValueError('Frozen layout differs from actual table: ' + name)
        text = ''.join('[' + table + ']\n' + ''.join(str(index) + ':' + key + '\n'
                       for index, key in enumerate(keys)) for table, keys in state['frozen'].items())
        fingerprint = 'og1-' + hashlib.sha256(text.encode('utf-8')).hexdigest()[:16]
        if state['fingerprint'] != fingerprint:
            raise ValueError('Fingerprint does not describe frozen layout: ' + name)
    return cases


def require_profile_coverage(required, actual):
    if len(actual) != len(set(actual)) or set(actual) != set(required):
        raise ValueError('Baseline comparison requires exactly one explicit fixture for every supported profile; '
                         'required=' + str(sorted(required)) + ', actual=' + str(sorted(str(value) for value in actual)))


def load_baseline_matrix(directory, current_profiles):
    """Bind existing evidence to its candidate, core identities and full case set."""
    directory = directory.resolve(strict=True)
    if not directory.is_dir():
        raise ValueError('--compare-baseline-matrix requires the matrix directory containing result.json')
    summary_path = directory / 'result.json'
    summary = json.loads(summary_path.read_text(encoding='utf-8'))
    if summary.get('status') != 'PASS' or summary.get('complete') is not True:
        raise ValueError('Baseline matrix is not a complete PASS: ' + str(summary_path))
    baseline_release = Path(summary['release']).resolve(strict=True)
    if sha256_file(baseline_release) != summary.get('releaseSha256'):
        raise ValueError('Baseline candidate differs from its recorded SHA-256')
    cores = summary['cores']
    require_profile_coverage(current_profiles, [core.get('profile') for core in cores])
    groups = {group['name']: group for group in summary['groups']}
    evidence = {'status': 'PENDING', 'summary': str(summary_path), 'summarySha256': sha256_file(summary_path),
                'release': str(baseline_release), 'releaseSha256': summary['releaseSha256'], 'profiles': {}}
    snapshots = {}
    for core in cores:
        name, profile = core['name'], core['profile']
        if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*', name):
            raise ValueError('Unsafe baseline fixture label: ' + name)
        if core.get('status') != 'PASS' or groups.get(name + '-menu-layouts', {}).get('status') != 'PASS':
            raise ValueError('Baseline layout group did not pass: ' + name)
        if core.get('input', {}).get('sha256') != current_profiles[profile]:
            raise ValueError('Raw core SHA-256 differs from baseline: ' + profile)
        path = directory / name / 'menu-layouts.json'
        snapshots[profile] = read_layout_cases(path)
        evidence['profiles'][profile] = {'name': name, 'coreSha256': current_profiles[profile],
                                         'snapshot': str(path), 'snapshotSha256': sha256_file(path),
                                         'scenarioCount': len(snapshots[profile])}
    return evidence, snapshots


def layout_differences(baseline, current):
    return [{'case': case, 'fields': [field for field in LAYOUT_FIELDS if baseline[case][field] != current[case][field]]}
            for case in sorted(LAYOUT_CASES) if baseline[case] != current[case]]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--core', action='append', nargs='+', required=True,
                        metavar='PATH_OR_NAME_PROFILE_JAR')
    parser.add_argument('--matrix-core', action='append', nargs=3, default=[], metavar=('NAME', 'PROFILE', 'JAR'))
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--compare-baseline-matrix', type=Path,
                        help='completed matrix directory; require all profiles and compare every layout/fingerprint case')
    parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
    parser.add_argument('--gradle-home', type=Path, default=Path('D:/gradle-home'))
    parser.add_argument('--output-dir', type=Path, default=PROJECT / 'build/multicore-checks')
    parser.add_argument('--summary', type=Path, help='also write the matrix result here')
    args = parser.parse_args()
    declared = []
    for entry in args.core:
        if len(entry) == 1:
            declared.append(('primary', None, Path(entry[0]).resolve(), True))
        elif len(entry) == 3:
            declared.append((entry[0], entry[1], Path(entry[2]).resolve(), False))
        else:
            parser.error('--core accepts PATH or NAME PROFILE JAR')
    declared.extend((name, profile, Path(path).resolve(), False) for name, profile, path in args.matrix_core)
    if len({entry[0] for entry in declared}) != len(declared):
        parser.error('core fixture names must be unique')
    if any(not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*', name) for name, _, _, _ in declared):
        parser.error('core fixture names must be safe file labels (letters, digits, dot, dash, underscore)')
    out = args.output_dir.resolve(); out.mkdir(parents=True, exist_ok=True)
    result = {'status': 'FAIL', 'complete': False, 'release': str(args.release.resolve()),
              'core': None, 'cores': [], 'groups': [], 'limitations': [
                  'Forge file ownership supplied by test fixture; no live loader lifecycle',
                  'Real writable core tables; synthetic DLC additions',
                  'Debuff game registry initialization omitted; audit-only flag and raw class fingerprint verified',
                  'Mixin signatures checked; transformations not executed']}
    result['cores'] = [{'name': name, 'expectedProfile': expected, 'path': str(raw), 'status': 'SKIP',
                        'reason': 'Not executed: prerequisite or earlier stage failed'}
                       for name, expected, raw, _ in declared]
    scenario_names = ['at', 'mixin', 'normal', 'missing', 'noforge', 'unknown', 'rollback', 'menu-layouts']
    if args.compare_baseline_matrix:
        scenario_names.append('baseline-layouts')
    labels = ['compile', *[name + '-' + scenario for name, _, _, _ in declared for scenario in scenario_names]]
    if args.compare_baseline_matrix:
        labels.insert(0, 'baseline-preflight')
    result['groups'] = [{'name': label, 'status': 'SKIP', 'reason': 'Not executed: prerequisite or earlier stage failed'} for label in labels]
    env = dict(os.environ, JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8', PYTHONIOENCODING='utf-8')

    def run(binary, params, name):
        log = out / (name + '.log')
        executable = args.java_home / 'bin' / (binary + '.exe')
        command = [str(executable), *map(str, params)]
        if binary == 'javac':
            argfile = out / 'javac-args.txt'
            argfile.write_text('\n'.join('"' + str(x).replace('\\', '/').replace('"', '\\"') + '"' for x in params), encoding='utf-8')
            command = [str(executable), '@' + str(argfile)]
        item = next(group for group in result['groups'] if group['name'] == name)
        item.update(status='FAIL', log=str(log), command=[str(executable), *map(str, params)])
        with log.open('w', encoding='utf-8') as stream:
            completed = subprocess.run(command, cwd=PROJECT, env=env, stdout=stream, stderr=subprocess.STDOUT)
        item['returnCode'] = completed.returncode
        if completed.returncode:
            item['reason'] = 'Command failed; see log'
            print(log.read_text(encoding='utf-8', errors='replace')[-6500:], flush=True)
            raise RuntimeError(name)
        item['status'] = 'PASS'
        item.pop('reason', None)
        print('PASS', name, flush=True)

    try:
        catalog = profile_catalog()
        available = []
        for (name, expected, raw, required), item in zip(declared, result['cores']):
            if not raw.is_file():
                item['reason'] = 'Explicit raw-core fixture is missing'
                if required or args.compare_baseline_matrix:
                    item['status'] = 'FAIL'
                    raise FileNotFoundError(raw)
                print('SKIP', name + ':', item['reason'], raw, flush=True)
                continue
            try:
                info = describe_core(raw, require_supported=True)
            except Exception as failure:
                item.update(status='FAIL', reason=type(failure).__name__ + ': ' + str(failure))
                raise
            item['input'] = info
            item['profile'] = info['profile']
            if result['core'] is None:
                result['core'] = info
            if expected and info['profile'] != expected:
                item.update(status='FAIL', reason='Actual profile does not match explicit expected profile')
                raise ValueError(name + ': expected ' + expected + ', found ' + info['profile'])
            print('CORE FIXTURE', name, info['path'], 'SHA-256', info['sha256'], 'profile', info['profile'], flush=True)
            available.append((name, info['profile'], raw, item))
        covered = {profile for _, profile, _, _ in available}
        for profile in catalog:
            if profile['id'] not in covered and not any(item['expectedProfile'] == profile['id'] for item in result['cores']):
                result['cores'].append({'name': profile['id'], 'expectedProfile': profile['id'], 'status': 'SKIP',
                                        'reason': 'No explicit raw-core fixture supplied'})
        if not available:
            raise ValueError('No available explicit core fixtures; matrix has not run')
        release = args.release.resolve(strict=True)
        result['releaseSha256'] = sha256_file(release)
        baseline_snapshots = None
        if args.compare_baseline_matrix:
            group = next(group for group in result['groups'] if group['name'] == 'baseline-preflight')
            group.update(status='FAIL')
            group.pop('reason', None)
            try:
                require_profile_coverage({profile['id'] for profile in catalog}, [profile for _, profile, _, _ in available])
                current_profiles = {profile: item['input']['sha256'] for _, profile, _, item in available}
                result['baselineComparison'], baseline_snapshots = load_baseline_matrix(args.compare_baseline_matrix, current_profiles)
                group.update(status='PASS', profiles=sorted(current_profiles), scenarioCountPerProfile=len(LAYOUT_CASES))
            except Exception as failure:
                group['reason'] = type(failure).__name__ + ': ' + str(failure)
                raise
        libraries = GAME.parents[1] / 'libraries'
        version = json.loads((GAME / (GAME.name + '.json')).read_text(encoding='utf-8'))
        jars = [libraries / entry['downloads']['artifact']['path'] for entry in version['libraries'] if entry.get('downloads', {}).get('artifact', {}).get('path')]
        jars = [path for path in jars if path.exists()]
        jars.insert(0, libraries / 'net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar')
        mapped = args.gradle_home / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar'
        classes = out / 'classes'; classes.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [classes, release, available[0][2], mapped, *jars]))
        sources = ['PrepareCore', 'ForgeFixtureLauncher', 'ProfessionHarness', 'MultiCoreHarness', 'BoundaryHarness', 'CoreMixinTargetCheck', 'LayoutEquivalenceHarness']
        run('javac', ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', classes, *[PROJECT / 'tools' / (name + '.java') for name in sources]], 'compile')
        mixins = out / 'release-mixins'; mixins.mkdir(exist_ok=True)
        with zipfile.ZipFile(release) as archive:
            for entry in archive.namelist():
                if entry.startswith('com/immortaladdon/orderguard/mixin/') and entry.endswith('.class'):
                    (mixins / Path(entry).name).write_bytes(archive.read(entry))
        names = expected_class_keys()
        for name, profile, raw, item in available:
            try:
                prepared = out / (name + '-at.jar')
                run('java', ['-cp', cp, 'PrepareCore', raw, prepared, PROJECT / 'src/main/resources/META-INF/accesstransformer.cfg'], name + '-at')
                live_cp = os.pathsep.join(map(str, [classes, release, prepared, mapped, *jars]))
                run('java', ['-cp', live_cp, 'CoreMixinTargetCheck', raw, mixins], name + '-mixin')

                def launch(raw_file, main_class, extra, label):
                    run('java', ['-Dorderguard.coreFixture=' + str(raw_file), '-cp', live_cp, 'ForgeFixtureLauncher', main_class, *extra], label)

                for scenario in ['normal', 'missing', 'noforge']:
                    launch(raw, 'MultiCoreHarness', [profile, scenario, out / name / scenario], name + '-' + scenario)
                # A supported tuple (e.g. public13 <-> hotfix1) is not an unknown
                # mixture. Choose a genuinely unmatched tuple, or tamper one raw
                # class when no suitable foreign profile was explicitly supplied.
                unknown = out / (name + '-mixed.jar')
                talent_key = next(key for key in names if key.endswith('/Talent.class'))
                with zipfile.ZipFile(raw) as base:
                    contents = {key: base.read(key) for key in names}
                fixture_kind = 'tampered_class'
                for _, other_profile, other, _ in available:
                    if other_profile == profile:
                        continue
                    with zipfile.ZipFile(other) as archive:
                        candidate = dict(contents, **{talent_key: archive.read(talent_key)})
                    hashes = {key: hashlib.sha256(value).hexdigest() for key, value in candidate.items()}
                    if not any(entry['classes'] == hashes for entry in catalog):
                        contents = candidate
                        fixture_kind = 'mixed_profiles'
                        break
                if fixture_kind == 'tampered_class':
                    contents[talent_key] += b'orderguard-unknown-fingerprint-fixture'
                with zipfile.ZipFile(unknown, 'w') as target:
                    for key, data in contents.items():
                        target.writestr(key, data)
                if describe_core(unknown)['profile'] is not None:
                    raise AssertionError('Unknown fingerprint fixture unexpectedly matches a supported tuple')
                item['unknownFixture'] = {'path': str(unknown), 'kind': fixture_kind, 'sha256': sha256_file(unknown)}
                launch(unknown, 'MultiCoreHarness', [profile, 'unknown', out / name / 'unknown'], name + '-unknown')
                launch(raw, 'BoundaryHarness', ['host-rollback', out / name / 'rollback.json'], name + '-rollback')
                launch(raw, 'LayoutEquivalenceHarness', [out / name / 'menu-layouts.json'], name + '-menu-layouts')
                if baseline_snapshots is not None:
                    comparison = next(group for group in result['groups'] if group['name'] == name + '-baseline-layouts')
                    comparison.update(status='FAIL', profile=profile, comparedFields=list(LAYOUT_FIELDS))
                    comparison.pop('reason', None)
                    try:
                        snapshot_path = out / name / 'menu-layouts.json'
                        current = read_layout_cases(snapshot_path)
                        differences = layout_differences(baseline_snapshots[profile], current)
                        comparison.update(scenarioCount=len(current), snapshot=str(snapshot_path),
                                          snapshotSha256=sha256_file(snapshot_path), differences=differences,
                                          baseline=result['baselineComparison']['profiles'][profile])
                        if differences:
                            raise AssertionError('Layout/fingerprint changed for ' + profile + ': ' + str(differences))
                        comparison['status'] = 'PASS'
                        print('PASS', name + '-baseline-layouts', '(' + str(len(current)) + ' scenarios)', flush=True)
                    except Exception as failure:
                        comparison['reason'] = type(failure).__name__ + ': ' + str(failure)
                        raise
                item['status'] = 'PASS'
                item.pop('reason', None)
            except Exception as failure:
                item.update(status='FAIL', reason=str(failure))
                raise
        result['complete'] = all(any(item.get('profile') == profile['id'] and item['status'] == 'PASS' for item in result['cores']) for profile in catalog)
        if baseline_snapshots is not None:
            if not result['complete']:
                raise AssertionError('Baseline comparison did not execute every supported profile')
            evidence = result['baselineComparison']
            for path, expected in [(evidence['summary'], evidence['summarySha256']),
                                   (evidence['release'], evidence['releaseSha256']),
                                   *[(row['snapshot'], row['snapshotSha256']) for row in evidence['profiles'].values()]]:
                if sha256_file(Path(path)) != expected:
                    raise AssertionError('Baseline evidence changed during matrix checks: ' + path)
            evidence.update(status='PASS', profileCount=len(baseline_snapshots), scenarioCount=len(baseline_snapshots) * len(LAYOUT_CASES))
        result['status'] = 'PASS'
    except Exception as failure:
        if 'baselineComparison' in result:
            result['baselineComparison']['status'] = 'FAIL'
        result['error'] = type(failure).__name__ + ': ' + str(failure)
        print('FAIL', result['error'], flush=True)
    finally:
        text = json.dumps(result, ensure_ascii=False, indent=2) + '\n'
        (out / 'result.json').write_text(text, encoding='utf-8')
        if args.summary:
            args.summary.parent.mkdir(parents=True, exist_ok=True)
            args.summary.write_text(text, encoding='utf-8')
        passed = sum(item['status'] == 'PASS' for item in result['cores'])
        skipped = sum(item['status'] == 'SKIP' for item in result['cores'])
        print('CORE MATRIX', result['status'], '(' + str(passed) + ' fixtures PASS, ' + str(skipped) + ' SKIP; complete=' + str(result['complete']) + ')', flush=True)
    return 0 if result['status'] == 'PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
