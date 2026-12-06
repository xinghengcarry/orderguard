"""Additional execution evidence; never overwrites preceding successful check summaries."""
from pathlib import Path
import hashlib, json, os, subprocess, sys

P=Path(__file__).resolve().parents[2]
O=P/'build/dispatcher-execution-045'; O.mkdir(exist_ok=True)
classes=O/'classes'; classes.mkdir(exist_ok=True)
generated=O/'generated'; generated.mkdir(exist_ok=True)
base=P/'build/libs/immortal-序衡.0.4.4.jar'
external=Path('D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3/mods')
framework=external/'immortal-dlc-framework.jar'
core=P.parents[2]/'mods/immortal-公测V1.3-hotfix1.jar'
libs=(P/'build/hud-capabilities-044/javac.args').read_text('utf-8').splitlines()[4].strip('"').split(';')[3:]
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
sources=[]; steps=[]
def fixture(name,text):
    path=generated/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(text,'utf-8');sources.append(path)
def run(name,cmd):
    result=subprocess.run(list(map(str,cmd)),cwd=P,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
    (O/(name+'.log')).write_text(result.stdout,'utf-8');steps.append(dict(name=name,code=result.returncode));print(name,result.returncode,flush=True)
    if result.returncode:raise RuntimeError(result.stdout[-10000:])
fixture('net/minecraft/world/entity/LivingEntity.java','package net.minecraft.world.entity; public class LivingEntity {}')
fixture('net/minecraft/server/level/ServerPlayer.java','package net.minecraft.server.level; public class ServerPlayer extends net.minecraft.world.entity.LivingEntity {}')
fixture('net/minecraft/server/MinecraftServer.java','package net.minecraft.server; public class MinecraftServer {}')
fixture('net/minecraftforge/event/entity/living/LivingHealEvent.java','''package net.minecraftforge.event.entity.living;
public class LivingHealEvent { private float amount; public LivingHealEvent(float amount){this.amount=amount;}
public net.minecraft.world.entity.LivingEntity getEntity(){return new net.minecraft.world.entity.LivingEntity();}
public float getAmount(){return amount;}public void setAmount(float amount){this.amount=amount;} }''')
fixture('com/immortaladdon/orderguard/content/DcrAccess.java','''package com.immortaladdon.orderguard.content;
public class DcrAccess { public static ContentState current=ContentState.parse(""); public static ContentState state(){return current;} }''')
fixture('com/immortaldlc/core/Log.java','package com.immortaldlc.core;public class Log {public static org.slf4j.Logger LOGGER;}')
fixture('com/immortaldlc/core/PackState.java','package com.immortaldlc.core;public class PackState {public static boolean enabled(String name){return true;}}')
fixture('com/immortaldlc/fanren/DispatchProbe.java','''package com.immortaldlc.fanren;
public class DispatchProbe implements com.immortaldlc.core.DlcEvents.Tick,com.immortaldlc.core.DlcEvents.RunEnd,
com.immortaldlc.core.DlcEvents.EntityHeal,com.immortaldlc.api.DlcManaListener {
public int ticks,mana,heals,cleanups;public boolean fail;
public void onTick(net.minecraft.server.level.ServerPlayer player){if(fail)throw new IllegalStateException("ordinary tick fault");ticks++;}
public void onRunEnd(net.minecraft.server.MinecraftServer server){cleanups++;}
public float onEntityHeal(net.minecraft.world.entity.LivingEntity entity,float amount){heals++;return amount+2;}
public void onManaSpent(net.minecraft.server.level.ServerPlayer player,int amount){if(fail)throw new IllegalStateException("ordinary mana fault");mana+=amount;}}
''')
fixture('validation/UnmanagedProbe.java','''package validation;
public class UnmanagedProbe implements com.immortaldlc.core.DlcEvents.Tick {public int ticks;public boolean fail;
public void onTick(net.minecraft.server.level.ServerPlayer player){if(fail)throw new IllegalStateException("ordinary unrelated fault");ticks++;}}''')
fixture('validation/DamageCallback.java','package validation;public interface DamageCallback {boolean onDamagePre();}')
fixture('com/immortaldlc/fanren/DamageProbe.java','''package com.immortaldlc.fanren;
public class DamageProbe implements validation.DamageCallback {public int calls;public boolean onDamagePre(){calls++;return false;}}''')
fixture('validation/HiddenBase.java','package validation;interface HiddenTag {} public class HiddenBase implements HiddenTag {}')
fixture('com/immortaldlc/fanren/ProxyFailureProbe.java','''package com.immortaldlc.fanren;
interface HiddenLocal {} public class ProxyFailureProbe extends validation.HiddenBase implements HiddenLocal,
com.immortaldlc.core.DlcEvents.Tick,com.immortaldlc.core.DlcEvents.RunEnd,
com.immortaldlc.core.DlcEvents.EntityHeal,com.immortaldlc.api.DlcManaListener {
public int ticks,mana,heals,cleanups;public boolean fail;
public void onTick(net.minecraft.server.level.ServerPlayer player){if(fail)throw new IllegalStateException("ordinary tick fault");ticks++;}
public void onRunEnd(net.minecraft.server.MinecraftServer server){cleanups++;}
public float onEntityHeal(net.minecraft.world.entity.LivingEntity entity,float amount){heals++;return amount+2;}
public void onManaSpent(net.minecraft.server.level.ServerPlayer player,int amount){if(fail)throw new IllegalStateException("ordinary mana fault");mana+=amount;}}''')
root=P/'src/main/java/com/immortaladdon/orderguard'
sources.extend(root/'content'/name for name in ['ContentCallbacks.java','ContentCategory.java','ContentState.java','ContentIdentity.java','ContentCapabilityCatalog.java','ContentOwners.java','ContentRuntimeCapabilities.java'])
sources.extend([root/'compat/ContentAdapterPlugin.java',root/'mixin/FrameworkDispatcherMixin.java',root/'mixin/FrameworkCallbackMixin.java',P/'tools/SelfMixinHarness.java',Path(__file__).parent/'DispatcherExecutionHarness.java',Path(__file__).parent/'DispatcherPostMutationHarness.java'])
cp=';'.join(map(str,[classes,P/'tests045/mixin/out',P/'build/content-boundary-045-dispatch/classes',base,core,framework,*libs]))
variants=sys.argv[1:] or ['normal','erased-concrete','concrete-mana','runtime-proxy-failure','public-erased','post-mutation']
try:
    argfile=O/'compile.args';argfile.write_text('\n'.join('"'+str(value).replace('\\','/')+'"' for value in ['-encoding','UTF-8','-proc:none','-cp',cp,'-d',classes,*sources]),'utf-8')
    run('compile',['D:/java17/bin/javac.exe','@'+str(argfile)])
    config=json.dumps(dict(required=True,minVersion='0.8.5',package='com.immortaladdon.orderguard.mixin',plugin='com.immortaladdon.orderguard.compat.ContentAdapterPlugin',compatibilityLevel='JAVA_17',mixins=['FrameworkCallbackMixin','FrameworkDispatcherMixin'],injectors={'defaultRequire':1}))
    (classes/'dispatcher-execution.json').write_text(config,'utf-8')
    (classes/'orderguard.mixins.json').write_text(config,'utf-8')
    for variant in variants:
        run(variant,['D:/java17/bin/java.exe','-Xverify:all','-cp',cp,'DispatcherPostMutationHarness'] if variant=='post-mutation' else ['D:/java17/bin/java.exe','-Xverify:all','-cp',cp,'DispatcherExecutionHarness',variant,O/(variant+'-full-transformed')])
finally:
    summary='summary.json' if not sys.argv[1:] else 'summary-'+'-'.join(variants)+'.json'
    (O/summary).write_text(json.dumps(dict(status='PASS' if len(steps)==1+len(variants) and all(step['code']==0 for step in steps) else 'FAIL',scope='Actual Mixin-transformed dispatcher/accessor method bodies executed in JVM with isolated MC/DCR/logger ports. Unrelated methods, fields and static initialization projected away only after transformation. No Forge startup, game, world, or disk persistence.',java='D:/java17/bin/java.exe -Xverify:all',framework=dict(path=str(framework),sha256=hashlib.sha256(framework.read_bytes()).hexdigest()),sources=[dict(path=str(path),sha256=hashlib.sha256(path.read_bytes()).hexdigest()) for path in sources],steps=steps),ensure_ascii=False,indent=2),'utf-8')
