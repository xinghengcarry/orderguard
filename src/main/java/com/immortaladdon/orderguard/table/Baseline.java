package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.core.CoreProfiles;
import com.immortaladdon.orderguard.core.ForgeCoreSource;
import com.immortaladdon.orderguard.runtime.FailureCode;
import java.nio.file.Files;
import java.util.*;

/** Per-table native archive baselines; transformed runtime tables are never inputs. */
public final class Baseline {
    private static final Map<String,List<String>> selected=new LinkedHashMap<>();
    private static final Map<String,String> signatures=new LinkedHashMap<>();
    private static final Map<String,String> errors=new LinkedHashMap<>();
    private static final Set<String> transientFailures=new HashSet<>();
    private static final Map<String,Integer> attempts=new HashMap<>();
    private static String source="unknown";
    private Baseline() { }

    /** Explicit whole-profile preloading, retained for diagnostics and offline tools.
     * Individual consumers should use of(table) to avoid unrelated dependencies. */
    public static synchronized void load() {
        RuntimeException failure=null;
        for(String table:CoreProfiles.TABLES)try{of(table);}catch(RuntimeException problem){if(failure==null)failure=problem;else failure.addSuppressed(problem);}
        if(failure!=null)throw failure;
    }
    public static synchronized List<String> of(String table) {
        int index=CoreProfiles.TABLES.indexOf(table);
        if(index<0)throw new IllegalArgumentException("Unknown native table: "+table);
        var cached=selected.get(table);if(cached!=null)return cached;
        if(errors.containsKey(table))throw new IllegalStateException(errors.get(table));
        attempts.merge(table,1,Integer::sum);
        try {
            var file=ForgeCoreSource.loadedFile();source=file.getFilePath().toString();
            String entry=CoreProfiles.CLASSES.get(index);
            // Resolve through the immortal-owned raw file, never ClassLoader runtime bytes.
            byte[] bytes=Files.readAllBytes(file.findResource(entry.split("/")));
            signatures.put(entry,CoreProfiles.sha256(bytes));
            var keys=CoreProfiles.nativeTable(Map.of(entry,bytes),table);
            selected.put(table,keys);errors.remove(table);transientFailures.remove(table);
            OrderGuardMod.LOG.info("[序衡] 核心原生基线 {}：{} 项；来源 {}",table,keys.size(),source);
            return keys;
        }catch(Exception|LinkageError failure) {
            if(failure instanceof java.io.IOException||failure instanceof java.io.UncheckedIOException)transientFailures.add(table);
            String error="核心原生基线读取失败 ["+table+"]："+failure.getMessage();errors.put(table,error);
            OrderGuardMod.LOG.error("[序衡] {}；来源 {}；原始类指纹 {}",error,source,signatures);
            throw new IllegalStateException(error,failure);
        }
    }
    /** Stage boundaries may retry only failed I/O, at most three attempts per table. */
    public static synchronized void retryTransientRead() {
        for(String table:transientFailures)if(attempts.getOrDefault(table,0)<3)errors.remove(table);
    }
    // Metadata remains safe even when a different table cannot be parsed.
    public static synchronized String coreVersion(){return selected.isEmpty()?"unknown":"当前核心原生注册顺序";}
    public static synchronized String profileId(){return selected.isEmpty()?"unknown":"native-registration";}
    public static synchronized String source(){return source;}
    public static synchronized String error(){return errors.isEmpty()?null:String.join("；",errors.values());}
    public static synchronized FailureCode failureCode(){return errors.isEmpty()?FailureCode.NONE:FailureCode.BASELINE_READ_FAILED;}
    public static synchronized Map<String,String> signatures(){return Collections.unmodifiableMap(new LinkedHashMap<>(signatures));}
}
