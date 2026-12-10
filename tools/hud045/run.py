"""Production HUD recovery with isolated game/network/cache ownership ports; no game or world."""
from pathlib import Path
import argparse
import os, json, subprocess, hashlib
PROJECT = Path(__file__).resolve().parents[2]
OUT = PROJECT / 'build/audit-checks/hud045'
OUT.mkdir(parents=True, exist_ok=True)
PORTS = {
'com/immortaladdon/orderguard/OrderGuardMod.java': '''package com.immortaladdon.orderguard;
public class OrderGuardMod {public static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();public static final OrderGuardConfig CONFIG=new OrderGuardConfig();public static OrderGuardConfig config(){return CONFIG;}}
''',
'com/immortaladdon/orderguard/OrderGuardConfig.java': '''package com.immortaladdon.orderguard;public class OrderGuardConfig {public boolean debuffDisplaySort=true;public java.util.List<String> debuffDisplayOrder=java.util.List.of("fixture:b","fixture:a");public java.util.List<String> debuffGroupOrder=java.util.List.of();}
''',
'com/immortaladdon/orderguard/mixin/hud/HudTexturesAccessor.java': '''package com.immortaladdon.orderguard.mixin.hud;public class HudTexturesAccessor {
static net.minecraft.resources.ResourceLocation[] textures=new net.minecraft.resources.ResourceLocation[0];
public static net.minecraft.resources.ResourceLocation[] orderguard$textures(){return textures;}
public static void orderguard$textures(net.minecraft.resources.ResourceLocation[] next){textures=next;}
public static com.tearhpi.immortal.effect.DebuffType[] orderguard$types(){return com.tearhpi.immortal.effect.DebuffType.values();}}
''',
'net/minecraft/client/Minecraft.java': '''package net.minecraft.client;public class Minecraft {private static final Minecraft INSTANCE=new Minecraft();public static Minecraft getInstance(){return INSTANCE;}
public static class Player {public final java.util.List<String> messages=new java.util.ArrayList<>();public void displayClientMessage(net.minecraft.network.chat.Component message,boolean actionbar){messages.add(message.getString());}}
public static class Resources {public java.util.Optional<Object> getResource(net.minecraft.resources.ResourceLocation location){return java.util.Optional.of(location);}}
public final Player player=new Player();private final Resources resources=new Resources();public Resources getResourceManager(){return resources;}}
''',
'net/minecraft/client/gui/Font.java': '''package net.minecraft.client.gui;public class Font {public int width(String text){return text.length()*6;}}
''',
'com/tearhpi/immortal/entity/mob/_ImmortalMob.java': '''package com.tearhpi.immortal.entity.mob;public interface _ImmortalMob {}
''',
'com/immortaladdon/orderguard/debuff/DebuffOrdinalRepair.java': '''package com.immortaladdon.orderguard.debuff;
public class DebuffOrdinalRepair {public static int calls;public static boolean fail;public static void prepare(){calls++;if(fail)throw new IllegalStateException("cache migration failed");for(int i=0;i<com.tearhpi.immortal.effect.DebuffType.values().length;i++)com.tearhpi.immortal.effect.DebuffType.values()[i].ordinal=i;}}
''',
'com/immortaladdon/orderguard/debuff/DebuffNetwork.java': '''package com.immortaladdon.orderguard.debuff;
public class DebuffNetwork {
 public record Client(java.util.UUID generation,DebuffSnapshot snapshot,long revision){}
 public static Client current;public static String issue;public static int requests,changes,statusReady,statusFailed;
 public static boolean registered(){return true;}public static Client client(){return current;}public static String clientIssue(){return issue;}
 public static void request(net.minecraft.world.entity.Mob mob){requests++;}public static void report(String reason,RuntimeException error){}
 public static void failClient(RuntimeException error){} public static void dictionaryChanged(DebuffSafety.Sealed s){changes++;}
 public static void dictionaryStatus(DebuffSafety.Sealed s,boolean ready,String reason){if(ready)statusReady++;else statusFailed++;}
}
''',
'net/minecraft/server/MinecraftServer.java': '''package net.minecraft.server;
public class MinecraftServer {public int tick;public boolean isSameThread(){return true;}public int getTickCount(){return tick;}}
''',
'net/minecraft/world/entity/Mob.java': '''package net.minecraft.world.entity;
public class Mob implements com.immortaladdon.orderguard.debuff.HudAccess {
 public static class Level {public boolean isClientSide;}
 public final Level world=new Level();public net.minecraft.server.MinecraftServer server;
 public net.minecraft.nbt.CompoundTag tag=new net.minecraft.nbt.CompoundTag(),persistent=new net.minecraft.nbt.CompoundTag();
 public final java.util.Map<net.minecraft.world.effect.MobEffect,net.minecraft.world.effect.MobEffectInstance> effects=new java.util.HashMap<>();
 public Level level(){return world;}public net.minecraft.server.MinecraftServer getServer(){return server;}
 public net.minecraft.world.effect.MobEffectInstance getEffect(net.minecraft.world.effect.MobEffect effect){return effects.get(effect);}
 public boolean hasEffect(net.minecraft.world.effect.MobEffect effect){return effects.containsKey(effect);}
 public net.minecraft.nbt.CompoundTag getPersistentData(){return persistent;}
 public net.minecraft.network.syncher.SynchedEntityData getEntityData(){return new net.minecraft.network.syncher.SynchedEntityData(this);}
 public net.minecraft.nbt.CompoundTag orderguard$hudData(){return tag;}
}
''',
'net/minecraft/network/syncher/SynchedEntityData.java': '''package net.minecraft.network.syncher;
public class SynchedEntityData {private final net.minecraft.world.entity.Mob owner;public SynchedEntityData(net.minecraft.world.entity.Mob owner){this.owner=owner;}
 @SuppressWarnings("unchecked") public <T>T get(EntityDataAccessor<T> key){return (T)owner.tag;}public <T>void set(EntityDataAccessor<T> key,T value){owner.tag=(net.minecraft.nbt.CompoundTag)value;}}
''',
'net/minecraft/world/effect/MobEffect.java': '''package net.minecraft.world.effect;public class MobEffect {public final String id;public MobEffect(String id){this.id=id;}}
''',
'net/minecraft/world/effect/MobEffectInstance.java': '''package net.minecraft.world.effect;public class MobEffectInstance {private int amplifier;public MobEffectInstance(int amplifier){this.amplifier=amplifier;}public int getAmplifier(){return amplifier;}}
''',
'net/minecraftforge/registries/ForgeRegistries.java': '''package net.minecraftforge.registries;
public class ForgeRegistries {public static final Effects MOB_EFFECTS=new Effects();public static class Effects {
 private final java.util.Map<String,net.minecraft.world.effect.MobEffect> data=new java.util.HashMap<>();
 public net.minecraft.resources.ResourceLocation getKey(net.minecraft.world.effect.MobEffect e){return e==null?null:new net.minecraft.resources.ResourceLocation(e.id);}
 public net.minecraft.world.effect.MobEffect getValue(net.minecraft.resources.ResourceLocation key){return data.get(key.toString());}
 public net.minecraft.world.effect.MobEffect add(String id){return data.computeIfAbsent(id,net.minecraft.world.effect.MobEffect::new);}}}
''',
'com/tearhpi/immortal/effect/DebuffType.java': '''package com.tearhpi.immortal.effect;
public class DebuffType {public static DebuffType[] current;public static DebuffType FROZEN;public int ordinal;private final String name;private final net.minecraft.world.effect.MobEffect effect;
 public DebuffType(String name,String id,int ordinal){this.name=name;this.ordinal=ordinal;effect=net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.add(id);}
 public static DebuffType[] values(){return current.clone();}public int ordinal(){return ordinal;}public String name(){return name;}
 public net.minecraft.world.effect.MobEffect effect(){return effect;}public boolean isLeveled(){return true;}public boolean isPowerful(){return false;}public int maxLevel(){return 255;}}
''',
'com/tearhpi/immortal/effect/HudMarks.java': '''package com.tearhpi.immortal.effect;public class HudMarks {
public static java.util.List<net.minecraft.world.effect.MobEffect> marks=new java.util.ArrayList<>();public static int count(){return marks.size();}public static net.minecraft.world.effect.MobEffect effect(int i){return marks.get(i);}public static net.minecraft.resources.ResourceLocation texture(int i){return new net.minecraft.resources.ResourceLocation("fixture","mark"+i);}}
''',
'com/tearhpi/immortal/difficulty/MutationChallenges.java': '''package com.tearhpi.immortal.difficulty;public class MutationChallenges {public static boolean earthAura(net.minecraft.world.entity.Mob m){return false;}}
''',
'com/tearhpi/immortal/enemy/EnemyRegistry.java': '''package com.tearhpi.immortal.enemy;public class EnemyRegistry {public static Object of(net.minecraft.world.entity.Mob m){return null;}}
''',
'com/tearhpi/immortal/gateboss/GateSiegeUnits.java': '''package com.tearhpi.immortal.gateboss;public class GateSiegeUnits {public static boolean tagged(net.minecraft.world.entity.Mob m){return false;}}
''',
}
def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()
base=Path('D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar')
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--instance', type=Path, help='Minecraft instance containing the version profile')
game = parser.parse_args().instance
if game is None:
    game = PROJECT.parents[2] if len(PROJECT.parents) > 2 else PROJECT
game = game.resolve()
profile=json.loads((game/(game.name+'.json')).read_text('utf-8'))
libraries=game.parents[1]/'libraries'
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path')]
jars.append(libraries/'net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar')
jars=[p for p in jars if p.is_file()]
classes=OUT/'classes';classes.mkdir(exist_ok=True)
files=[]
for name,text in PORTS.items():
    p=OUT/'ports'/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text,'utf-8');files.append(p)
src=PROJECT/'src/main/java/com/immortaladdon/orderguard'
production=[src/'debuff'/f'{name}.java' for name in ['DebuffContract','DebuffSnapshot','DebuffSafety','DebuffHud','HudAccess','DebuffClientStatus','DebuffPresentation','MobHudAddons']]
production += [src/'core/CoreProfiles.java',src/'core/CoreNativeOrder.java']
production += [src/'mixin/hud/HudCacheMixin.java']
files += production+[PROJECT/'tools/hud045/RecoveryHarness.java']
cp=os.pathsep.join(map(str,[classes,base,*jars]))
params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(classes),*map(str,files)]
arg=OUT/'javac.args';arg.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),'utf-8')
report={'status':'FAIL','scope':'PRODUCTION_HUD_RECOVERY_WITH_EXPLICIT_GAME_NETWORK_CACHE_PORTS','production':[{'path':str(p),'sha256':sha(p)} for p in production], 'limitations':['Game entity/effect ownership, network transport and ordinal-cache migration are isolated ports. Their real implementations require separate checks.','No game, world, socket, deployment or Gradle build.'], 'steps':[]}
try:
    for label,command in [('compile',['D:/java17/bin/javac.exe','@'+str(arg)]),('recovery',['D:/java17/bin/java.exe','-cp',cp,'com.immortaladdon.orderguard.debuff.RecoveryHarness'])]:
        result=subprocess.run(command,capture_output=True,text=True,encoding='utf-8',errors='replace',env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8'))
        (OUT/(label+'.log')).write_text(result.stdout+result.stderr,'utf-8')
        report['steps'].append({'name':label,'returncode':result.returncode,'checks':result.stdout.count('PASS ')})
        print(label,result.returncode,flush=True)
        if result.returncode:raise RuntimeError((result.stdout+result.stderr)[-7000:])
    if any(sha(Path(p['path']))!=p['sha256'] for p in report['production']):raise RuntimeError('Production inputs changed during test')
    report['status']='PASS'
finally:
    (OUT/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
