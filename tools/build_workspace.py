"""Offline javac + ForgeAutoRenamingTool build; caches are read-only, outputs stay in this workspace."""
from pathlib import Path
import argparse
import os
import json
import re
import shutil
import subprocess
import zipfile

import run_checks as checks
from core_input import DEFAULT_CORE, describe_core, sha256_file
from workspace_build_paths import new_output, publish_harness_classes

project = checks.PROJECT
game = checks.GAME
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--core', type=Path, default=DEFAULT_CORE)
parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
parser.add_argument('--gradle-home', type=Path, default=Path('D:/gradle-home'))
parser.add_argument('--describe-input', action='store_true', help='print core provenance and exit without compiling')
parser.add_argument('--summary', type=Path, help='also write the build result at this explicit path')
parser.add_argument('--expected-core-sha256', help='refuse an input changed since workflow selection')
options = parser.parse_args()
core = options.core.resolve()
core_input = describe_core(core)
if options.expected_core_sha256 and core_input['sha256'] != options.expected_core_sha256:
    raise ValueError('Compile core does not match the workflow expected SHA-256')
print('Core mod for compile:', core, 'SHA-256', core_input['sha256'], 'profile', core_input['profile'] or 'UNKNOWN', flush=True)
if options.describe_input:
    print(json.dumps(core_input, ensure_ascii=False, indent=2), flush=True)
    raise SystemExit(0)
out = new_output(project)
java = options.java_home / 'bin/java.exe'
javac = options.java_home / 'bin/javac.exe'
libraries = game.parents[1] / 'libraries'
config = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
jars = []
for library in config['libraries']:
    artifact = library.get('downloads', {}).get('artifact', {}).get('path')
    if artifact and (libraries / artifact).exists():
        jars.append(libraries / artifact)
mapped = options.gradle_home / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar'
for module in ['fmlcore', 'javafmllanguage']:
    jars.extend((options.gradle_home / 'caches/modules-2/files-2.1/net.minecraftforge' / module / '1.20.1-47.4.28').glob('*/*.jar'))
prepare = out / 'prepare'
prepare.mkdir(exist_ok=True)
cp = os.pathsep.join(map(str, [prepare, *jars]))
checks.run(javac, ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', prepare, project / 'tools/PrepareCore.java'])
prepared = out / 'core-at.jar'
checks.run(java, ['-cp', cp, 'PrepareCore', core, prepared, project / 'src/main/resources/META-INF/accesstransformer.cfg'])
classes = out / 'classes'
classes.mkdir(exist_ok=True)
cp = os.pathsep.join(map(str, [prepared, mapped, *jars]))
checks.run(javac, ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', classes, *sorted((project / 'src/main/java').rglob('*.java'))])
properties = dict(re.findall(r'^([^#\s=]+)=(.*)$', (project / 'gradle.properties').read_text(encoding='utf-8'), re.M))
version = properties['mod_version']
development = out / 'development.jar'
with zipfile.ZipFile(development, 'w', zipfile.ZIP_DEFLATED) as jar:
    for file in sorted(classes.rglob('*.class')):
        jar.write(file, file.relative_to(classes).as_posix())
    for file in sorted((project / 'src/main/resources').rglob('*')):
        if not file.is_file(): continue
        name = file.relative_to(project / 'src/main/resources').as_posix()
        data = file.read_bytes()
        if name in ['META-INF/mods.toml', 'pack.mcmeta']:
            text = data.decode('utf-8')
            for key, value in properties.items(): text = text.replace('${' + key + '}', value)
            assert '${' not in text, name
            data = text.encode('utf-8')
        jar.writestr(name, data)
    mixins = re.search(r"'MixinConfigs'\s*:\s*'([^']+)'", (project / 'build.gradle').read_text('utf-8')).group(1)
    for name in mixins.split(','):
        if not (project / 'src/main/resources' / name.strip()).is_file():
            raise ValueError('Missing production Mixin configuration: ' + name)
    jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nMixinConfigs: ' + mixins + '\r\nImplementation-Version: ' + version + '\r\n\r\n')
remapper = options.gradle_home / 'caches/forge_gradle/maven_downloader/net/minecraftforge/ForgeAutoRenamingTool/1.0.2/ForgeAutoRenamingTool-1.0.2-all.jar'
mappings = project / 'build/reobfJar/mappings.tsrg'
release = project / 'build/libs' / f'immortal-序衡.{version}.jar'
fresh_release = out / release.name
args = ['-jar', remapper, '--input', development, '--output', fresh_release, '--names', mappings, '--threads', '1', '--lib', core, '--lib', mapped]
for path in jars: args.extend(['--lib', path])
log = out / 'remap.log'
with log.open('w', encoding='utf-8') as stream:
    subprocess.run([str(java), *map(str, args)], cwd=project, env=dict(os.environ, JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'), stdout=stream, stderr=subprocess.STDOUT, check=True)
# Publish only the complete result of this invocation; retain earlier evidence.
release.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(fresh_release, release)
publish_harness_classes(project, classes, out)
result = {'build': 'javac17 + ForgeAutoRenamingTool', 'version': version, 'core': core_input,
          'jar': str(release), 'bytes': release.stat().st_size, 'sha256': sha256_file(release), 'status': 'PASS',
          'workDirectory': str(out), 'isolatedJar': str(fresh_release)}
(out / 'result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
if options.summary:
    options.summary.parent.mkdir(parents=True, exist_ok=True)
    options.summary.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps(result, ensure_ascii=False))
