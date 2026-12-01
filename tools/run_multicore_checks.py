"""Explicit per-core, final-JAR matrix. No game launch, installation or save edits."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess
import zipfile

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--core', action='append', nargs=3, metavar=('NAME', 'PROFILE', 'JAR'), required=True)
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
    parser.add_argument('--gradle-home', type=Path, default=Path('D:/gradle-home'))
    parser.add_argument('--output-dir', type=Path, default=PROJECT / 'build/multicore-checks')
    args = parser.parse_args()
    out = args.output_dir.resolve(); out.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8', PYTHONIOENCODING='utf-8')
    def run(binary, params, log):
        executable = args.java_home / 'bin' / (binary + '.exe')
        if binary == 'javac':
            argfile = out / 'javac-args.txt'
            argfile.write_text('\n'.join('"' + str(x).replace('\\', '/').replace('"', '\\"') + '"' for x in params), encoding='utf-8')
            params = ['@' + str(argfile)]
        with (out / log).open('w', encoding='utf-8') as stream:
            result = subprocess.run([str(executable), *map(str, params)], cwd=PROJECT, env=env, stdout=stream, stderr=subprocess.STDOUT)
        if result.returncode:
            print((out / log).read_text(encoding='utf-8', errors='replace')[-6500:])
            raise RuntimeError(log)
        print('PASS', log, flush=True)
    libraries = GAME.parents[1] / 'libraries'
    version = json.loads((GAME / (GAME.name + '.json')).read_text(encoding='utf-8'))
    jars = [libraries / entry['downloads']['artifact']['path'] for entry in version['libraries'] if entry.get('downloads', {}).get('artifact', {}).get('path')]
    jars = [path for path in jars if path.exists()]
    jars.insert(0, libraries / 'net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar')
    mapped = args.gradle_home / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar'
    classes = out / 'classes'; classes.mkdir(exist_ok=True)
    release = args.release.resolve()
    core_args = [(name, profile, Path(path).resolve()) for name, profile, path in args.core]
    cp = os.pathsep.join(map(str, [classes, release, core_args[0][2], mapped, *jars]))
    sources = ['PrepareCore', 'ForgeFixtureLauncher', 'ProfessionHarness', 'MultiCoreHarness', 'BoundaryHarness', 'CoreMixinTargetCheck', 'LayoutEquivalenceHarness']
    run('javac', ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', classes, *[PROJECT / 'tools' / (name + '.java') for name in sources]], 'compile.log')
    mixins = out / 'release-mixins'; mixins.mkdir(exist_ok=True)
    with zipfile.ZipFile(release) as archive:
        for name in archive.namelist():
            if name.startswith('com/immortaladdon/orderguard/mixin/') and name.endswith('.class'):
                (mixins / Path(name).name).write_bytes(archive.read(name))
    results = []
    for name, profile, raw in core_args:
        prepared = out / (name + '-at.jar')
        run('java', ['-cp', cp, 'PrepareCore', raw, prepared, PROJECT / 'src/main/resources/META-INF/accesstransformer.cfg'], name + '-at.log')
        live_cp = os.pathsep.join(map(str, [classes, release, prepared, mapped, *jars]))
        run('java', ['-cp', live_cp, 'CoreMixinTargetCheck', raw, mixins], name + '-mixin.log')
        def launch(raw_file, main, extra, log):
            run('java', ['-Dorderguard.coreFixture=' + str(raw_file), '-cp', live_cp, 'ForgeFixtureLauncher', main, *extra], log)
        for scenario in ['normal', 'missing', 'noforge']:
            launch(raw, 'MultiCoreHarness', [profile, scenario, out / name / scenario], name + '-' + scenario + '.log')
        # 一个关键类来自另一套核心，其余类均正确：不得按多数票选择。
        unknown = out / (name + '-mixed.jar')
        other = next(path for _, p, path in core_args if p != profile)
        names = ['com/tearhpi/immortal/profession/Profession.class', 'com/tearhpi/immortal/profession/Talent.class', 'com/tearhpi/immortal/profession/TalentRoller.class', 'com/tearhpi/immortal/effect/DebuffType.class']
        with zipfile.ZipFile(raw) as base, zipfile.ZipFile(other) as foreign, zipfile.ZipFile(unknown, 'w') as target:
            for entry in names: target.writestr(entry, (foreign if entry.endswith('/Talent.class') else base).read(entry))
        launch(unknown, 'MultiCoreHarness', [profile, 'unknown', out / name / 'unknown'], name + '-unknown.log')
        launch(raw, 'BoundaryHarness', ['host-rollback', out / name / 'rollback.json'], name + '-rollback.log')
        launch(raw, 'LayoutEquivalenceHarness', [out / name / 'menu-layouts.json'], name + '-menu-layouts.log')
        results.append(dict(name=name, profile=profile, core=str(raw), sha256=hashlib.sha256(raw.read_bytes()).hexdigest(), status='PASS'))
    (out / 'result.json').write_text(json.dumps(dict(release=str(release), releaseSha256=hashlib.sha256(release.read_bytes()).hexdigest(), cores=results, limitations=['Forge file ownership supplied by test fixture; no live loader lifecycle', 'Real writable core tables; synthetic DLC additions', 'Debuff game registry initialization omitted; audit-only flag and raw class fingerprint verified', 'Mixin signatures checked; transformations not executed']), ensure_ascii=False, indent=2), encoding='utf-8')
    print('ALL EXPLICIT CORE CHECKS PASSED', flush=True)

if __name__ == '__main__': main()
