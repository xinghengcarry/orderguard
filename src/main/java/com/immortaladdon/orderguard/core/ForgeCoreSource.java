package com.immortaladdon.orderguard.core;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.locating.IModFile;

/** 使用 Forge 的实际模组归属；不扫描 mods 目录、不按文件名或版本号猜测。 */
public final class ForgeCoreSource {
    private ForgeCoreSource() { }

    public static IModFile loadedFile() {
        ModList mods = ModList.get();
        if (mods == null) throw new IllegalStateException("Forge 模组列表尚未就绪");
        var info = mods.getModFileById("immortal");
        if (info == null || info.getFile() == null) throw new IllegalStateException("Forge 未提供 immortal 核心文件");
        return info.getFile();
    }
}
