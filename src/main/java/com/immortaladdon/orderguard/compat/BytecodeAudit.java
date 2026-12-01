package com.immortaladdon.orderguard.compat;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** 只解析已加载扩展 JAR 的字节码，不加载或初始化第三方类。 */
public final class BytecodeAudit {
    public record Archive(String source, Path path) { }
    private record Definition(String source, String hash, ClassNode type) { }
    public static final class Scan {
        public final List<CompatFinding> findings = new ArrayList<>();
        private final Map<String, List<Definition>> definitions = new TreeMap<>();
        private final Map<String, Set<String>> references = new HashMap<>();
        private final MixinAudit mixins = new MixinAudit();
        public final Set<String> dlcSources = new TreeSet<>();
        public int archivesScanned;
        public int mixinHooks() { return mixins.size(); }
        public boolean complete = true;
        public int adapterSignatures;
        public List<String> sources(String key) { return references.getOrDefault(key, Set.of()).stream().sorted().toList(); }
        private void incomplete(String code, String title, String detail, String source) {
            complete = false;
            findings.add(new CompatFinding(code, CompatFinding.Level.WARNING, title, detail, List.of(source), false));
        }
    }
    private BytecodeAudit() { }
    public static Scan scan(List<Archive> archives, boolean client) {
        return scan(archives, client, archives.stream().map(Archive::source).collect(java.util.stream.Collectors.toSet()));
    }
    /** 先通过依赖与核心引用识别 DLC，再扫描 DLC；无关模组的解析失败不会污染检测结果。 */
    public static Scan scan(List<Archive> archives, boolean client, Set<String> knownDlcSources) {
        return scan(archives, client, knownDlcSources, Set.of());
    }
    public static Scan scan(List<Archive> archives, boolean client, Set<String> knownDlcSources, Set<String> activeConfigs) {
        Scan scan = new Scan();
        scan.dlcSources.addAll(knownDlcSources);
        for (Archive archive : archives) {
            if (!isDlcArchive(archive, knownDlcSources)) continue;
            scan.dlcSources.add(archive.source);
            try (JarFile jar = new JarFile(archive.path.toFile())) {
                scan.archivesScanned++;
                Map<String, ClassNode> local = new HashMap<>();
                Map<String, String> hashes = new HashMap<>();
                Set<String> configs = new TreeSet<>();
                Set<String> declaredConfigs = new TreeSet<>();
                Manifest manifest = jar.getManifest();
                if (manifest != null) {
                    String declared = manifest.getMainAttributes().getValue("MixinConfigs");
                    if (declared != null) for (String name : declared.split(",")) if (!name.isBlank()) declaredConfigs.add(name.trim());
                }
                configs.addAll(declaredConfigs);
                for (JarEntry entry : Collections.list(jar.entries())) {
                    String name = entry.getName();
                    // 配置可能不叫 mixins.json；refmap/普通资源不能当成已声明的配置。
                    if (name.endsWith(".json") && entry.getSize() <= 1_048_576) {
                        try (InputStream input = jar.getInputStream(entry); Reader reader = new InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)) {
                            JsonElement json = JsonParser.parseReader(reader);
                            if (json.isJsonObject()) {
                                JsonObject obj = json.getAsJsonObject();
                                if (obj.has("mixins") || obj.has("client") && obj.get("client").isJsonArray() || obj.has("server") && obj.get("server").isJsonArray()) configs.add(name);
                            }
                        } catch (IOException | RuntimeException ignored) { /* 非 Mixin JSON 不影响检测 */ }
                    }
                    if (!name.endsWith(".class") || name.startsWith("META-INF/") || name.equals("module-info.class")) continue;
                    byte[] bytes;
                    try (InputStream stream = jar.getInputStream(entry)) { bytes = stream.readAllBytes(); }
                    String pool = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (pool.contains("com/tearhpi/immortal/") || pool.contains("com.tearhpi.immortal.") || pool.contains("com/immortaldlc/")
                            || pool.contains("com.immortaldlc.")) scan.dlcSources.add(archive.source);
                    ClassNode type = read(bytes); local.put(type.name, type);
                    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                    hashes.put(type.name, hash);
                    scan.definitions.computeIfAbsent(type.name, ignored -> new ArrayList<>()).add(new Definition(archive.source, hash, type));
                    for (FieldNode field : type.fields) if (field.value instanceof String key) reference(scan, key, archive.source);
                    for (MethodNode method : type.methods) for (AbstractInsnNode instruction : method.instructions)
                        if (instruction instanceof LdcInsnNode constant && constant.cst instanceof String key) reference(scan, key, archive.source);
                        else if (instruction instanceof MethodInsnNode call && call.owner.equals("org/spongepowered/asm/mixin/Mixins") && call.name.equals("addConfiguration")) {
                            AbstractInsnNode previous = instruction.getPrevious();
                            while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
                            if (previous instanceof LdcInsnNode constant && constant.cst instanceof String config) declaredConfigs.add(config);
                        }
                }
                configs.addAll(declaredConfigs);
                // JAR 可能携带其他加载器/未启用的配置；以清单、注册调用与运行时配置为准。
                // 无任何声明的老式扩展仍保留配置发现能力。
                if (!declaredConfigs.isEmpty()) configs.removeIf(name -> !declaredConfigs.contains(name) && !activeConfigs.contains(name));
                for (String name : configs) {
                    JarEntry entry = jar.getJarEntry(name);
                    if (entry == null) { scan.incomplete("MIXIN_CONFIG:" + archive.source + ":" + name, "声明的注入配置不存在", name, archive.source); continue; }
                    if (entry.getSize() > 1_048_576) { scan.incomplete("MIXIN_CONFIG_SIZE:" + archive.source + ":" + name, "注入配置过大，未完成检测", name, archive.source); continue; }
                    JsonObject config;
                    try (InputStream stream = jar.getInputStream(entry); Reader reader = new InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8)) {
                        JsonElement value = JsonParser.parseReader(reader);
                        if (!value.isJsonObject()) { scan.incomplete("MIXIN_CONFIG:" + archive.source + ":" + name, "注入配置格式错误", name, archive.source); continue; }
                        config = value.getAsJsonObject();
                    }
                    JsonObject mappings = new JsonObject();
                    if (config.has("refmap") && !config.get("refmap").getAsString().isBlank()) {
                        String refName = config.get("refmap").getAsString();
                        JarEntry ref = jar.getJarEntry(refName);
                        if (ref == null) scan.incomplete("MIXIN_REFMAP:" + archive.source + ":" + refName, "注入映射文件缺失", refName, archive.source);
                        else try (InputStream input = jar.getInputStream(ref); Reader reader = new InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)) {
                            JsonObject map = JsonParser.parseReader(reader).getAsJsonObject();
                            if (map.has("mappings")) mappings = map.getAsJsonObject("mappings");
                            if (map.has("data") && map.getAsJsonObject("data").has("searge")) mappings = map.getAsJsonObject("data").getAsJsonObject("searge");
                        } catch (IOException | RuntimeException failure) { scan.incomplete("MIXIN_REFMAP:" + archive.source + ":" + refName, "注入映射读取失败", failure.toString(), archive.source); }
                    }
                    String gate = VerifiedGates.classify(config.has("plugin") ? config.get("plugin").getAsString() : "", hashes);
                    for (String group : List.of("mixins", client ? "client" : "server")) if (config.has(group)) {
                        for (JsonElement value : config.getAsJsonArray(group)) {
                            String prefix = config.has("package") && !config.get("package").getAsString().isBlank() ? config.get("package").getAsString() + "." : "";
                            String className = (prefix + value.getAsString()).replace('.', '/');
                            ClassNode mixin = local.get(className);
                            if (mixin == null) { scan.incomplete("MIXIN_CLASS:" + className, "注入配置引用的类缺失", className, archive.source); continue; }
                            int priority = config.has("priority") ? config.get("priority").getAsInt() : 1000;
                            scan.mixins.read(archive.source, mixin, gate, priority, mappings);
                        }
                    }
                }
            } catch (Exception | LinkageError failure) {
                scan.incomplete("ARCHIVE_SCAN:" + archive.source, "扩展文件检测未完成",
                        archive.path.getFileName() + "：" + failure.getClass().getSimpleName() + " " + String.valueOf(failure.getMessage()), archive.source);
            }
        }
        for (var entry : scan.definitions.entrySet()) {
            List<Definition> classes = entry.getValue();
            if (classes.stream().noneMatch(d -> scan.dlcSources.contains(d.source))) continue;
            if (classes.stream().map(Definition::source).distinct().count() < 2 || classes.stream().map(Definition::hash).distinct().count() < 2) continue;
            scan.findings.add(new CompatFinding("DUPLICATE_CLASS:" + entry.getKey(), CompatFinding.Level.WARNING,
                    "多个 DLC 提供了不同的同名类", entry.getKey().replace('/', '.') + "。类内容不同，加载结果可能取决于来源顺序。",
                    classes.stream().map(Definition::source).distinct().sorted().toList(), false));
        }
        scan.findings.addAll(scan.mixins.findings(scan.dlcSources));
        return scan;
    }
    private static boolean isDlcArchive(Archive archive, Set<String> knownDlcSources) {
        if (knownDlcSources.contains(archive.source)) return true;
        // 仅做轻量识别；光影、优化模组和它们的嵌套库不进入完整兼容扫描。
        try (JarFile jar = new JarFile(archive.path.toFile())) {
            for (JarEntry entry : Collections.list(jar.entries())) {
                if (!entry.getName().endsWith(".class") || entry.getName().startsWith("META-INF/")) continue;
                try (InputStream input = jar.getInputStream(entry)) {
                    String pool = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (pool.contains("com/tearhpi/immortal/") || pool.contains("com.tearhpi.immortal.")
                            || pool.contains("com/immortaldlc/") || pool.contains("com.immortaldlc.")) return true;
                }
            }
        } catch (Exception | LinkageError ignored) { /* 尚未识别为 DLC 的文件不产生兼容告警。 */ }
        return false;
    }
    private static void reference(Scan scan, String key, String source) {
        if (!key.isBlank() && key.length() <= 256) scan.references.computeIfAbsent(key, ignored -> new TreeSet<>()).add(source);
    }
    /** 核验序衡可选适配器的实际目标；缺失未安装的可选 DLC 属正常情况。 */
    public static void auditAdapters(Scan scan, List<byte[]> mixins, Archive core, Map<String, String> optionalOwners, Set<String> loadedIds) {
        try (JarFile jar = new JarFile(core.path.toFile())) {
            for (byte[] bytes : mixins) {
                ClassNode mixin = read(bytes);
                AnnotationNode declaration = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Mixin");
                if (declaration == null) continue;
                for (Object rawName : list(value(declaration, "targets"))) {
                    String name = rawName.toString().replace('.', '/');
                    ClassNode target = null;
                    List<Definition> candidates = scan.definitions.get(name);
                    if (candidates != null && !candidates.isEmpty()) target = candidates.get(0).type;
                    boolean isCore = name.startsWith("com/tearhpi/");
                    String owner = isCore ? core.source : optionalOwners.entrySet().stream().filter(e -> name.startsWith(e.getKey()))
                            .map(Map.Entry::getValue).findFirst().orElse("");
                    if (target == null && isCore) {
                        JarEntry entry = jar.getJarEntry(name + ".class");
                        if (entry != null) try (InputStream stream = jar.getInputStream(entry)) { target = read(stream.readAllBytes()); }
                    }
                    if (target == null) {
                        if (!isCore && renamedOptionalTargetPresent(scan, mixin, name)) continue;
                        if (isCore || ownerLoaded(owner, loadedIds)) scan.findings.add(apiFinding(name, mixin.name, "适配目标类缺失", List.of(owner)));
                        continue;
                    }
                    auditMembers(scan, mixin, target, owner);
                }
            }
        } catch (Exception | LinkageError failure) { scan.incomplete("ADAPTER_SCAN", "关键接口检测未完成", failure.toString(), core.source); }
    }
    /** Old/new Leiyu names are alternatives only when this Pseudo mixin declares both and the other class exists. */
    private static boolean renamedOptionalTargetPresent(Scan scan, ClassNode mixin, String missing) {
        if (annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Pseudo") == null) return false;
        String alternative = switch (missing) {
            case "com/immortaladdon/thunderwalker/dcr/DcrProfessionSwitch" -> "com/immortaladdon/leiyu/dcr/DcrProfessionSwitch";
            case "com/immortaladdon/leiyu/dcr/DcrProfessionSwitch" -> "com/immortaladdon/thunderwalker/dcr/DcrProfessionSwitch";
            case "com/immortaladdon/thunderwalker/ThunderWalkerProfession" -> "com/immortaladdon/leiyu/LeiyuProfession";
            case "com/immortaladdon/leiyu/LeiyuProfession" -> "com/immortaladdon/thunderwalker/ThunderWalkerProfession";
            default -> "";
        };
        if (alternative.isEmpty() || !scan.definitions.containsKey(alternative)) return false;
        AnnotationNode declaration = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Mixin");
        return list(value(declaration, "targets")).stream().map(Object::toString).map(name -> name.replace('.', '/'))
                .anyMatch(alternative::equals);
    }
    private static void auditMembers(Scan scan, ClassNode mixin, ClassNode target, String owner) {
        for (MethodNode handler : mixin.methods) {
            AnnotationNode inject = annotation(handler.visibleAnnotations, handler.invisibleAnnotations, "Inject");
            AnnotationNode redirect = annotation(handler.visibleAnnotations, handler.invisibleAnnotations, "Redirect");
            AnnotationNode variable = annotation(handler.visibleAnnotations, handler.invisibleAnnotations, "ModifyVariable");
            AnnotationNode shadow = annotation(handler.visibleAnnotations, handler.invisibleAnnotations, "Shadow");
            if (shadow != null && target.methods.stream().noneMatch(m -> m.name.equals(handler.name) && m.desc.equals(handler.desc)))
                scan.findings.add(apiFinding(target.name, mixin.name, "Shadow 方法缺失：" + handler.name + handler.desc, List.of(owner)));
            AnnotationNode hook = inject != null ? inject : redirect != null ? redirect : variable;
            if (hook == null) continue;
            {
                List<String> selectors = list(value(hook, "method")).stream().map(Object::toString).toList();
                List<MethodNode> methods = target.methods.stream().filter(m -> selectors.contains(m.name) || selectors.contains(m.name + m.desc)).toList();
                AnnotationNode declaration = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Mixin");
                List<String> otherTargets = list(value(declaration, "targets")).stream().map(Object::toString).map(n -> n.replace('.', '/'))
                        .filter(n -> !n.equals(target.name)).toList();
                for (String selector : selectors) {
                    // A shared adapter may declare signatures containing another target's nested enum.
                    // Those are alternatives for that other class, not missing methods in this target.
                    boolean foreignAlternative = otherTargets.stream().anyMatch(n -> selector.contains("L" + n + "$"));
                    // Shared multi-target event adapters declare a union: different classes own different handlers.
                    boolean otherOwns = otherTargets.stream().map(scan.definitions::get).filter(Objects::nonNull).flatMap(List::stream)
                            .flatMap(d -> d.type.methods.stream()).anyMatch(m -> selector.equals(m.name) || selector.equals(m.name + m.desc));
                    if (!foreignAlternative && !otherOwns && methods.stream().noneMatch(m -> selector.equals(m.name) || selector.equals(m.name + m.desc)))
                        scan.findings.add(apiFinding(target.name, mixin.name, "部分适配方法缺失：" + selector, List.of(owner)));
                }
                for (MethodNode method : methods) {
                    String selector = method.name + method.desc;
                    scan.adapterSignatures++;
                    if (inject != null) {
                        Type[] args = Type.getArgumentTypes(method.desc), actual = Type.getArgumentTypes(handler.desc);
                        String callback = Type.getReturnType(method.desc).equals(Type.VOID_TYPE) ? "CallbackInfo" : "CallbackInfoReturnable";
                        int callbackIndex = actual.length == 1 ? 0 : args.length;
                        boolean captures = actual.length > args.length + 1 && value(inject, "locals") instanceof String[] capture
                                && !capture[1].equals("NO_CAPTURE");
                        boolean valid = actual.length > callbackIndex && actual[callbackIndex].getClassName().endsWith("." + callback)
                                && (actual.length == 1 || actual.length == args.length + 1 || captures)
                                // @Inject 的 handler 必须是 void：Mixin 只在 return 是 void 时才允许注入，
                                // 不校验会把"静态检查通过、启动时才 InjectionError"的 handler 放过去。
                                && Type.getReturnType(handler.desc).equals(Type.VOID_TYPE)
                                && (method.access & Opcodes.ACC_STATIC) == (handler.access & Opcodes.ACC_STATIC);
                        if (valid && actual.length > 1) for (int i = 0; i < args.length; i++)
                            if (!actual[i].equals(args[i]) && !actual[i].equals(Type.getType(Object.class))) valid = false;
                        if (!valid) scan.findings.add(apiFinding(target.name, mixin.name, "注入参数／返回值不匹配：" + selector, List.of(owner)));
                    } else if (variable != null) {
                        Type[] actual = Type.getArgumentTypes(handler.desc);
                        boolean valid = actual.length == 1 && actual[0].equals(Type.getReturnType(handler.desc))
                                && (method.access & Opcodes.ACC_STATIC) == (handler.access & Opcodes.ACC_STATIC);
                        if (!valid) scan.findings.add(apiFinding(target.name, mixin.name, "局部变量过滤签名不匹配：" + selector, List.of(owner)));
                    } else if (value(redirect, "at") instanceof AnnotationNode at) {
                        String invoke = Objects.toString(value(at, "target"), "");
                        boolean found = false;
                        for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof MethodInsnNode call
                                && invoke.equals("L" + call.owner + ";" + call.name + call.desc)) {
                            found = true;
                            if (call.getOpcode() != Opcodes.INVOKESTATIC || !handler.desc.equals(call.desc))
                                scan.findings.add(apiFinding(target.name, mixin.name, "重定向签名不匹配：" + invoke, List.of(owner)));
                        }
                        if (!found) scan.findings.add(apiFinding(target.name, mixin.name, "重定向调用点缺失：" + invoke, List.of(owner)));
                    }
                }
            }
        }
        for (FieldNode field : mixin.fields) if (annotation(field.visibleAnnotations, field.invisibleAnnotations, "Shadow") != null
                && target.fields.stream().noneMatch(f -> f.name.equals(field.name) && f.desc.equals(field.desc)))
            scan.findings.add(apiFinding(target.name, mixin.name, "Shadow 字段缺失：" + field.name, List.of(owner)));
    }
    private static CompatFinding apiFinding(String target, String mixin, String detail, List<String> sources) {
        return new CompatFinding("ADAPTER:" + mixin + ":" + target + ":" + detail, CompatFinding.Level.WARNING,
                "DLC 版本与内容开关适配接口不匹配", target.replace('/', '.') + "；" + detail + "。相关开关可能无法完整生效。", sources, false);
    }
    /** 合并包使用 leiyu modid，旧独立雷狱仍可能以 thunderwalker 身份加载。 */
    private static boolean ownerLoaded(String owner, Set<String> loadedIds) {
        if (owner == null || owner.isBlank()) return false;
        if (loadedIds.contains(owner)) return true;
        return "leiyu".equals(owner) && loadedIds.contains("thunderwalker")
                || "thunderwalker".equals(owner) && loadedIds.contains("leiyu");
    }
    private static ClassNode read(byte[] bytes) { ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES); return type; }
    private static AnnotationNode annotation(List<AnnotationNode> visible, List<AnnotationNode> invisible, String name) {
        for (List<AnnotationNode> annotations : List.of(visible == null ? List.<AnnotationNode>of() : visible, invisible == null ? List.<AnnotationNode>of() : invisible))
            for (AnnotationNode annotation : annotations) if (annotation.desc.endsWith("/" + name + ";")) return annotation;
        return null;
    }
    private static Object value(AnnotationNode annotation, String key) {
        if (annotation.values != null) for (int i = 0; i < annotation.values.size(); i += 2) if (annotation.values.get(i).equals(key)) return annotation.values.get(i + 1);
        return null;
    }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : value == null ? List.of() : List.of(value); }
}
