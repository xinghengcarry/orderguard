package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraftforge.fml.event.lifecycle.InterModProcessEvent;
import net.minecraftforge.fml.loading.FMLEnvironment;

/** Optional client registrations for ordinary mob effects displayed beside the core HUD entries. */
public final class MobHudAddons {
    private static final String METHOD = "register_mob_hud_v1";
    private static final int MAX_ICONS = 256;
    private static final Set<String> OWNERS = new HashSet<>();
    private static List<Icon> icons = List.of();

    public record Icon(MobEffect effect, ResourceLocation texture) { }

    private MobHudAddons() { }

    public static List<Icon> icons() { return icons; }

    public static void receive(InterModProcessEvent event) {
        if (!FMLEnvironment.dist.isClient()) return;
        var messages = event.getIMCStream(METHOD::equals).toList();
        event.enqueueWork(() -> messages.forEach(message -> {
            String owner = message.getSenderModId();
            try {
                register(owner, message.getMessageSupplier().get());
            } catch (RuntimeException | LinkageError failure) {
                OrderGuardMod.LOG.warn("[序衡] 怪物 HUD 追加注册失败 · {}", owner, failure);
            }
        }));
    }

    private static void register(String owner, Object message) {
        if (!(message instanceof Map<?, ?> payload) || !(payload.get("icons") instanceof Map<?, ?> additions)
                || !(payload.get("bind") instanceof Runnable bind) || additions.isEmpty()
                || icons.size() + additions.size() > MAX_ICONS || OWNERS.contains(owner)) {
            throw new IllegalArgumentException("Invalid mob HUD registration");
        }
        List<Icon> all = new ArrayList<>(icons);
        Set<MobEffect> known = new HashSet<>();
        icons.forEach(icon -> known.add(icon.effect()));
        for (var entry : additions.entrySet()) {
            if (!(entry.getKey() instanceof MobEffect effect) || !(entry.getValue() instanceof ResourceLocation texture)
                    || !known.add(effect)) {
                throw new IllegalArgumentException("Invalid or duplicate mob effect icon");
            }
            all.add(new Icon(effect, texture));
        }
        bind.run();
        icons = List.copyOf(all);
        OWNERS.add(owner);
        OrderGuardMod.LOG.info("[序衡] 怪物 HUD 接入 {} · {} 项", owner, additions.size());
    }
}
