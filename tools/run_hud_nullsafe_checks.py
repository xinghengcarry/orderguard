"""HUD capability checks against the actual core and compatible implementation changes."""
from pathlib import Path
import argparse, json, os, subprocess, zipfile
from core_input import GAME, PROJECT, describe_core, sha256_file

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--core',type=Path,required=True)
parser.add_argument('--candidate',type=Path,required=True)
parser.add_argument('--baseline',type=Path,required=True)
parser.add_argument('--out',type=Path,required=True)
args=parser.parse_args()
core=args.core.resolve(strict=True);candidate=args.candidate.resolve(strict=True);baseline=args.baseline.resolve(strict=True)
out=args.out.resolve();out.mkdir(parents=True,exist_ok=True)
libraries=GAME.parents[1]/'libraries'
profile=json.loads((GAME/(GAME.name+'.json')).read_text('utf-8'))
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
runtime=[libraries/'net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar',libraries/'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar']
classpath=list(dict.fromkeys([out,candidate,core,*runtime,*jars]));cp=os.pathsep.join(map(str,classpath))
config={'required':True,'minVersion':'0.8.5','package':'com.tearhpi.immortal.mixin','compatibilityLevel':'JAVA_17','refmap':'immortal.refmap.json','mixins':['MobMixin'],'injectors':{'defaultRequire':1}}
(out/'audit-core-hud.json').write_text(json.dumps(config),'utf-8')
with zipfile.ZipFile(candidate) as z:(out/'frozen-contract.json').write_bytes(z.read('data/orderguard/hud-public13-contract.json'))
sources=['SelfMixinHarness.java','HudMixinHarness.java','HudContractHarness.java','HudGateHarness.java','HudForgeReadHarness.java','HudNullSafeHarness.java','CoreNativeOrderHarness.java']
params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(out),*[str(PROJECT/'tools'/n) for n in sources]]
argfile=out/'javac.args';argfile.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),'utf-8')
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
report={'status':'FAIL','scope':'offline real Mixin and real Forge resource lookup; no game lifecycle','candidate':str(candidate),'candidateSha256':sha256_file(candidate),'core':describe_core(core,require_supported=True),'baselineSha256':sha256_file(baseline),'steps':[]}
def run(label,cmd,accept=True):
    proc=subprocess.run(list(map(str,cmd)),env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
    (out/(label+'.log')).write_text(proc.stdout,'utf-8')
    ok=(proc.returncode==0)==accept
    if not accept:ok=ok and ('[OGHUD-COMPAT] REJECT' in proc.stdout or '[OGHUD-COMPAT] UNSUPPORTED_API' in proc.stdout)
    report['steps'].append({'step':label,'expectedAccept':accept,'returncode':proc.returncode,'status':'PASS' if ok else 'FAIL'})
    print(label,'PASS' if ok else 'FAIL',flush=True)
    if not ok:raise RuntimeError(proc.stdout)
def forge(java,selected,addon=candidate):
    selected_cp=os.pathsep.join(map(str,[out,addon,core,*runtime,*jars]))
    return [f'D:/java{java}/bin/java.exe','--add-opens','java.base/java.lang.invoke=ALL-UNNAMED','--add-exports','java.base/sun.security.util=ALL-UNNAMED','-cp',selected_cp,'HudForgeReadHarness',selected,addon]
try:
    run('compile',['D:/java17/bin/javac.exe','@'+str(argfile)])
    run('known-variant-and-fixtures',['D:/java17/bin/java.exe','-cp',cp,'HudNullSafeHarness',core,out/'frozen-contract.json',out/'fixtures'])
    run('core-native-order',['D:/java17/bin/java.exe','-cp',cp,'CoreNativeOrderHarness',core])
    run('old-043-rejection',forge(17,core,baseline),False)
    for java in [17,21,25]:
        run(f'forge-java{java}',forge(java,core))
        run(f'actual-mixin-java{java}',[f'D:/java{java}/bin/java.exe','-cp',cp,'HudMixinHarness',out/f'transformed-java{java}'])
    run('hud-protocol',['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.HudContractHarness'])
    for variant in ['debug','unrelated-body','changed-key','changed-injection','duplicate-helper-call','changed-field','changed-helper','helper-initializer','missing-helper','changed-cache']:
        run('variant-'+variant,forge(17,out/'fixtures'/(variant+'.jar')),variant not in ['changed-field','changed-cache'])
    if sha256_file(core)!=report['core']['sha256'] or sha256_file(candidate)!=report['candidateSha256']:raise RuntimeError('Input changed during checks')
    report['status']='PASS'
finally:
    (out/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
