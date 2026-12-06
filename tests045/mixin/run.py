from pathlib import Path
import json, os, subprocess, sys, zipfile, shutil
P=Path(__file__).resolve().parents[2]; O=Path(__file__).resolve().parent/'out';O.mkdir(exist_ok=True)
base=P/'build/libs/immortal-序衡.0.4.4.jar'
args=(P/'build/hud-capabilities-044/javac.args').read_text('utf-8').splitlines();oldcp=args[4].strip('"').split(';');libs=oldcp[3:]
core1=Path('D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3/mods/immortal-公测V1.3.jar');core2=P.parents[2]/'mods/immortal-公测V1.3-hotfix1.jar'
mc=Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.23_mapped_official_1.20.1/forge-1.20.1-47.4.23_mapped_official_1.20.1.jar')
coremap=Path('D:/gradle-home/caches/forge_gradle/deobf_dependencies/runtimeModJars/immortal/公测V1.3-hotfix1_mapped_official_1.20.1/immortal-公测V1.3-hotfix1_mapped_official_1.20.1.jar')
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8');steps=[]
def run(name,cmd):
 r=subprocess.run(list(map(str,cmd)),cwd=P,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace');(O/(name+'.log')).write_text(r.stdout,'utf-8');steps.append(dict(name=name,code=r.returncode));print(name,r.returncode,flush=True)
 if r.returncode:raise RuntimeError(r.stdout[-8000:])
def compile(name,sources,cp):
 a=O/(name+'.args');a.write_text('\n'.join('"'+str(x).replace('\\','/')+'"' for x in ['-encoding','UTF-8','-proc:none','-cp',cp,'-d',O,*sources]),'utf-8');run(name,['D:/java17/bin/javac.exe','@'+str(a)])
try:
 cp=';'.join(map(str,[O,base,core2,*libs]));root=P/'src/main/java/com/immortaladdon/orderguard'
 compile('compile-api',[root/'debuff/HudAdapterPlugin.java',root/'debuff/HudCapabilities.java',root/'compat/ContentAdapterPlugin.java'],cp)
 compile('compile-pools',[root/'mixin/EquipmentContentMixin.java',root/'mixin/WeaponContentMixin.java',root/'mixin/ExplorationContentMixin.java'],';'.join(map(str,[O,mc,coremap,base,*libs])))
 compile('compile-dispatcher',[root/'mixin/FrameworkDispatcherMixin.java'],cp)
 for name in ['orderguard.mixins.json','orderguard-hud.mixins.json']:shutil.copy(P/'src/main/resources'/name,O/name)
 config=dict(required=True,minVersion='0.8.5',package='com.tearhpi.immortal.mixin',compatibilityLevel='JAVA_17',refmap='immortal.refmap.json',mixins=['MobMixin'],injectors={'defaultRequire':1});(O/'audit-core-hud.json').write_text(json.dumps(config),'utf-8')
 pool=dict(required=True,minVersion='0.8.5',package='com.immortaladdon.orderguard.mixin',plugin='com.immortaladdon.orderguard.compat.ContentAdapterPlugin',compatibilityLevel='JAVA_17',mixins=['EquipmentContentMixin','WeaponContentMixin','ExplorationContentMixin'],injectors={'defaultRequire':1});(O/'pool-fixture.json').write_text(json.dumps(pool),'utf-8')
 compile('compile-tests',[P/'tools/SelfMixinHarness.java',P/'tools/HudMixinHarness.java',O.parent/'JvmVerify.java',O.parent/'MixinCapabilityHarness.java',O.parent/'OptionalAdapterHarness.java'],cp)
 for label,core in [('public13',core1),('hotfix1',core2)]:
  runtime=';'.join(map(str,[O,base,core,*libs]));run(label+'-hud',['D:/java17/bin/java.exe','-cp',runtime,'HudMixinHarness',O/(label+'-hud-transformed')]);run(label+'-variants',['D:/java17/bin/java.exe','-cp',runtime,'MixinCapabilityHarness',str(core)])
 optional=dict(required=True,minVersion='0.8.5',package='com.immortaladdon.orderguard.mixin',plugin='com.immortaladdon.orderguard.compat.ContentAdapterPlugin',compatibilityLevel='JAVA_17',mixins=['FrameworkItemMixin','PlagueWandMixin','FrameworkCallbackMixin','FrameworkDispatcherMixin'],injectors={'defaultRequire':1});(O/'optional-fixture.json').write_text(json.dumps(optional),'utf-8')
 external=Path('D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3/mods');dlcs=[external/'immortal-dlc-framework.jar',external/'plague-3.0.0.jar']
 runtime=';'.join(map(str,[O,base,core2,*dlcs,*libs]));run('actual-optional',['D:/java17/bin/java.exe','-cp',runtime,'OptionalAdapterHarness','normal'])
 for variant in ['missing-path','missing-clear','concrete-callback','erased-concrete']:
  run('optional-'+variant,['D:/java17/bin/java.exe','-Xverify:all','-cp',runtime,'OptionalAdapterHarness',variant])
finally:(O/'summary.json').write_text(json.dumps(dict(status='PASS' if steps and all(s['code']==0 for s in steps) else 'FAIL',steps=steps),indent=2),'utf-8')
