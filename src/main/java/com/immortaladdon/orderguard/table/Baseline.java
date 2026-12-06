package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.core.CoreProfiles;
import com.immortaladdon.orderguard.core.ForgeCoreSource;
import com.immortaladdon.orderguard.runtime.FailureCode;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 从实际核心的原生注册身份与顺序读取基线，哈希仅用于诊断。 */
public final class Baseline {
    private static CoreProfiles.Profile selected;
    private static final Map<String, String> signatures = new LinkedHashMap<>();
    private static String source = "unknown";
    private static String error;
    private static FailureCode failureCode = FailureCode.NONE;
    private static boolean transientReadFailure;
    private static int attempts;

    private Baseline() { }

    public static synchronized void load() {
        if (selected != null) return;
        if (error != null) throw new IllegalStateException(error);
        attempts++;
        try {
            signatures.clear();
            var file = ForgeCoreSource.loadedFile();
            source = file.getFilePath().toString();
            // 直接读取归属 immortal 的模组文件；不读取已被 AT/Mixin 改写的运行时类。
            var raw = new LinkedHashMap<String, byte[]>();
            for (String name : CoreProfiles.CLASSES) {
                byte[] bytes = Files.readAllBytes(file.findResource(name.split("/")));
                raw.put(name, bytes);
                signatures.put(name, CoreProfiles.sha256(bytes));
            }
            var profile = CoreProfiles.fromNative(raw);
            OrderGuardMod.LOG.info("[序衡] 核心基线 {}（{}）：职业 {} / 天赋 {} / 词条 {} / 减益 {}",
                    profile.id(), profile.coreVersion(), profile.of("profession").size(),
                    profile.of("talent").size(), profile.of("tags").size(), profile.of("debuff").size());
            selected = profile;
            error = null;
            transientReadFailure = false;
            failureCode = FailureCode.NONE;
        } catch (Exception | LinkageError failure) {
            failureCode = failure instanceof CoreProfiles.UnsupportedException
                    ? FailureCode.CORE_PROFILE_UNSUPPORTED : FailureCode.BASELINE_READ_FAILED;
            transientReadFailure = failure instanceof java.io.IOException || failure instanceof java.io.UncheckedIOException;
            error = "核心基线识别失败，拒绝重排：" + failure.getMessage();
            OrderGuardMod.LOG.error("[序衡] {}；来源 {}；原始类指纹 {}", error, source, signatures);
            throw new IllegalStateException(error, failure);
        }
    }

    /** 仅阶段入口允许再次尝试；诊断读取和逐表 baseline() 不消耗重试。 */
    public static synchronized void retryTransientRead() {
        if (selected == null && transientReadFailure && attempts < 3) error = null;
    }

    public static synchronized List<String> of(String table) {
        load();
        return selected.of(table);
    }

    // 诊断读取不触发 load，保证识别失败后仍然能够写出报告。
    public static synchronized String coreVersion() { return selected == null ? "unknown" : selected.coreVersion(); }
    public static synchronized String profileId() { return selected == null ? "unknown" : selected.id(); }
    public static synchronized String source() { return source; }
    public static synchronized String error() { return error; }
    public static synchronized FailureCode failureCode() { return failureCode; }
    public static synchronized Map<String, String> signatures() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(signatures));
    }
}
