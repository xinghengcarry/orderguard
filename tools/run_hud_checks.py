"""Transform actual core/candidate HUD classes and run bounded protocol tests."""
from pathlib import Path
import json, os, subprocess, zipfile
from core_input import GAME, PROJECT, DEFAULT_CORE, sha256_file
out=PROJECT/'build/hud-checks'
out.mkdir(parents=True,exist_ok=True)
release=PROJECT/'build/libs/immortal-序衡.0.4.0.jar'
libraries=GAME.parents[1]/'libraries'
profile=json.loads((GAME/(GAME.name+'.json')).read_text(encoding='utf-8'))
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
runtime=[libraries/'net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar',libraries/'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar']
cp=os.pathsep.join(str(p) for p in dict.fromkeys([out,release,DEFAULT_CORE,*runtime,*jars]))
config={'required':True,'minVersion':'0.8.5','package':'com.tearhpi.immortal.mixin','compatibilityLevel':'JAVA_17','refmap':'immortal.refmap.json','mixins':['MobMixin'],'injectors':{'defaultRequire':1}}
(out/'audit-core-hud.json').write_text(json.dumps(config))
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(out),str(PROJECT/'tools/SelfMixinHarness.java'),str(PROJECT/'tools/HudMixinHarness.java'),str(PROJECT/'tools/HudContractHarness.java')]
arg=out/'javac.args';arg.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),encoding='utf-8')
commands=[['D:/java17/bin/javac.exe','@'+str(arg)],['D:/java17/bin/java.exe','-cp',cp,'HudMixinHarness',str(out/'transformed')],['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.HudContractHarness']]
report={'candidateSha256':sha256_file(release),'coreSha256':sha256_file(DEFAULT_CORE),'status':'FAIL','steps':[]}
try:
 for i,cmd in enumerate(commands):
  proc=subprocess.run(cmd,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
  (out/f'step-{i}.log').write_text(proc.stdout,encoding='utf-8');print(proc.stdout,flush=True)
  report['steps'].append({'step':i,'returncode':proc.returncode})
  if proc.returncode:raise RuntimeError('HUD check failed')
 report['status']='PASS'
finally:(out/'summary.json').write_text(json.dumps(report,indent=2))
