"""Extend verified combined-channel fixtures with actual production PLAY dispatcher recovery."""
from pathlib import Path
import json, os, subprocess, hashlib, re
PROJECT=Path(__file__).resolve().parents[2]
OUT=PROJECT/'build/audit-checks/hud045-network';OUT.mkdir(parents=True,exist_ok=True)
combined=PROJECT/'build/audit-checks/layout-hud-interleaved'
summary=json.loads((combined/'summary.json').read_text('utf-8'))
if summary['status']!='PASS':raise ValueError('Combined source fixture must pass first')
params=[line.strip('"') for line in (combined/'javac-args.txt').read_text('utf-8').splitlines()]
base_cp=params[params.index('-cp')+1];classes=OUT/'classes';classes.mkdir(exist_ok=True)
cp=os.pathsep.join([str(classes),str(combined/'forge-fixture'),base_cp])
port=OUT/'ports/com/immortaladdon/orderguard/debuff/DebuffSnapshot.java';port.parent.mkdir(parents=True,exist_ok=True)
original=(combined/'ports/com/immortaladdon/orderguard/debuff/DebuffSnapshot.java').read_text('utf-8')
port.write_text(original.replace('public final class DebuffSnapshot {','public final class DebuffSnapshot {public static boolean failBind;').replace('return new DebuffSnapshot(c,m);','if(failBind)throw new IllegalStateException("injected missing effect binding");return new DebuffSnapshot(c,m);'),'utf-8')
src=PROJECT/'src/main/java/com/immortaladdon/orderguard'
production=[src/'debuff/DebuffNetwork.java',src/'debuff/DebuffContract.java',src/'net/LoginQueryOwnership.java']
sources=[*production,port,PROJECT/'tools/hud045/NetworkHarness.java',PROJECT/'tools/HudContractHarness.java']
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
report={'status':'FAIL','scope':'REAL_FORGE_PLAY_CHANNEL_CODEC_DISPATCHER_CONTEXT_QUEUE_WITH_ISOLATED_DICTIONARY_BIND_PORT','production':[{'path':str(p),'sha256':sha(p)} for p in production], 'combinedFixture':{'summary':str(combined/'summary.json'),'sha256':sha(combined/'summary.json'),'javacArgsSha256':sha(combined/'javac-args.txt')},'bindingPort':{'path':str(port),'sha256':sha(port)}, 'steps':[],'limitations':['Registry capture/binding and cache repair are explicit ports shared with combined login harness. Actual Snapshot/Safety/Hud/Presentation/render callback verified separately.','Client render and connection owner are ports; Forge NetworkInstance, actual SimpleChannel codecs, Context and native custom payload packets execute.','No game/world/socket or multiplayer acceptance.']}
arg=OUT/'javac.args';arg.write_text('\n'.join('"'+str(p).replace('\\','/')+'"' for p in ['-encoding','UTF-8','-proc:none','-cp',cp,'-d',classes,*sources]),'utf-8')
try:
 for label,command in [('compile',['D:/java17/bin/javac.exe','@'+str(arg)]),('network',['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.NetworkHarness']),('contract',['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.HudContractHarness'])]:
  p=subprocess.run(command,capture_output=True,text=True,encoding='utf-8',errors='replace',env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'))
  total=re.search(r'HUD CONTRACT PASS: (\d+) assertions',p.stdout)
  (OUT/(label+'.log')).write_text(p.stdout+p.stderr,'utf-8');report['steps'].append({'name':label,'returncode':p.returncode,'checks':int(total.group(1)) if total else p.stdout.count('PASS ')})
  print(label,p.returncode,flush=True)
  if p.returncode:raise RuntimeError((p.stdout+p.stderr)[-6500:])
 if any(sha(Path(p['path']))!=p['sha256'] for p in report['production']):raise RuntimeError('Production inputs changed')
 report['status']='PASS'
finally:(OUT/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
