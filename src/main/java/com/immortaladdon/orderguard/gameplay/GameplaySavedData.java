package com.immortaladdon.orderguard.gameplay;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** World settings with stable keys, including preferences for absent providers. */
final class GameplaySavedData extends SavedData {
    static final String NAME = "orderguard_gameplay";
    private final CompoundTag features;
    private final CompoundTag masters;

    private GameplaySavedData(CompoundTag features, CompoundTag masters) {
        this.features = features;
        this.masters = masters;
    }

    static GameplaySavedData load(CompoundTag tag) {
        return new GameplaySavedData(tag.getCompound("features").copy(), tag.getCompound("dlcs").copy());
    }

    static GameplaySavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(GameplaySavedData::load,
                () -> new GameplaySavedData(new CompoundTag(), new CompoundTag()), NAME);
    }

    Map<String, Boolean> preferences() { return booleans(features); }

    Map<String, Boolean> masters() { return booleans(masters); }

    private static Map<String, Boolean> booleans(CompoundTag tag) {
        Map<String, Boolean> values = new HashMap<>();
        for (String id : tag.getAllKeys()) {
            if (tag.contains(id, Tag.TAG_BYTE)) values.put(id, tag.getBoolean(id));
        }
        return Map.copyOf(values);
    }

    void set(String id, boolean enabled, boolean master) {
        (master ? masters : features).putBoolean(id, enabled);
        setDirty();
    }

    @Override public CompoundTag save(CompoundTag tag) {
        tag.put("features", features.copy());
        tag.put("dlcs", masters.copy());
        return tag;
    }
}
