package com.immortaladdon.orderguard.debuff;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Checks only members actually used by the adapter; implementation bodies may change. */
public final class HudCapabilities implements Opcodes {
    private HudCapabilities() {}
    public static void check(Map<String,byte[]> bytes) { check(bytes,true); }
    /** Dedicated servers do not consume renderer/cache/texture classes. */
    public static List<String> classes(boolean client) {
        return HudBytecodeContract.CLASSES.stream().filter(entry -> client || !entry.contains("/event/mob_name/")).toList();
    }
    public static void check(Map<String,byte[]> bytes, boolean client) {
        var nodes=new LinkedHashMap<String,ClassNode>();
        for(String entry:classes(client)) {
            byte[] data=Objects.requireNonNull(bytes.get(entry),"Missing HUD class "+entry);
            var node=new ClassNode();new ClassReader(data).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            if(!entry.equals(node.name+".class"))throw new IllegalStateException("Wrong HUD class "+entry);
            nodes.put(entry,node);
        }
        var mob=nodes.get(HudBytecodeContract.CLASSES.get(0));
        var api=nodes.get(HudBytecodeContract.CLASSES.get(3));
        var marks=nodes.get(HudBytecodeContract.CLASSES.get(4));
        var types=nodes.get(HudBytecodeContract.CLASSES.get(5));
        field(mob,"IMMORTAL_DEBUFF_HUD","Lnet/minecraft/network/syncher/EntityDataAccessor;",true);
        method(mob,"immortal$syncDebuffHudData","(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",false);
        for(var node:List.of(mob,api)) {
            method(node,"immortal$hasSyncedDebuff","(Lcom/tearhpi/immortal/effect/DebuffType;)Z",false);
            method(node,"immortal$getSyncedDebuffLevel","(Lcom/tearhpi/immortal/effect/DebuffType;)I",false);
            method(node,"immortal$getSyncedDebuffMask","()I",false);
            method(node,"immortal$getSyncedMarkMask","()I",false);
        }
        if(client) {
            var renderer=nodes.get(HudBytecodeContract.CLASSES.get(1));
            var cache=nodes.get(HudBytecodeContract.CLASSES.get(2));
        field(renderer,"DEBUFFS","[Lcom/tearhpi/immortal/effect/DebuffType;",true);
        field(renderer,"DEBUFF_TEXTURES","[Lnet/minecraft/resources/ResourceLocation;",true);
        for(String name:List.of("active","levels","levelWidth"))field(cache,name,"[I",false);
        field(cache,"levelText","[Ljava/lang/String;",false);field(cache,"activeCount","I",false);
        method(cache,"refreshDebuffs","(Lnet/minecraft/world/entity/Mob;Lcom/tearhpi/immortal/entity/mob/_ImmortalMob;Lnet/minecraft/client/gui/Font;)V",false);
        }
        method(marks,"count","()I",true);
        method(marks,"effect","(I)Lnet/minecraft/world/effect/MobEffect;",true);
        if(client)method(marks,"texture","(I)Lnet/minecraft/resources/ResourceLocation;",true);
        method(types,"values","()[Lcom/tearhpi/immortal/effect/DebuffType;",true);
        method(types,"effect","()Lnet/minecraft/world/effect/MobEffect;",false);
        method(types,"isLeveled","()Z",false);method(types,"isPowerful","()Z",false);method(types,"maxLevel","()I",false);
        field(types,"FROZEN","Lcom/tearhpi/immortal/effect/DebuffType;",true);
    }
    private static void field(ClassNode node,String name,String desc,boolean statik) {
        if(node.fields.stream().noneMatch(f->f.name.equals(name)&&f.desc.equals(desc)&&((f.access&ACC_STATIC)!=0)==statik))
            throw new IllegalStateException("Missing HUD field "+node.name+"."+name+":"+desc);
    }
    private static void method(ClassNode node,String name,String desc,boolean statik) {
        if(node.methods.stream().noneMatch(m->m.name.equals(name)&&m.desc.equals(desc)&&((m.access&ACC_STATIC)!=0)==statik))
            throw new IllegalStateException("Missing HUD method "+node.name+"."+name+desc);
    }
}
