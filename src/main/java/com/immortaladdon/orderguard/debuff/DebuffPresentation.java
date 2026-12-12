package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.mixin.hud.HudTexturesAccessor;
import com.tearhpi.immortal.effect.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Pure display order, configurable by effect ID and namespace; never rewrites enum ordinals. */
public final class DebuffPresentation {
    private static ResourceLocation[] published;
    private static DebuffSnapshot previous;
    private static List<MobHudAddons.Icon> previousAddons;
    private static Object resources;
    private record Order(DebuffSnapshot snapshot,boolean enabled,List<String> display,List<String> groups,List<Integer> slots) {}
    private static Order cached;
    private static final Map<DebuffType,ResourceLocation> originals=new IdentityHashMap<>();
    private DebuffPresentation(){}
    public static int[] order(DebuffSnapshot snapshot) {
        return orderedSlots(snapshot).stream().mapToInt(Integer::intValue).toArray();
    }
    public static List<Integer> orderedSlots(DebuffSnapshot snapshot) {
        var config=OrderGuardMod.config();
        var display=config.debuffDisplayOrder;
        var groups=config.debuffGroupOrder;
        if(cached!=null&&cached.snapshot==snapshot&&cached.enabled==config.debuffDisplaySort
                &&cached.display.equals(display)&&cached.groups.equals(groups))return cached.slots;
        List<Integer> result=new ArrayList<>();for(int i=0;i<snapshot.size();i++)result.add(i);
        if(config.debuffDisplaySort) result.sort(Comparator
                .comparingInt((Integer i)->rank(display,snapshot.contract.entries().get(i).id()))
                .thenComparingInt(i->rank(groups,snapshot.contract.entries().get(i).id().split(":",2)[0]))
                .thenComparing(i->snapshot.contract.entries().get(i).id()));
        else result.sort(Comparator.comparingInt(i->snapshot.type(i).ordinal()));
        cached=new Order(snapshot,config.debuffDisplaySort,List.copyOf(display),List.copyOf(groups),List.copyOf(result));
        return cached.slots;
    }
    private static int rank(List<String> values,String id){int i=values.indexOf(id);return i<0?Integer.MAX_VALUE:i;}
    public static void textures(DebuffSnapshot snapshot, List<MobHudAddons.Icon> addons) {
        var current=HudTexturesAccessor.orderguard$textures();var manager=Minecraft.getInstance().getResourceManager();
        if(current==published&&previous==snapshot&&previousAddons==addons&&resources==manager)return;
        if(current!=published) {
            DebuffType[] types=HudTexturesAccessor.orderguard$types();
            for(int i=0;i<Math.min(types.length,current.length);i++)originals.put(types[i],current[i]);
        }
        int addonStart = snapshot.size() + snapshot.markCount();
        ResourceLocation[] next=new ResourceLocation[addonStart + addons.size()];
        for(int i=0;i<snapshot.size();i++) {
            var id=new ResourceLocation(snapshot.contract.entries().get(i).id());
            var fallback=new ResourceLocation(id.getNamespace(),"textures/mob_effect/"+id.getPath()+".png");
            var texture=originals.getOrDefault(snapshot.type(i),fallback);
            if(manager.getResource(texture).isEmpty()) {
                if(manager.getResource(fallback).isPresent())texture=fallback;
                else {OrderGuardMod.LOG.warn("[序衡] 缺少异常图标 {}，使用占位图",id);texture=new ResourceLocation("minecraft","textures/misc/unknown_server.png");}
            }
            next[i]=texture;
        }
        for(int i=0;i<snapshot.markCount();i++)next[snapshot.size()+i]=HudMarks.texture(snapshot.localMarkIndex(i));
        for (int i = 0; i < addons.size(); i++) {
            ResourceLocation texture = addons.get(i).texture();
            next[addonStart + i] = manager.getResource(texture).isPresent() ? texture
                    : new ResourceLocation("minecraft", "textures/misc/unknown_server.png");
        }
        HudTexturesAccessor.orderguard$textures(next);published=next;previous=snapshot;previousAddons=addons;resources=manager;
    }
    public static void reset(){previous=null;resources=null;cached=null;}
}
