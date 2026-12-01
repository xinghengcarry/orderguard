package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.layout.SwitchCache;
import com.immortaladdon.orderguard.util.Reflect;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModInfo;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/**
 * {@code $SwitchMap} 映射表的定位 / 快照 / 置换。
 *
 * <p>javac 为每个 {@code switch (枚举)} 生成一个 {@code static final int[] $SwitchMap$...}，
 * 下标是 ordinal、值是 case 编号。枚举一旦重排：</p>
 * <ul>
 *   <li>数组太短 → {@code switch} 时 {@code ArrayIndexOutOfBoundsException}；</li>
 *   <li>数组够长但内容错位 → 静默跑错分支（比崩溃更难查）。</li>
 * </ul>
 * <p>所以重排枚举<b>必须</b>同步置换这些表，并且要在改 ordinal 之前读出来。</p>
 */
public final class SwitchMaps {
    /** 是否扫描 DLC jar（由配置在 mod 构造期写入，避免 table 层反向依赖 mod 主类）。 */
    private static volatile boolean scanDlc = true;
    private static final Map<Class<?>, Set<Class<?>>> DLC_HOLDERS = new IdentityHashMap<>();

    private SwitchMaps() {
    }

    public static void setScanDlc(boolean value) {
        scanDlc = value;
    }

    /** 核心里已知的持有类（二进制扫描 core jar 得到的全集，共 4 个）。 */
    private static final String[] PROFESSION_CORE_HOLDERS = {
            "com.tearhpi.immortal.profession.Profession$1",
            "com.tearhpi.immortal.profession.ProfessionActive$1",
            "com.tearhpi.immortal.profession.ProfessionActiveScreen$1",
            "com.tearhpi.immortal.profession.ProfessionClient$1",
            // 以下为防御性候选：当前基线不存在，将来核心加 switch 时能自动接上
            "com.tearhpi.immortal.profession.ProfessionScreen$1",
            "com.tearhpi.immortal.profession.ProfessionOwnedScreen$1",
            "com.tearhpi.immortal.profession.ProfessionMenu$1",
            "com.tearhpi.immortal.profession.ProfessionCommonScreen$1"
    };

    /**
     * 收集某枚举的 switch 映射表。
     *
     * @param scanDlc true 时再扫一遍「依赖 immortal 的 mod jar」，把 DLC 自己的 switch 表也找出来
     */
    public static List<SwitchCache> collect(Class<?> enumType, List<String> notes) {
        Set<Class<?>> holders = new LinkedHashSet<>();
        for (String name : coreHolders(enumType)) {
            Class<?> type = load(name);
            if (type != null) {
                holders.add(type);
            }
        }
        if (scanDlc) {
            int before = holders.size();
            holders.addAll(scanDlcHolders(enumType, notes));
            int added = holders.size() - before;
            if (added > 0) {
                notes.add("扫描到 " + added + " 个 DLC 侧的 switch 映射持有类");
            }
        }

        List<SwitchCache> caches = new ArrayList<>();
        for (Class<?> holder : holders) {
            String marker = "$SwitchMap$" + enumType.getName().replace('.', '$');
            for (Field field : Reflect.declaredFields(holder)) {
                if (!field.getName().startsWith("$SwitchMap$") || field.getType() != int[].class) {
                    continue;
                }
                if (!field.getName().endsWith("$" + enumType.getSimpleName()) && !field.getName().equals(marker)) {
                    continue;
                }
                // 不能为了扫描而初始化 DLC 的事件类、注册器或客户端类。
                // 尚未建立的映射以后由自己的 <clinit> 按最终 ordinal 创建。
                Object value = Reflect.peekStatic(field);
                if (value instanceof int[] array) {
                    caches.add(new SwitchCache(holder, field.getName(), array, array));
                }
            }
        }
        return caches;
    }

    private static String[] coreHolders(Class<?> enumType) {
        if ("com.tearhpi.immortal.profession.Profession".equals(enumType.getName())) {
            return PROFESSION_CORE_HOLDERS;
        }
        return new String[0];
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className, false, SwitchMaps.class.getClassLoader());
        } catch (Throwable missing) {
            // 专用服务端没有客户端类；候选类不存在也属正常
            return null;
        }
    }

    /**
     * 扫描依赖 immortal 的 mod jar，找出引用了该枚举 switch 表的类。
     *
     * <p>只扫「声明了 immortal 依赖」的 mod：整合包里两百多个 mod 全扫一遍太重，
     * 而 DLC 一定会在 mods.toml 里声明这条依赖。</p>
     */
    private static synchronized Set<Class<?>> scanDlcHolders(Class<?> enumType, List<String> notes) {
        Set<Class<?>> cached = DLC_HOLDERS.get(enumType);
        if (cached != null) {
            return cached;
        }
        Set<Class<?>> out = new LinkedHashSet<>();
        byte[] marker = ("$SwitchMap$" + enumType.getName().replace('.', '$'))
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        try {
            ModList mods = ModList.get();
            if (mods == null) {
                return out;
            }
            Set<Path> scanned = new LinkedHashSet<>();
            boolean complete = true;
            for (IModInfo info : mods.getMods()) {
                String modId = info.getModId();
                if ("minecraft".equals(modId) || "forge".equals(modId) || "immortal".equals(modId)
                        || OrderGuardMod.MODID.equals(modId)) {
                    continue;
                }
                boolean dependsOnCore = false;
                for (IModInfo.ModVersion dependency : info.getDependencies()) {
                    if ("immortal".equals(dependency.getModId())) {
                        dependsOnCore = true;
                        break;
                    }
                }
                if (!dependsOnCore) {
                    continue;
                }
                Path path;
                try {
                    path = info.getOwningFile().getFile().getFilePath();
                } catch (Throwable ignored) {
                    continue;
                }
                if (path == null || !path.toString().endsWith(".jar")) {
                    continue;
                }
                if (!scanned.add(path)) {
                    continue;
                }
                try (JarFile jar = new JarFile(path.toFile())) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.endsWith(".class") || entry.getSize() <= 0) {
                            continue;
                        }
                        byte[] bytes;
                        try (InputStream stream = jar.getInputStream(entry)) {
                            bytes = stream.readAllBytes();
                        }
                        if (!contains(bytes, marker) || !declaresMapping(bytes, enumType)) {
                            continue;
                        }
                        String className = name.substring(0, name.length() - 6).replace('/', '.');
                        Class<?> type = load(className);
                        if (type != null) {
                            out.add(type);
                        }
                    }
                } catch (Throwable failure) {
                    complete = false;
                    notes.add("扫描 " + path.getFileName() + " 失败：" + failure.getClass().getSimpleName());
                }
            }
            if (complete) {
                DLC_HOLDERS.put(enumType, java.util.Collections.unmodifiableSet(out));
            }
        } catch (Throwable failure) {
            notes.add("DLC switch 表扫描不可用：" + failure.getClass().getSimpleName());
        }
        return out;
    }

    /** 消费映射的普通类也包含 marker；只定位真正声明映射字段的类。 */
    private static boolean declaresMapping(byte[] bytes, Class<?> enumType) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        String marker = "$SwitchMap$" + enumType.getName().replace('.', '$');
        return node.fields.stream().anyMatch(field -> (field.access & Opcodes.ACC_STATIC) != 0
                && "[I".equals(field.desc) && field.name.equals(marker));
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) {
            return false;
        }
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * 按「旧 ordinal → 新 ordinal」整体置换并扩容。
     *
     * @return 成功写回的映射表数量
     */
    public static int write(Snapshot snapshot, Map<Object, Integer> newOrdinal, int newSize, List<String> notes) {
        int patched = 0;
        for (SwitchCache cache : snapshot.caches) {
            int[] next = cache.permute(snapshot, newOrdinal, newSize);
            Object raw = Reflect.peekStatic(Reflect.field(cache.holder, cache.fieldName));
            if (!(raw instanceof int[] observed) || cache.arrayIdentity != null && raw != cache.arrayIdentity
                    || !java.util.Arrays.equals(observed,cache.values))
                throw new IllegalStateException("switch 映射在提交前变化，拒绝覆盖：" + cache.describe());
            if (raw instanceof int[] current && current.length == next.length) {
                System.arraycopy(next, 0, current, 0, next.length);
                patched++;
                continue;
            }
            if (Reflect.putStatic(cache.holder, cache.fieldName, next)) {
                patched++;
            } else {
                throw new IllegalStateException("switch 映射写回失败：" + cache.describe());
            }
        }
        return patched;
    }

    /** 供自检使用：数组长度是否覆盖全部 ordinal。 */
    public static List<String> audit(Snapshot snapshot, int size) {
        List<String> problems = new ArrayList<>();
        for (SwitchCache cache : snapshot.caches) {
            if (cache.values.length < size) {
                problems.add(cache.describe() + " 长度不足（" + cache.values.length + " < " + size + "）");
            }
        }
        return problems;
    }

    /** 便于外部构造 identity 映射。 */
    public static IdentityHashMap<Object, Integer> identityOrdinals(List<Entry> ordered) {
        IdentityHashMap<Object, Integer> map = new IdentityHashMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            map.put(ordered.get(i).element, i);
        }
        return map;
    }
}
