"""Build a developer-only SRG probe for one disposable client world. Never bundle it in the release."""
from pathlib import Path
import json
import os
import zipfile
import run_checks as checks

project, game = checks.PROJECT, checks.GAME
out = project / 'build/runtime-probe'
classes = out / 'classes'
classes.mkdir(parents=True, exist_ok=True)
libraries = game.parents[1] / 'libraries'
profile = json.loads((game / (game.name + '.json')).read_text(encoding='utf-8'))
jars = [libraries / entry['downloads']['artifact']['path'] for entry in profile['libraries']
        if entry.get('downloads', {}).get('artifact', {}).get('path')]
jars = [path for path in jars if path.is_file()]
runtime = [libraries / 'net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar',
           libraries / 'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar',
           libraries / 'net/minecraftforge/fmlcore/1.20.1-47.4.23/fmlcore-1.20.1-47.4.23.jar',
           libraries / 'net/minecraftforge/javafmllanguage/1.20.1-47.4.23/javafmllanguage-1.20.1-47.4.23.jar']
core = game / 'mods/immortal-公测V1.3.jar'
release = project / 'build/libs/immortal-序衡.0.3.22.jar'
classpath = os.pathsep.join(map(str,[release,core,*runtime,*jars]))
checks.run(Path('D:/java17/bin/javac.exe'),['-encoding','UTF-8','-proc:none','--release','17','-cp',classpath,'-d',classes,project/'tools/validation/OrderGuardRuntimeProbe.java'])
probe = out / 'orderguard-runtime-validation.jar'
with zipfile.ZipFile(probe,'w',zipfile.ZIP_DEFLATED) as jar:
    for path in sorted(classes.rglob('*.class')): jar.write(path,path.relative_to(classes).as_posix())
    jar.writestr('pack.mcmeta',json.dumps({'pack':{'pack_format':15,'description':'Disposable OrderGuard validation resources'}}))
    jar.writestr('META-INF/mods.toml','''modLoader="javafml"
loaderVersion="[47,)"
license="MIT"
[[mods]]
modId="orderguard_validation"
version="0.0.1"
displayName="OrderGuard Disposable World Validation"
[[dependencies.orderguard_validation]]
modId="orderguard"
mandatory=true
versionRange="[0.3.22,)"
ordering="AFTER"
side="BOTH"
''')
print('Developer-only probe:',probe)
