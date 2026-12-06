"""Compile production native parser and per-table baseline in isolation; never launch Minecraft."""
from pathlib import Path
import argparse, os, json, subprocess, hashlib
p=argparse.ArgumentParser();p.add_argument('--core',type=Path,required=True);p.add_argument('--out',type=Path,required=True);a=p.parse_args()
project=Path(__file__).resolve().parents[1];out=a.out.resolve();out.mkdir(parents=True,exist_ok=True)
libs=Path('D:/mc/.minecraft/libraries')
jars=[libs/f'org/ow2/asm/{n}/9.7.1/{n}-9.7.1.jar' for n in ('asm','asm-tree','asm-analysis')]+[libs/'com/google/code/gson/gson/2.10/gson-2.10.jar']
candidate=project.parent.parent/'交付/序衡-0.4.4-移除核心哈希门禁-20261206/immortal-序衡.0.4.4.jar'
stub=out/'stubs/com/immortaladdon/orderguard';stub.mkdir(parents=True,exist_ok=True)
(stub/'OrderGuardMod.java').write_text('package com.immortaladdon.orderguard; public class OrderGuardMod {public static final Log LOG=new Log(); public static class Log { public void info(String s,Object...a){} public void error(String s,Object...a){} }}','utf-8')
(stub/'core').mkdir(exist_ok=True)
(stub/'core/ForgeCoreSource.java').write_text('''package com.immortaladdon.orderguard.core; public class ForgeCoreSource {
 public static Source loadedFile(){return new Source();} public static class Source {
 public java.nio.file.Path getFilePath(){return java.nio.file.Path.of(System.getProperty("fixture.raw"));}
 public java.nio.file.Path findResource(String...s){java.nio.file.Path p=getFilePath();for(String v:s)p=p.resolve(v);return p;}}}''','utf-8')
cp=os.pathsep.join(map(str,[out,project/'src/main/resources',candidate,*jars]))
sources=[project/'src/main/java/com/immortaladdon/orderguard'/s for s in ['core/CoreNativeOrder.java','core/CoreProfiles.java','table/Baseline.java']]+[stub/'OrderGuardMod.java',stub/'core/ForgeCoreSource.java',*[project/'tools'/name for name in ['NativeCompatibilityHarness.java','NativeMutationHarness.java','IntegrationReview045Native.java']]]
params=['-encoding','UTF-8','-proc:none','--release','17','-cp',cp,'-d',str(out),*map(str,sources)]
arg=out/'javac.args';arg.write_text('\n'.join('"'+v.replace('\\','/')+'"' for v in params),'utf-8')
report={'scope':'Production raw parser and Baseline with fixture Forge file binding/logger; actual core archive bytes; no game lifecycle','core':str(a.core.resolve()),'coreSha256':hashlib.sha256(a.core.read_bytes()).hexdigest(),'steps':[]}
steps=[('compile',['D:/java17/bin/javac.exe','@'+str(arg)]),('native-parser',['D:/java17/bin/java.exe','-cp',cp,'NativeCompatibilityHarness',str(a.core.resolve()),str(out/'raw')]),('native-mutations',['D:/java17/bin/java.exe','-cp',cp,'NativeMutationHarness']),('review-swap',['D:/java17/bin/java.exe','-cp',cp,'IntegrationReview045Native'])]
for label,cmd in steps:
 r=subprocess.run(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace',env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'))
 (out/(label+'.log')).write_text(r.stdout,'utf-8');print(r.stdout)
 report['steps'].append({'step':label,'returncode':r.returncode})
 if r.returncode:break
report['status']='PASS' if len(report['steps'])==len(steps) and all(s['returncode']==0 for s in report['steps']) else 'FAIL'
(out/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
raise SystemExit(0 if report['status']=='PASS' else 1)
