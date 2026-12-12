EFFECT_PORTS = {
'net/minecraft/world/effect/MobEffect.java': '''package net.minecraft.world.effect;public class MobEffect {public final String id;public MobEffect(String id){this.id=id;}}
''',
'net/minecraftforge/registries/IForgeRegistry.java': '''package net.minecraftforge.registries;
import net.minecraft.resources.ResourceLocation;
public interface IForgeRegistry<Value> {
 boolean containsKey(ResourceLocation key); Value getValue(ResourceLocation key); ResourceLocation getKey(Value value);
}''',
'net/minecraftforge/registries/ForgeRegistries.java': '''package net.minecraftforge.registries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.resources.ResourceLocation;
public class ForgeRegistries {
 private static final java.util.Map<String,MobEffect> data=new java.util.HashMap<>();
 public static int keyReads,lookups;
 public static MobEffect add(String id){return data.computeIfAbsent(id,MobEffect::new);}
 public static final IForgeRegistry<MobEffect> MOB_EFFECTS=new IForgeRegistry<>() {
  public ResourceLocation getKey(MobEffect effect){keyReads++;return effect==null||data.get(effect.id)!=effect?null:new ResourceLocation(effect.id);}
  public MobEffect getValue(ResourceLocation key){return data.get(key.toString());}
  public boolean containsKey(ResourceLocation key){lookups++;return data.containsKey(key.toString());}
 };
}''',
'com/tearhpi/immortal/effect/DebuffType.java': '''package com.tearhpi.immortal.effect;
public class DebuffType {public static DebuffType[] current={new DebuffType("POISON","fixture:poison",0)};public static DebuffType FROZEN;public int ordinal;private final String name;private final net.minecraft.world.effect.MobEffect effect;
 public DebuffType(String name,String id,int ordinal){this.name=name;this.ordinal=ordinal;effect=net.minecraftforge.registries.ForgeRegistries.add(id);}
 public static DebuffType[] values(){return current.clone();}public int ordinal(){return ordinal;}public String name(){return name;}
 public net.minecraft.world.effect.MobEffect effect(){return effect;}public boolean isLeveled(){return true;}public boolean isPowerful(){return false;}public int maxLevel(){return 255;}}
''',
'com/tearhpi/immortal/effect/HudMarks.java': '''package com.tearhpi.immortal.effect;public class HudMarks {
public static java.util.List<net.minecraft.world.effect.MobEffect> marks=new java.util.ArrayList<>();public static int count(){return marks.size();}public static net.minecraft.world.effect.MobEffect effect(int index){return marks.get(index);}public static net.minecraft.resources.ResourceLocation texture(int index){return new net.minecraft.resources.ResourceLocation("fixture","mark"+index);}}
''',
}
