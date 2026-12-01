"""Offline javac + ForgeAutoRenamingTool build; caches are read-only, outputs stay in this workspace."""
from pathlib import Path
import argparse
import os
import json
import re
import subprocess
import zipfile
import hashlib

import run_checks as checks

project = checks.PROJECT
game = checks.GAME
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--core', type=Path, default=game / 'mods/immortal-公测V1.3.jar')
options = parser.parse_args()
core = options.core.resolve()
if not core.is_file(): raise FileNotFoundError(core)
print('Core mod for compile:', core, 'SHA-256', hashlib.sha256(core.read_bytes()).hexdigest(), flush=True)
out = project / 'build/workspace-build'
out.mkdir(parents=True, exist_ok=True)
java = Path('D:/java17/bin/java.exe')
javac = Path('D:/java17/bin/javac.exe')
libraries = game.parents[1] / 'libraries'
config = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
jars = []
for library in config['libraries']:
    artifact = library.get('downloads', {}).get('artifact', {}).get('path')
    if artifact and (libraries / artifact).exists():
        jars.append(libraries / artifact)
mapped = Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar')
for module in ['fmlcore', 'javafmllanguage']:
    jars.extend(Path('D:/gradle-home/caches/modules-2/files-2.1/net.minecraftforge', module, '1.20.1-47.4.28').glob('*/*.jar'))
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
    jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nMixinConfigs: orderguard.mixins.json\r\nImplementation-Version: ' + version + '\r\n\r\n')
remapper = Path('D:/gradle-home/caches/forge_gradle/maven_downloader/net/minecraftforge/ForgeAutoRenamingTool/1.0.2/ForgeAutoRenamingTool-1.0.2-all.jar')
mappings = project / 'build/reobfJar/mappings.tsrg'
release = project / 'build/libs' / f'immortal-序衡.{version}.jar'
args = ['-jar', remapper, '--input', development, '--output', release, '--names', mappings, '--threads', '1', '--lib', core, '--lib', mapped]
for path in jars: args.extend(['--lib', path])
log = out / 'remap.log'
with log.open('w', encoding='utf-8') as stream:
    subprocess.run([str(java), *map(str, args)], cwd=project, env=dict(os.environ, JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'), stdout=stream, stderr=subprocess.STDOUT, check=True)
# Existing harnesses load development classes from this path.
import shutil
shutil.copytree(classes, project / 'build/classes/java/main', dirs_exist_ok=True)
print(json.dumps({'build': 'javac17 + ForgeAutoRenamingTool', 'version': version, 'jar': str(release), 'sha256': hashlib.sha256(release.read_bytes()).hexdigest()}, ensure_ascii=False))
