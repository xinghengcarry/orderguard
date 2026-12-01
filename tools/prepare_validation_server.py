"""Prepare an isolated Forge 47.4.23 server from the installed libraries and ForgeGradle SRG cache."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import secrets
import shutil
import zipfile
from launch_installed_profile_isolated import allowed, flatten_argument

project = Path(__file__).resolve().parents[1]
game = project.parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--output', type=Path, required=True)
parser.add_argument('--candidate', type=Path, required=True)
parser.add_argument('--mod', type=Path, action='append', default=[])
parser.add_argument('--resume-preparation', action='store_true')
args = parser.parse_args()
out = args.output.resolve()
if out.exists() and (not args.resume_preparation or (out / 'server.properties').exists()): raise FileExistsError(out)
out.mkdir(parents=True, exist_ok=True)
profile = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
global_libraries = game.parents[1] / 'libraries'
libraries = out / 'libraries'
classpath = []
for library in profile['libraries']:
    if not allowed(library, {}): continue
    artifact = library.get('downloads', {}).get('artifact', {}).get('path')
    if not artifact: continue
    source, target = global_libraries / artifact, libraries / artifact
    if not source.is_file(): raise FileNotFoundError(source)
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)
    classpath.append(str(target))
for artifact in ['forge', 'fmlcore', 'javafmllanguage', 'lowcodelanguage', 'mclanguage']:
    for source in (global_libraries / f'net/minecraftforge/{artifact}/1.20.1-47.4.23').glob('*.jar'):
        target = libraries / source.relative_to(global_libraries)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
cache = Path('D:/gradle-home/caches/forge_gradle')
base = cache / 'mcp_repo/net/minecraft/joined/1.20.1-20230612.114412/joined-1.20.1-20230612.114412-srg.jar'
patched = cache / 'minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-srg.jar'
resources = cache / 'mcp_repo/de/oceanlabs/mcp/mcp_config/1.20.1-20230612.114412/joined/extractServer/output.jar'
server_srg = libraries / 'net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar'
server_extra = server_srg.with_name('server-1.20.1-20230612.114412-extra.jar')
forge_server = libraries / 'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-server.jar'
forge_server.parent.mkdir(parents=True, exist_ok=True)
server_srg.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(base, server_srg)
with zipfile.ZipFile(resources) as source, zipfile.ZipFile(server_extra, 'w', zipfile.ZIP_DEFLATED) as target:
    for name in source.namelist():
        if not name.endswith('.class') and not name.startswith('META-INF/'):
            target.writestr(name, source.read(name))
with zipfile.ZipFile(patched) as source, zipfile.ZipFile(forge_server, 'w', zipfile.ZIP_DEFLATED) as target:
    for name in source.namelist():
        if name.startswith('net/minecraft/') and name.endswith('.class'):
            target.writestr(name, source.read(name))
mods = out / 'mods'; mods.mkdir()
for source in [game / 'mods/immortal-公测V1.3.jar', game / 'mods/geckolib-forge-1.20.1-4.8.4.jar', args.candidate.resolve(), *[p.resolve() for p in args.mod]]:
    shutil.copy2(source, mods / source.name)
secret = secrets.token_hex(20)
properties = {'server-ip':'127.0.0.1','server-port':'25622','online-mode':'false','enable-rcon':'true',
              'rcon.port':'25623','rcon.password':secret,'level-name':'world','level-type':'minecraft:flat',
              'generator-settings':'{"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}',
              'gamemode':'creative','difficulty':'peaceful','max-players':'3','spawn-protection':'0',
              'view-distance':'3','simulation-distance':'3','enforce-secure-profile':'false','allow-flight':'true','sync-chunk-writes':'true'}
(out / 'server.properties').write_text(''.join(k+'='+v+'\n' for k,v in properties.items()),encoding='utf-8')
(out / 'eula.txt').write_text('# Disposable development validation server\neula=true\n',encoding='utf-8')
variables = {'${natives_directory}':str(out / 'natives'),'${launcher_name}':'OrderGuardValidation',
             '${launcher_version}':'1','${classpath}':os.pathsep.join(classpath),'${classpath_separator}':os.pathsep,
             '${library_directory}':str(libraries),'${version_name}':game.name}
jvm = []
for entry in profile['arguments']['jvm']:
    if isinstance(entry, dict):
        if not allowed(entry, {}): continue
        values = flatten_argument(entry['value'])
    else: values = [entry]
    for value in values:
        for key, replacement in variables.items(): value = value.replace(key, replacement)
        if '${' in value: raise ValueError(value)
        jvm.append(value)
command = ['D:/java17/bin/java.exe','-Xmx3G','-Dfile.encoding=UTF-8','-Dmixin.debug.export=true',*jvm,
           profile['mainClass'],'--launchTarget','forgeserver','--fml.forgeVersion','47.4.23',
           '--fml.mcVersion','1.20.1','--fml.forgeGroup','net.minecraftforge','--fml.mcpVersion','20230612.114412','nogui']
(out / 'server-command.json').write_text(json.dumps(command,ensure_ascii=False,indent=2),encoding='utf-8')
def sha(path):
    with path.open('rb') as stream: return hashlib.file_digest(stream,'sha256').hexdigest()
(out / 'runtime-provenance.json').write_text(json.dumps(dict(basis='Installed 47.4.23 loader/universal plus cached official MCP joined SRG and ForgeGradle-patched SRG; reconstructed test runtime, not an installer distribution',
    sources={str(p):sha(p) for p in [base,patched,resources]},generated={str(p.relative_to(out)):sha(p) for p in [server_srg,server_extra,forge_server]},candidate=sha(args.candidate.resolve())),ensure_ascii=False,indent=2),encoding='utf-8')
print('Prepared isolated server:',out)
