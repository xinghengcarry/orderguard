"""Run the real installed Mixin transformer with release bytecode and the nine overlapping DCR mixins."""
from pathlib import Path
import argparse
import json
import os
import re
import zipfile
import run_checks as checks

parser = argparse.ArgumentParser()
parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
parser.add_argument('--installed-only',action='store_true',help='transform only targets present in the installed combination')
args = parser.parse_args()
project, game = checks.PROJECT, checks.GAME
out = project / 'build/audit-checks/self-mixin'
out.mkdir(parents=True, exist_ok=True)
version = re.search(r'^mod_version=(.+)$', (project/'gradle.properties').read_text(encoding='utf-8'), re.M).group(1).strip()
release = project / f'build/libs/immortal-序衡.{version}.jar'
libraries = game.parents[1] / 'libraries'
config = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
jars = []
for library in config['libraries']:
    path = library.get('downloads', {}).get('artifact', {}).get('path')
    if path and (libraries/path).exists(): jars.append(libraries/path)
dlcs = []
for jar in sorted((game/'mods').glob('*.jar')):
    with zipfile.ZipFile(jar) as archive:
        if any(name.endswith('DcrWeaponPoolMixin.class') for name in archive.namelist()): dlcs.append(jar)
        if 'META-INF/mods.toml' in archive.namelist() and b'modId="orderguard"' in archive.read('META-INF/mods.toml'): continue
    if jar not in dlcs: dlcs.append(jar)
for owner in ['taiji', 'stellaraxis', 'thunderwalker']:
    text = {'required': True, 'minVersion': '0.8', 'package': f'com.immortaladdon.{owner}.dcr.mixin', 'compatibilityLevel': 'JAVA_17',
            'mixins': ['DcrWeaponPoolMixin', 'DcrTalentPoolMixin', 'DcrExplorationWeaponPoolMixin'], 'injectors': {'defaultRequire': 1}}
    (out/f'audit-{owner}.json').write_text(json.dumps(text), encoding='utf-8')
runtime = [libraries/'net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar',
           libraries/'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar']
cp = os.pathsep.join(map(str, [out, release, *dlcs, *runtime, *jars]))
checks.run(args.java_home/'bin/javac.exe', ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', out, project/'tools/SelfMixinHarness.java'])
checks.run(args.java_home/'bin/java.exe', ['-cp', cp, 'SelfMixinHarness', '--registration-guard'])
checks.run(args.java_home/'bin/java.exe', [*(['-Dorderguard.installedOnly=true'] if args.installed_only else []),'-cp', cp, 'SelfMixinHarness'])
