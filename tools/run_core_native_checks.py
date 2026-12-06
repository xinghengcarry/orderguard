"""Real writable core tables, hash-independent baseline and old/new layout comparison."""
from pathlib import Path
import argparse,json,os,subprocess,zipfile
from core_input import GAME,PROJECT,sha256_file,describe_core,expected_class_keys

p=argparse.ArgumentParser(description=__doc__)
p.add_argument('--core',type=Path,action='append',required=True)
p.add_argument('--candidate',type=Path,required=True)
p.add_argument('--baseline',type=Path,required=True)
p.add_argument('--out',type=Path,required=True)
a=p.parse_args();out=a.out.resolve();out.mkdir(parents=True,exist_ok=True)
candidate=a.candidate.resolve(strict=True);baseline=a.baseline.resolve(strict=True);cores=[c.resolve(strict=True) for c in a.core]
libraries=GAME.parents[1]/'libraries';profile=json.loads((GAME/(GAME.name+'.json')).read_text('utf-8'))
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
jars.insert(0,libraries/'net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar')
mapped=Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar')
classes=out/'classes';classes.mkdir(exist_ok=True)
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
report={'status':'FAIL','scope':'real core tables; synthetic DLC additions; loader ownership fixture; no game lifecycle','candidateSha256':sha256_file(candidate),'cores':[describe_core(c) for c in cores],'steps':[]}
def cp(core,addon=candidate):return os.pathsep.join(map(str,[classes,addon,core,mapped,*jars]))
def run(label,cmd):
    r=subprocess.run(list(map(str,cmd)),cwd=PROJECT,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
    (out/(label+'.log')).write_text(r.stdout,'utf-8');report['steps'].append({'step':label,'returncode':r.returncode,'status':'PASS' if not r.returncode else 'FAIL'});print(label,'PASS' if not r.returncode else 'FAIL',flush=True)
    if r.returncode:raise RuntimeError(r.stdout[-6000:])
java='D:/java17/bin/java.exe'
try:
    sources=['PrepareCore','ForgeFixtureLauncher','ProfessionHarness','MultiCoreHarness','BoundaryHarness','LayoutEquivalenceHarness']
    params=['-encoding','UTF-8','-proc:none','-cp',cp(cores[0]),'-d',str(classes),*[str(PROJECT/'tools'/(s+'.java')) for s in sources]]
    arg=out/'javac.args';arg.write_text('\n'.join('"'+s.replace('\\','/')+'"' for s in params),'utf-8')
    run('compile',['D:/java17/bin/javac.exe','@'+str(arg)])
    for index,raw in enumerate(cores):
        label=f'core{index}';prepared=out/(label+'-at.jar')
        run(label+'-prepare',[java,'-cp',cp(raw),'PrepareCore',raw,prepared,PROJECT/'src/main/resources/META-INF/accesstransformer.cfg'])
        def launch(step,source,main,extra,addon=candidate):
            run(label+'-'+step,[java,'-Dorderguard.coreFixture='+str(source),'-cp',cp(prepared,addon),'ForgeFixtureLauncher',main,*extra])
        for scenario in ['normal','missing']:
            launch(scenario,raw,'MultiCoreHarness',['native-registration',scenario,out/(label+'-'+scenario)])
        patched=out/(label+'-hash-changed.jar')
        with zipfile.ZipFile(raw) as z,zipfile.ZipFile(patched,'w',zipfile.ZIP_DEFLATED) as target:
            # JVM class format permits archive bytes after the class structure; parser
            # behavior is independently covered by CoreNativeOrderHarness method edits.
            for entry in expected_class_keys():target.writestr(entry,z.read(entry)+b'changed-build-metadata')
        launch('hash-changed',patched,'MultiCoreHarness',['native-registration','patched',out/(label+'-patched')])
        paths=[]
        for version,addon in [('old',baseline),('new',candidate)]:
            target=out/(label+'-'+version+'-layouts.json');paths.append(target)
            launch(version+'-layouts',raw,'LayoutEquivalenceHarness',[target],addon)
        old,new=[json.loads(path.read_text('utf-8')) for path in paths]
        if old!=new:raise AssertionError('Actual layouts changed: '+label)
        report['steps'].append({'step':label+'-16-layouts-identical','status':'PASS','scenarios':len(new)})
        print(label+'-16-layouts-identical PASS',flush=True)
        launch('rollback',raw,'BoundaryHarness',['host-rollback',out/(label+'-rollback.json')])
    if sha256_file(candidate)!=report['candidateSha256']:raise RuntimeError('Candidate changed during checks')
    report['status']='PASS'
finally:(out/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
