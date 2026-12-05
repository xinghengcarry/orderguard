"""Transform actual core/candidate HUD classes and run bounded protocol tests."""
from pathlib import Path
import argparse, json, os, re, subprocess
from core_input import GAME, PROJECT, DEFAULT_CORE, sha256_file, describe_core
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--core',type=Path,default=DEFAULT_CORE)
parser.add_argument('--candidate',type=Path)
parser.add_argument('--out',type=Path,default=PROJECT/'build/hud-checks')
args=parser.parse_args()
core=args.core.resolve(strict=True)
version=re.search(r'^mod_version=(.+)$',(PROJECT/'gradle.properties').read_text('utf-8'),re.M).group(1)
release=(args.candidate or PROJECT/f'build/libs/immortal-序衡.{version}.jar').resolve(strict=True)
out=args.out.resolve()
out.mkdir(parents=True,exist_ok=True)
libraries=GAME.parents[1]/'libraries'
profile=json.loads((GAME/(GAME.name+'.json')).read_text(encoding='utf-8'))
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
runtime=[libraries/'net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar',libraries/'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar']
classpath=list(dict.fromkeys([out,release,core,*runtime,*jars]))
cp=os.pathsep.join(map(str,classpath))
config={'required':True,'minVersion':'0.8.5','package':'com.tearhpi.immortal.mixin','compatibilityLevel':'JAVA_17','refmap':'immortal.refmap.json','mixins':['MobMixin'],'injectors':{'defaultRequire':1}}
(out/'audit-core-hud.json').write_text(json.dumps(config))
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(out),*[str(PROJECT/'tools'/name) for name in ['SelfMixinHarness.java','HudMixinHarness.java','HudContractHarness.java','HudGateHarness.java','HudForgeReadHarness.java']]]
arg=out/'javac.args';arg.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),encoding='utf-8')
contract=out/'frozen-contract.json'
# Read from the candidate being tested, never a newer working-tree manifest.
import zipfile
with zipfile.ZipFile(release) as jar:contract.write_bytes(jar.read('data/orderguard/hud-public13-contract.json'))
fixtures=out/'fixtures'
commands=[('compile',['D:/java17/bin/javac.exe','@'+str(arg)],True),
 ('actual-mixin',['D:/java17/bin/java.exe','-cp',cp,'HudMixinHarness',str(out/'transformed')],True),
 ('hud-protocol',['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.HudContractHarness'],True),
 ('gate-mutations',['D:/java17/bin/java.exe','-cp',cp,'HudGateHarness','test',str(core),str(contract),str(fixtures)],True)]
for variant in ['equivalent','missing-getter','new-writer','changed-wire-key','changed-injection','changed-unrelated-injection','changed-cache','changed-marks']:
 fixture_cp=os.pathsep.join(map(str,[fixtures/variant,*classpath]))
 commands.append(('gate-'+variant,['D:/java17/bin/java.exe','-cp',fixture_cp,'HudGateHarness','probe'],variant=='equivalent'))
equivalent_cp=os.pathsep.join(map(str,[fixtures/'equivalent',*classpath]))
commands.append(('equivalent-mixin',['D:/java17/bin/java.exe','-cp',equivalent_cp,'HudMixinHarness',str(out/'equivalent-transformed')],True))
for java in [17,21]:
 commands.append((f'forge-read-java{java}',[f'D:/java{java}/bin/java.exe','--add-opens','java.base/java.lang.invoke=ALL-UNNAMED','--add-exports','java.base/sun.security.util=ALL-UNNAMED','-cp',cp,'HudForgeReadHarness',str(core),str(release)],True))
shadow=fixtures/'shadow-resources'
shadow_cp=os.pathsep.join(map(str,[shadow,*classpath]))
for label,selected_core,accept in [('resource-shadow',core,True),('equivalent',fixtures/'forge-equivalent.jar',True),('changed-injection',fixtures/'forge-changed-injection.jar',False)]:
 commands.append(('forge-'+label,['D:/java17/bin/java.exe','--add-opens','java.base/java.lang.invoke=ALL-UNNAMED','--add-exports','java.base/sun.security.util=ALL-UNNAMED','-cp',shadow_cp,'HudForgeReadHarness',str(selected_core),str(release)],accept))
report={'candidate':str(release),'candidateSha256':sha256_file(release),'core':describe_core(core,require_supported=True),'status':'FAIL','steps':[]}
try:
 for label,cmd,should_pass in commands:
  proc=subprocess.run(cmd,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
  (out/f'{label}.log').write_text(proc.stdout,encoding='utf-8')
  ok=(proc.returncode==0)==should_pass
  if not should_pass:ok=ok and '[OGHUD-COMPAT] REJECT' in proc.stdout and 'HUD contract incompatible:' in proc.stdout
  print(f'{label}: {"PASS" if ok else "FAIL"} (exit {proc.returncode}, expected {"accept" if should_pass else "reject"})',flush=True)
  report['steps'].append({'step':label,'returncode':proc.returncode,'expectedAccept':should_pass,'status':'PASS' if ok else 'FAIL'})
  if not ok:
   print(proc.stdout,flush=True)
   raise RuntimeError('HUD check failed: '+label)
  if label=='gate-mutations':
   # Minimal archive fixtures exercise real Forge file lookup, not gameplay or snapshots.
   with zipfile.ZipFile(core) as original:
    for variant in ['equivalent','changed-injection']:
     with zipfile.ZipFile(fixtures/f'forge-{variant}.jar','w',zipfile.ZIP_DEFLATED) as target:
      for name in ['META-INF/MANIFEST.MF','META-INF/mods.toml',*json.loads(contract.read_text('utf-8'))['classes']]:
       changed=fixtures/variant/name
       target.writestr(name,changed.read_bytes() if changed.is_file() else original.read(name))
   for name in ['hud-hotfix1.json','hud-public13-contract.json']:
    poison=shadow/'data/orderguard'/name;poison.parent.mkdir(parents=True,exist_ok=True);poison.write_text('{}')
 if sha256_file(release)!=report['candidateSha256'] or sha256_file(core)!=report['core']['sha256']:raise RuntimeError('Inputs changed during checks')
 report['status']='PASS'
finally:(out/'summary.json').write_text(json.dumps(report,indent=2))
