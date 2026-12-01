"""Prove the new pass-through regression fails with the backed-up 0.3.8 handler."""
from pathlib import Path
import json
import os
import subprocess
import run_checks as checks

project, game = checks.PROJECT, checks.GAME
out = project/'build/audit-checks/self-before'
out.mkdir(parents=True, exist_ok=True)
libraries = game.parents[1]/'libraries'
version = json.loads((game/(game.name+'.json')).read_text(encoding='utf-8'))
jars = []
for library in version['libraries']:
    artifact = library.get('downloads', {}).get('artifact', {}).get('path')
    if artifact and (libraries/artifact).exists(): jars.append(libraries/artifact)
mapped = Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar')
cp = os.pathsep.join(map(str, [out, project/'build/audit-checks/config-classes', project/'build/audit-checks/enum',
                             project/'build/classes/java/main', project/'build/resources/main', project/'build/audit-checks/core-at.jar', mapped, *jars]))
source = game/'compat-audit/orderguard-self-compat-0.3.9/before-src/main/java/com/immortaladdon/orderguard/mixin/TalentContentMixin.java'
checks.run(Path('D:/java17/bin/javac.exe'), ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', out, source])
result = subprocess.run(['D:/java17/bin/java.exe', '-cp', cp, 'NewDlcHarness'], cwd=project,
                        env=dict(os.environ, JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'), capture_output=True)
text = result.stdout.decode('utf-8', errors='replace') + result.stderr.decode('utf-8', errors='replace')
(out/'before-failure.log').write_text(text, encoding='utf-8')
assert result.returncode != 0 and 'AssertionError: disabled manager preserves later DLC talent callbacks' in text, text[-2000:]
print('BEFORE REGRESSION CONFIRMED: 0.3.8 cancels talent RETURN even with manager disabled')
