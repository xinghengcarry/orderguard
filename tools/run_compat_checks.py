"""Focused compatibility checks, including generated Mixin cases and installed archives."""
from pathlib import Path
import argparse
import os
import json
import run_checks as checks

parser = argparse.ArgumentParser()
parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
args = parser.parse_args()
libraries = checks.GAME.parents[1] / 'libraries'
version = json.loads((checks.GAME / (checks.GAME.name + '.json')).read_text(encoding='utf-8'))
jars = []
for library in version['libraries']:
    artifact = library.get('downloads', {}).get('artifact', {}).get('path')
    if artifact and (libraries / artifact).exists(): jars.append(libraries / artifact)
for module in ['fmlcore', 'javafmllanguage']:
    jars.extend(Path('D:/gradle-home/caches/modules-2/files-2.1/net.minecraftforge', module, '1.20.1-47.4.28').glob('*/*.jar'))
out = checks.PROJECT / 'build/audit-checks/compat-focused'
out.mkdir(parents=True, exist_ok=True)
mapped = Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar')
cp = os.pathsep.join(map(str, [out, checks.PROJECT / 'build/classes/java/main', checks.PROJECT / 'build/resources/main', checks.PROJECT / 'build/workspace-build/core-at.jar', mapped, *jars]))
tests = ['CompatibilityHarness', 'MechanismHarness', 'MixinCoverageHarness']
checks.run(args.java_home / 'bin/javac.exe', ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', out, *[checks.PROJECT / 'tools' / (test + '.java') for test in tests]])
for test in tests: checks.run(args.java_home / 'bin/java.exe', ['-cp', cp, test])
checks.run_machina_events(args.java_home, cp, out)
print('ALL COMPAT CHECKS PASSED')
