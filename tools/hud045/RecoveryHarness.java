package com.immortaladdon.orderguard.debuff;
import com.tearhpi.immortal.effect.*;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.server.MinecraftServer;
/** Actual production snapshot, producer, reader and safety; explicit ownership ports documented by run.py. */
public final class RecoveryHarness {
 static int checks;static MinecraftServer server=new MinecraftServer();static UUID generation;
 static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);checks++;System.out.println("PASS "+label);}
 static void reject(Runnable r,String label){try{r.run();}catch(RuntimeException expected){check(true,label);return;}throw new AssertionError(label);}
 static DebuffType type(String n,String id,int i){return new DebuffType(n,id,i);}
 static void session(DebuffSnapshot snapshot,long revision){DebuffNetwork.current=new DebuffNetwork.Client(generation,snapshot,revision);}
 static CompoundTag packet(DebuffSnapshot s,long revision,int level,long heartbeat){
  long[] bits=new long[s.contract.words()];int[] levels=new int[s.size()];if(level>0){bits[0]=1;levels[0]=level;}
  CompoundTag t=new CompoundTag();t.putString("OGDictionary",s.contract.digest());t.putUUID("OGGeneration",generation);t.putLong("OGRevision",revision);t.putLong("OGHeartbeat",heartbeat);t.putLongArray("OGBits",bits);t.putIntArray("OGLevels",levels);t.putInt("Marks",0);return t;
 }
 @SuppressWarnings("unchecked") static void age(Mob mob)throws Exception {
  Field field=DebuffHud.class.getDeclaredField("good");field.setAccessible(true);Map<Mob,Object> good=(Map<Mob,Object>)field.get(null);
  Object prior=good.get(mob);RecordComponent[] parts=prior.getClass().getRecordComponents();Object[] args=new Object[parts.length];Class<?>[] types=new Class<?>[parts.length];
  for(int i=0;i<parts.length;i++){parts[i].getAccessor().setAccessible(true);args[i]=parts[i].getAccessor().invoke(prior);types[i]=parts[i].getType();if(parts[i].getName().equals("sampled"))args[i]=System.nanoTime()-6_000_000_000L;}
  Constructor<?> ctor=prior.getClass().getDeclaredConstructor(types);ctor.setAccessible(true);good.put(mob,ctor.newInstance(args));
 }
 static void retryNow()throws Exception {Field f=DebuffSafety.class.getDeclaredField("nextRetry");f.setAccessible(true);f.setLong(null,0);server.tick++;}
 static final class Cache extends com.immortaladdon.orderguard.mixin.hud.HudCacheMixin {}
 static final class Preferences extends ArrayList<String> {
  int probes;
  public int indexOf(Object key){probes++;return super.indexOf(key);}
 }
 static void measure(DebuffSnapshot snapshot){
  var config=com.immortaladdon.orderguard.OrderGuardMod.config();
  var prefs=new Preferences();prefs.addAll(config.debuffDisplayOrder);config.debuffDisplayOrder=prefs;
  for(int iteration=0;iteration<500;iteration++)DebuffPresentation.orderedSlots(snapshot);
  DebuffPresentation.reset();prefs.probes=0;
  long start=System.nanoTime();
  for(int iteration=0;iteration<10000;iteration++)DebuffPresentation.orderedSlots(snapshot);
  System.out.println("order10000 ns="+(System.nanoTime()-start)+" rankReads="+prefs.probes);
  check(prefs.probes==2,"one sort for 10000 stable views");
  var first=DebuffPresentation.orderedSlots(snapshot);
  check(first.equals(List.of(1,0))&&first==DebuffPresentation.orderedSlots(snapshot),"reuses immutable display slots");
  check(Arrays.equals(DebuffPresentation.order(snapshot),new int[]{1,0}),"menu still receives independent array");
  reject(()->first.set(0,0),"shared order cannot be mutated");
  Collections.reverse(prefs);check(DebuffPresentation.orderedSlots(snapshot).equals(List.of(0,1)),"in-place prefs update");
  Collections.reverse(prefs);config.debuffDisplaySort=false;
  check(DebuffPresentation.orderedSlots(snapshot).equals(List.of(0,1)),"disabled sort uses local ordinal");
  config.debuffDisplaySort=true;var enabled=DebuffPresentation.orderedSlots(snapshot);
  check(enabled.equals(List.of(1,0)),"sort enabled restores preference");
  config.debuffGroupOrder=List.of("fixture");var grouped=DebuffPresentation.orderedSlots(snapshot);
  check(grouped!=enabled,"group changes invalidate order");DebuffPresentation.reset();
  check(grouped!=DebuffPresentation.orderedSlots(snapshot),"reload invalidates order");
  check(DebuffPresentation.orderedSlots(snapshot)!=DebuffPresentation.orderedSlots(DebuffSnapshot.capture()),"fresh connection snapshot invalidates order");
 }
 static int[] render(Cache cache,Mob mob)throws Exception {
  Class<?> cls=cache.getClass().getSuperclass();
  for(String name:List.of("active","levels","levelWidth")){Field f=cls.getDeclaredField(name);f.setAccessible(true);if(f.get(cache)==null)f.set(cache,new int[0]);}
  Field text=cls.getDeclaredField("levelText");text.setAccessible(true);if(text.get(cache)==null)text.set(cache,new String[0]);
  Method refresh=cls.getDeclaredMethod("orderguard$refresh",Mob.class,com.tearhpi.immortal.entity.mob._ImmortalMob.class,net.minecraft.client.gui.Font.class,org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class);refresh.setAccessible(true);
  var ci=new org.spongepowered.asm.mixin.injection.callback.CallbackInfo("refreshDebuffs",true);refresh.invoke(cache,mob,null,new net.minecraft.client.gui.Font(),ci);
  check(ci.isCancelled(),"production renderer replaces positional core cache");
  Field active=cls.getDeclaredField("active"),count=cls.getDeclaredField("activeCount");active.setAccessible(true);count.setAccessible(true);return Arrays.copyOf((int[])active.get(cache),count.getInt(cache));
 }
 public static void main(String[] args)throws Exception {
  DebuffType a=type("A","fixture:a",0),b=type("B","fixture:b",1);DebuffType.current=new DebuffType[]{a,b};
  check(DebuffSafety.start(server),"server starts with validated dictionary");var sealed=DebuffSafety.server();generation=sealed.generation();DebuffSnapshot snapshot=sealed.snapshot();session(snapshot,0);
  measure(snapshot);
  check(DebuffHud.displayLevel(Integer.MAX_VALUE)==Integer.MAX_VALUE,"MAX amplifier saturates");
  check(DebuffHud.displayLevel(-1)==0&&DebuffHud.displayLevel(Integer.MIN_VALUE)==0,"signed negative amplifier has no positive level");
  Mob mob=new Mob();mob.world.isClientSide=true;mob.tag=packet(snapshot,0,7,1);
  Mob initial=new Mob();initial.world.isClientSide=true;initial.effects.put(a.effect(),new MobEffectInstance(1));DebuffNetwork.current=null;
  check(!DebuffHud.view(initial).authoritative()&&DebuffHud.level(initial,a)==2,"before first descriptor actual local effects remain visible with recovery status");session(snapshot,0);
  check(DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==7,"normal authoritative state displays level");
  mob.effects.put(b.effect(),new MobEffectInstance(3));Cache cache=new Cache();
  check(Arrays.equals(render(cache,mob),new int[]{1,0}),"production HUD cache applies configured display order with local and server effects");
  mob.tag.putIntArray("OGLevels",new int[1]);check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==7,"malformed entity isolated with recent sample retained");
  check(DebuffNetwork.requests>0,"bad entity requests retransmission");
  age(mob);mob.effects.put(a.effect(),new MobEffectInstance(2));
  check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==3,"expired malformed sample falls back to actual local effects");
  render(cache,mob);check(!net.minecraft.client.Minecraft.getInstance().player.messages.isEmpty(),"actual HUD cache emits visible actionbar recovery notice");
  mob.tag=packet(snapshot,0,9,2);check(DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==9,"valid retransmission restores visible authoritative level");
  age(mob);check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==3,"unchanged valid stale packet cannot refresh last-good indefinitely");
  mob.tag.putLong("OGHeartbeat",3);check(DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==9,"new heartbeat restores authoritative unchanged effect");
  mob.tag.putLong("OGHeartbeat",2);check(!DebuffHud.view(mob).authoritative(),"backwards heartbeat cannot refresh or replace valid sample");mob.tag.putLong("OGHeartbeat",3);
  DebuffNetwork.issue="dictionary mapping failed";age(mob);check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==3,"dictionary issue cannot indefinitely reuse valid old packet");DebuffNetwork.issue=null;
  mob.tag=packet(snapshot,0,10,4);check(DebuffHud.level(mob,a)==10,"dictionary recovery restores level after issue cleared");
  UUID old=generation;generation=UUID.randomUUID();session(snapshot,0);mob.tag.putUUID("OGGeneration",old);
  check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==3,"old generation never carries prior authoritative sample into new session");
  mob.tag=packet(snapshot,0,11,1);check(DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a)==11,"new generation entity packet restores display");
  generation=sealed.generation();session(snapshot,0);mob.tag=packet(snapshot,0,7,5);DebuffHud.view(mob);
  DebuffType a2=type("A","fixture:a",0);DebuffType.current=new DebuffType[]{a2,b};server.tick++;
  var rebound=DebuffSafety.server();check(rebound.revision()==0&&rebound.snapshot().type(0)==a2,"same stable identity replacement rebinds without wire revision");
  check(rebound.snapshot().index(a)==0,"old object lookup maps through stable effect identity");
  int calls=DebuffOrdinalRepair.calls;for(int i=0;i<100;i++)DebuffSafety.server();check(calls==DebuffOrdinalRepair.calls,"registry verified at most once per server tick");
  DebuffType c=type("C","fixture:c",2);DebuffType.current=new DebuffType[]{a2,b,c};server.tick++;var expanded=DebuffSafety.server();
  check(expanded.revision()==1&&DebuffNetwork.changes==1,"dictionary growth starts versioned renegotiation");session(expanded.snapshot(),1);
  check(!DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a2)==7,"revision transition reprojects recent sample by stable identity");
  mob.tag=packet(expanded.snapshot(),1,12,6);check(DebuffHud.view(mob).authoritative()&&DebuffHud.level(mob,a2)==12,"expanded dictionary retransmission restores visible state");
  a2.ordinal=6;DebuffOrdinalRepair.fail=true;server.tick++;reject(DebuffSafety::server,"failed cache migration prevents publishing rewritten ordinals");
  check(DebuffNetwork.statusFailed==1,"dictionary fault sends visible client issue status");
  DebuffOrdinalRepair.fail=false;retryNow();var repaired=DebuffSafety.server();
  check(a2.ordinal()==0&&repaired.snapshot().index(a2)==0,"ordinal cache repair succeeds before dictionary is republished");
  check(DebuffNetwork.statusReady==1,"successful recovery clears server issue status");
  DebuffType duplicate=type("DUP","fixture:a",3);DebuffType.current=new DebuffType[]{a2,b,c,duplicate};server.tick++;
  reject(DebuffSafety::server,"true duplicate stable identity blocks dictionary publication");
  DebuffHud.reset();DebuffNetwork.current=null;Field notice=DebuffClientStatus.class.getDeclaredField("nextNotice");notice.setAccessible(true);notice.setLong(null,0);
  check(render(cache,new Mob()).length==0,"ambiguous registry is isolated from renderer without interpreting wrong slots");
  check(net.minecraft.client.Minecraft.getInstance().player.messages.stream().anyMatch(s->s.contains("暂不能安全更新")),"ambiguous registry is visibly reported instead of claiming empty HUD is healthy");
  DebuffType.current=new DebuffType[]{a2,b,c};retryNow();check(DebuffSafety.server().snapshot().size()==3,"dictionary recovers after identity ambiguity removed");
  DebuffSafety.stop(server);DebuffNetwork.current=null;reject(DebuffSafety::server,"stopped owner cannot expose prior world dictionary");
  check(DebuffSafety.start(new MinecraftServer()),"new owner starts independent generation after stop");
  check(!DebuffSafety.server().generation().equals(generation),"world restart gets distinct generation");
  Mob producer=new Mob();producer.server=DebuffSafety.server().owner();producer.effects.put(a2.effect(),new MobEffectInstance(Integer.MAX_VALUE));
  DebuffHud.sync(producer,null);check(producer.tag.contains("OGHeartbeat",Tag.TAG_LONG),"actual producer publishes heartbeat with authoritative entity state");
  check(producer.tag.getIntArray("OGLevels")[0]==Integer.MAX_VALUE,"actual producer saturates MAX amplifier without aborting entity sampling");
  var extra=net.minecraftforge.registries.ForgeRegistries.add("runes_ascension:fixture");
  var register=MobHudAddons.class.getDeclaredMethod("register",String.class,Object.class);register.setAccessible(true);
  register.invoke(null,"runes_ascension",Map.of("icons",Map.of(extra,new net.minecraft.resources.ResourceLocation("fixture:missing")),"bind",(Runnable)()->{}));
  HudMarks.marks.add(net.minecraftforge.registries.ForgeRegistries.add("fixture:mark"));
  var marked=DebuffSnapshot.capture();session(marked,0);mob.tag=packet(marked,0,5,11);mob.tag.putInt("Marks",1);
  mob.effects.put(extra,new MobEffectInstance(4));
  check(Arrays.equals(render(cache,mob),new int[]{1,0,3,4}),"marks and addon follow all dictionary slots");
  var icons=com.immortaladdon.orderguard.mixin.hud.HudTexturesAccessor.orderguard$textures();
  check(icons[3].equals(HudMarks.texture(0))&&icons[4].getPath().endsWith("unknown_server.png"),"mark texture retained and missing addon texture uses placeholder");
  Field levels=cache.getClass().getSuperclass().getDeclaredField("levels");levels.setAccessible(true);
  check(((int[])levels.get(cache))[4]==5,"addon amplifier stays separate");
  mob.effects.put(extra,new MobEffectInstance(8));render(cache,mob);
  check(((int[])levels.get(cache))[4]==9,"same-frame level changes not cached");
  System.out.println("HUD RECOVERY PASS "+checks);
 }
}
