"""Additional checks, preserving the preceding full run's evidence."""
from pathlib import Path
import json, os, subprocess, shutil
P=Path(__file__).resolve().parents[2];O=Path(__file__).resolve().parent/'out'
base=P/'build/libs/immortal-序衡.0.4.4.jar'
libs=(P/'build/hud-capabilities-044/javac.args').read_text('utf-8').splitlines()[4].strip('"').split(';')[3:]
cores=[('public13',Path('D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3/mods/immortal-公测V1.3.jar')),('hotfix1',P.parents[2]/'mods/immortal-公测V1.3-hotfix1.jar')]
external=Path('D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3/mods');dlcs=[external/'immortal-dlc-framework.jar',external/'plague-3.0.0.jar']
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8');steps=[]
def run(name,cmd):
 r=subprocess.run(list(map(str,cmd)),cwd=P,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace');(O/(name+'.log')).write_text(r.stdout,'utf-8');steps.append(dict(name=name,code=r.returncode));print(name,r.returncode,flush=True)
 if r.returncode:raise RuntimeError(r.stdout[-8000:])
try:
 cp=';'.join(map(str,[O,base,cores[1][1],*dlcs,*libs]))
 sources=[P/'src/main/java/com/immortaladdon/orderguard/compat/ContentAdapterPlugin.java',P/'src/main/java/com/immortaladdon/orderguard/mixin/FrameworkDispatcherMixin.java',P/'tools/SelfMixinHarness.java',O.parent/'JvmVerify.java',O.parent/'MixinCapabilityHarness.java',O.parent/'OptionalAdapterHarness.java']
 sources.extend(P/'src/main/java/com/immortaladdon/orderguard/content'/name for name in ['ContentCallbacks.java','ContentRuntimeCapabilities.java','ContentGate.java','ContentCapabilityCatalog.java','ContentIdentity.java','ContentOwners.java','ContentCategory.java','ContentState.java'])
 params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',O,*sources];argfile=O/'incremental.args';argfile.write_text('\n'.join('"'+str(v).replace('\\','/')+'"' for v in params),'utf-8')
 run('compile-incremental',['D:/java17/bin/javac.exe','@'+str(argfile)])
 config=json.loads((O/'optional-fixture.json').read_text('utf-8'));config['mixins']=['FrameworkItemMixin','PlagueWandMixin','FrameworkCallbackMixin','FrameworkDispatcherMixin'];(O/'optional-fixture.json').write_text(json.dumps(config),'utf-8')
 shutil.copy(P/'src/main/resources/orderguard.mixins.json',O/'orderguard.mixins.json')
 for label,core in cores:
  runtime=';'.join(map(str,[O,base,core,*libs]));run(label+'-jvm-pools',['D:/java17/bin/java.exe','-Xverify:all','-cp',runtime,'MixinCapabilityHarness',core])
 for variant in ['normal','missing-path','missing-clear','concrete-callback','erased-concrete']:
  run('optional-'+variant,['D:/java17/bin/java.exe','-Xverify:all','-cp',cp,'OptionalAdapterHarness',variant])
finally:(O/'incremental-summary.json').write_text(json.dumps(dict(status='PASS' if steps and all(s['code']==0 for s in steps) else 'FAIL',steps=steps),indent=2),'utf-8')
