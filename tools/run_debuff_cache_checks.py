"""Isolated compile of owned cache sources; overlay a fixed release without global build."""
from pathlib import Path
import argparse, json, os, subprocess, zipfile
from core_input import GAME

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--unit-only',action='store_true',help='Run changed JVM migration assertions without replacing existing integration evidence')
options=parser.parse_args()
project=Path(__file__).resolve().parents[1]
out=project/'build/debuff-cache-045'
out.mkdir(parents=True,exist_ok=True)
base=project/'build/libs/immortal-序衡.0.4.4.jar'
old=json.loads((project/'build/debuff-0.4.3-actual-cataclysm/summary.json').read_text('utf-8'))
fixture=project/'build/debuff-0.4.3-actual-cataclysm/fixture-classes'
if not fixture.exists():raise RuntimeError('Actual-combination fixture classes missing')
libraries=Path('D:/mc/.minecraft/libraries')
asm=[libraries/'org/ow2/asm'/name/'9.5'/f'{name}-9.5.jar' for name in ['asm','asm-tree']]
forge=sorted(libraries.rglob('forge-1.20.1-47.4.23-universal.jar'))
profile=json.loads((GAME/(GAME.name+'.json')).read_text('utf-8'))
deps=asm+forge+[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
deps.insert(0,libraries/'net/minecraftforge/fmlcore/1.20.1-47.4.23/fmlcore-1.20.1-47.4.23.jar')
classes=out/('unit-classes' if options.unit_only else 'classes');classes.mkdir(exist_ok=True)
source=project/'src/main/java/com/immortaladdon/orderguard/debuff'
files=[source/n for n in ['OrdinalRepairPlan.java','DebuffOrdinalRepair.java','DebuffCacheMigration.java']]+[project/'tools/DebuffOrdinalHarness.java',project/'tools/DebuffCacheHarness.java']
cp=os.pathsep.join(map(str,[fixture,base,*dict.fromkeys(deps)]))
params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(classes),*map(str,files)]
args=out/'javac.args';args.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),'utf-8')
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
def run(label,cmd):
    r=subprocess.run(cmd,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
    (out/(label+'.log')).write_text(r.stdout,'utf-8');print(label,r.returncode,flush=True)
    if r.returncode:print(r.stdout);r.check_returncode()
run('compile',['D:/java17/bin/javac.exe','@'+str(args)])
overlay=out/('unit-cache-overlay.jar' if options.unit_only else 'cache-overlay.jar')
with zipfile.ZipFile(base) as original,zipfile.ZipFile(overlay,'w',zipfile.ZIP_DEFLATED) as dest:
    updates={p.relative_to(classes).as_posix():p.read_bytes() for p in classes.rglob('*.class')}
    for name in original.namelist():
        if name not in updates:dest.writestr(name,original.read(name))
    for name,data in updates.items():dest.writestr(name,data)
runtime=os.pathsep.join(map(str,[classes,fixture,base,*asm]))
for java in [17,21]:
    for harness in ['DebuffOrdinalHarness','DebuffCacheHarness']:
        run(harness+'-'+str(java),[f'D:/java{java}/bin/java.exe','-cp',runtime,'com.immortaladdon.orderguard.debuff.'+harness])
if options.unit_only:
    (out/'unit-summary.json').write_text(json.dumps({'status':'PASS','scope':'owned-source overlay compile and Java17/21 JVM cache assertions only; prior integration results retained','overlay':str(overlay)},ensure_ascii=False,indent=2),'utf-8')
    raise SystemExit(0)
run('integration',['python',str(project/'tools/run_debuff_ordinal_checks.py'),'--candidate',str(overlay),'--core',old['core']['path'],'--out',str(out/'actual-integration'),'--inventor',old['inventor'],'--cataclysm',old['cataclysm'],'--file-layout','forge-jij-deep','--skip-planner','--cases','repair','fresh-mob','occupied-switch','live-enummap','live-enumset','empty-collections','native-collections','unmarked-collections','unmarked-ambiguous','verify-rollback','inventor-actual-cataclysm'])
for holder in ['unrelated','related','absent']:
    run('malformed-'+holder,['python',str(project/'tools/run_debuff_ordinal_checks.py'),'--candidate',str(overlay),'--core',old['core']['path'],'--out',str(out/('malformed-'+holder)),'--file-layout','forge-jij-deep','--skip-planner','--malformed-holder',holder,'--cases','native-collections','live-enummap'])
(out/'summary.json').write_text(json.dumps({'status':'PASS','scope':'owned-source overlay compile, Java17/21 JVM cache migration and actual inventor/cataclysm nested Forge resources; no game','overlay':str(overlay)},ensure_ascii=False,indent=2),'utf-8')
