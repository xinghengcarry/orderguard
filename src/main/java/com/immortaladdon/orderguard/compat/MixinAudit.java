package com.immortaladdon.orderguard.compat;

import com.google.gson.*;
import java.util.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** 静态检查注入的竞争与覆盖；可串联的修改器和普通 Inject 不因共享位置而报冲突。 */
final class MixinAudit {
    private record Site(String kind, String target, int ordinal, String slice, int opcode, String shift) {
        String family() { return kind.startsWith("INVOKE") ? "INVOKE" : kind; }
        boolean exact() { return target.startsWith("L") && target.contains(";") && !target.contains("*"); }
        boolean overlaps(Site b) {
            if (!family().equals(b.family())) return false;
            if (!target.isEmpty() && !b.target.isEmpty() && !target.contains("*") && !b.target.contains("*") && !target.equals(b.target)) return false;
            if (opcode >= 0 && b.opcode >= 0 && opcode != b.opcode) return false;
            return !sameOrigin(b) || ordinal < 0 || b.ordinal < 0 || ordinal == b.ordinal;
        }
        boolean sameOrigin(Site b) {
            // slice 里存的是「切片内容指纹」（见 sliceKey），不是注解 id：id 只在同一方法内有意义，
            // 跨 DLC 比较必须比 from/to 本身，否则两个完全相同的切片会被当成不同来源而漏报。
            return !slice.startsWith("ref:") && !slice.startsWith("any:")
                    && slice.equals(b.slice) && kind.equals(b.kind) && target.equals(b.target)
                    && opcode == b.opcode && shift.equals(b.shift) && (exact() && b.exact() || Set.of("HEAD", "RETURN", "TAIL").contains(kind));
        }
        boolean review(Site b) { return !sameOrigin(b) || !shift.isEmpty() || !kind.equals(b.kind); }
    }
    private record Hook(String source, String mixin, String target, String method, String kind, Site site,
                        String gate, boolean cancellable, boolean unconditionalCancel, int priority, int index, String variable) { }
    private final List<Hook> hooks = new ArrayList<>();
    int size() { return hooks.size(); }
    private static final Set<String> KINDS = Set.of("Inject", "Redirect", "Overwrite", "ModifyArg", "ModifyArgs", "ModifyVariable",
            "ModifyConstant", "ModifyExpressionValue", "ModifyReturnValue", "WrapOperation", "WrapWithCondition", "WrapMethod");

    void read(String source, ClassNode mixin, String gate, int configPriority, JsonObject mappings) {
        AnnotationNode declaration = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, "Mixin");
        if (declaration == null) return;
        Set<String> targets = new TreeSet<>();
        for (Object raw : list(value(declaration, "targets"))) targets.add(raw.toString().replace('.', '/'));
        for (Object raw : list(value(declaration, "value"))) if (raw instanceof Type type) targets.add(type.getInternalName());
        int priority = number(value(declaration, "priority"), configPriority);
        JsonObject refs = mappings.has(mixin.name.replace('/', '.')) ? mappings.getAsJsonObject(mixin.name.replace('/', '.'))
                : mappings.has(mixin.name) ? mappings.getAsJsonObject(mixin.name) : new JsonObject();
        for (MethodNode method : mixin.methods) for (AnnotationNode hook : annotations(method.visibleAnnotations, method.invisibleAnnotations)) {
            String kind = hook.desc.substring(hook.desc.lastIndexOf('/') + 1, hook.desc.length() - 1);
            if (!KINDS.contains(kind) || !(hook.desc.startsWith("Lorg/spongepowered/asm/mixin/") || hook.desc.startsWith("Lcom/llamalad7/mixinextras/"))) continue;
            List<?> selectors = kind.equals("Overwrite") ? List.of(method.name + method.desc) : list(value(hook, "method"));
            Map<String, String> sliceById = new LinkedHashMap<>();
            List<String> anonymousSlices = new ArrayList<>();
            for (Object rawSlice : list(value(hook, "slice"))) {
                if (!(rawSlice instanceof AnnotationNode slice)) continue;
                String key = sliceKey(slice);
                String id = Objects.toString(value(slice, "id"), "");
                if (id.isEmpty()) anonymousSlices.add(key); else sliceById.putIfAbsent(id, key);
            }
            List<Site> sites = new ArrayList<>();
            for (Object raw : list(value(hook, "at"))) if (raw instanceof AnnotationNode at) {
                Object shift = value(at, "shift");
                String shiftName = shift instanceof String[] names ? names[1] : "NONE";
                String slice = resolveSlice(Objects.toString(value(at, "slice"), ""), sliceById, anonymousSlices);
                sites.add(new Site(Objects.toString(value(at, "value"), ""), remap(refs, Objects.toString(value(at, "target"), "")),
                        number(value(at, "ordinal"), -1), slice, number(value(at, "opcode"), -1),
                        shiftName.equals("NONE") ? "" : shiftName + ":" + number(value(at, "by"), 0)));
            }
            if (sites.isEmpty()) {
                if (kind.equals("ModifyConstant")) {
                    for (Object raw : list(value(hook, "constant"))) if (raw instanceof AnnotationNode constant) {
                        String key = constantKey(constant);
                        sites.add(new Site("CONSTANT", key, number(value(constant, "ordinal"), -1), Objects.toString(value(constant, "slice"), ""), -1, ""));
                    }
                    if (sites.isEmpty()) sites.add(new Site("CONSTANT", "", -1, "", -1, ""));
                } else sites.add(new Site("METHOD", "", -1, "", -1, ""));
            }
            // @Slice 的默认 id 也是有效切片，不能把各自的 ordinal 当成同一个起点；
            // 这里不再用 "<slice>" 占位，Site 里直接是解析后的切片内容指纹。
            for (Object raw : selectors) for (String target : targets) for (Site site : sites) {
                String selector = remap(refs, raw.toString());
                if (selector.startsWith("L") && selector.contains(";")) selector = selector.substring(selector.indexOf(';') + 1);
                hooks.add(new Hook(source, mixin.name, target, selector, kind, site, gate, Boolean.TRUE.equals(value(hook, "cancellable")),
                        unconditionalCancellation(method), priority, number(value(hook, "index"), -1), variableKey(hook)));
            }
        }
    }
    /**
     * 切片指纹：只取 {@code from} / {@code to} 的内容，不含 {@code id}。
     *
     * <p>{@code id} 只是同一方法内的引用名，两个 DLC 各写各的 id 完全正常；
     * 判断"是不是同一个切片"必须比 from/to 本身。</p>
     */
    private static String sliceKey(AnnotationNode slice) {
        return atKey(node(value(slice, "from"))) + "|" + atKey(node(value(slice, "to")));
    }

    private static String atKey(AnnotationNode at) {
        if (at == null) {
            return "-";
        }
        Object shift = value(at, "shift");
        String shiftName = shift instanceof String[] names ? names[1] : "NONE";
        return Objects.toString(value(at, "value"), "") + "@" + Objects.toString(value(at, "target"), "")
                + "#" + number(value(at, "ordinal"), -1) + "#" + number(value(at, "opcode"), -1)
                + "#" + (shiftName.equals("NONE") ? "" : shiftName + ":" + number(value(at, "by"), 0));
    }

    /** {@code @At(slice="x")} 按 id 找；未指定且只有一个匿名切片时就是它。 */
    private static String resolveSlice(String ref, Map<String, String> byId, List<String> anonymous) {
        if (!ref.isEmpty()) {
            return byId.getOrDefault(ref, "ref:" + ref);
        }
        if (anonymous.size() == 1) {
            return anonymous.get(0);
        }
        if (!anonymous.isEmpty()) {
            return "any:" + String.join("&", anonymous);
        }
        return "";
    }

    private static AnnotationNode node(Object raw) {
        return raw instanceof AnnotationNode annotation ? annotation : null;
    }

    private static String constantKey(AnnotationNode constant) {
        for (String key : List.of("nullValue", "intValue", "floatValue", "longValue", "doubleValue", "stringValue", "classValue"))
            if (value(constant, key) != null) return key + "=" + value(constant, key);
        return "";
    }
    private static String variableKey(AnnotationNode hook) {
        return number(value(hook, "ordinal"), -1) + ":" + Boolean.TRUE.equals(value(hook, "argsOnly"));
    }
    private static boolean unconditionalCancellation(MethodNode method) {
        if (!method.tryCatchBlocks.isEmpty()) return false;
        boolean cancels = false;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof JumpInsnNode || instruction instanceof TableSwitchInsnNode || instruction instanceof LookupSwitchInsnNode) return false;
            if (instruction instanceof MethodInsnNode call && call.owner.startsWith("org/spongepowered/asm/mixin/injection/callback/")
                    && (call.name.equals("cancel") || call.name.equals("setReturnValue"))) cancels = true;
            if (instruction.getOpcode() >= org.objectweb.asm.Opcodes.IRETURN && instruction.getOpcode() <= org.objectweb.asm.Opcodes.RETURN) return cancels;
            if (instruction.getOpcode() == org.objectweb.asm.Opcodes.ATHROW) return false;
        }
        return cancels;
    }
    private static boolean unconditionalHead(Hook hook) { return hook.kind.equals("Inject") && hook.cancellable && hook.unconditionalCancel && hook.site.kind.equals("HEAD"); }
    List<CompatFinding> findings(Set<String> dlcSources) {
        Map<String, List<Hook>> targets = new TreeMap<>();
        for (Hook hook : hooks) targets.computeIfAbsent(hook.target, ignored -> new ArrayList<>()).add(hook);
        Map<String, CompatFinding> result = new TreeMap<>();
        for (List<Hook> group : targets.values()) for (int i = 0; i < group.size(); i++) for (int j = i + 1; j < group.size(); j++) {
            Hook a = group.get(i), b = group.get(j);
            if (a.source.equals(b.source) || !dlcSources.contains(a.source) || !dlcSources.contains(b.source) || !sameMethod(a.method, b.method)) continue;
            boolean overwrite = a.kind.equals("Overwrite") || b.kind.equals("Overwrite");
            boolean wholeMethod = overwrite || a.kind.equals("WrapMethod") || b.kind.equals("WrapMethod")
                    || a.cancellable && a.site.kind.equals("HEAD") || b.cancellable && b.site.kind.equals("HEAD");
            if (!wholeMethod && !a.site.overlaps(b.site)) continue;
            boolean coordinated = a.gate.startsWith("verified-election:") && b.gate.startsWith("verified-election:") && !a.gate.equals(b.gate);
            boolean earlyCancel = unconditionalHead(a) || unconditionalHead(b);
            boolean exclusive = a.kind.equals("Redirect") && b.kind.equals("Redirect") || earlyCancel;
            boolean cancellation = a.kind.equals("Inject") && a.cancellable || b.kind.equals("Inject") && b.cancellable;
            boolean modification = !a.kind.equals("Inject") && !b.kind.equals("Inject");
            if (!overwrite && !exclusive && !cancellation && !modification) continue;
            if (a.kind.equals("ModifyArg") && b.kind.equals("ModifyArg") && a.index >= 0 && b.index >= 0 && a.index != b.index) continue;
            if (a.kind.equals("ModifyVariable") && b.kind.equals("ModifyVariable") && a.index >= 0 && b.index >= 0 && a.index != b.index) continue;
            boolean conditional = a.gate.equals("plugin-controlled") || b.gate.equals("plugin-controlled");
            boolean review = !overwrite && !exclusive || conditional || !overwrite && !earlyCancel && a.site.review(b.site)
                    || ambiguousMethod(a.method, b.method);
            String prefix = coordinated ? "COORDINATED_MIXIN:" : review ? "REVIEW_MIXIN:" : "COMPETING_MIXIN:";
            List<String> sources = java.util.stream.Stream.of(a.source, b.source).distinct().sorted().toList();
            // 同一对 DLC 在一个方法上的多个调用点合并，证据仍完整保留。
            String code = prefix + a.target + ":" + java.util.stream.Stream.of(a.method, b.method).sorted().findFirst().orElse("") + ":" + sources;
            String title = coordinated ? "兼容注入已协调" : review ? "DLC 注入可能互相影响（待核验）" : "DLC 注入抢占同一功能";
            String evidence = a.target.replace('/', '.') + "." + a.method + "；" + a.mixin + " [" + a.kind + ", priority=" + a.priority + "] / "
                    + b.mixin + " [" + b.kind + ", priority=" + b.priority + "]；调用点：" + a.site + " / " + b.site
                    + (conditional ? "。插件启用条件未核验。" : coordinated ? "。已核验选举代码，只启用一个兼容副本。"
                    : review ? "。静态重叠，不代表已确认冲突；请检查注入顺序和执行条件。" : "。可能覆盖或跳过另一 DLC 的逻辑。")
                    + (a.kind.equals("ModifyVariable") || b.kind.equals("ModifyVariable") ? " 局部变量：" + a.index + "/" + a.variable + "，" + b.index + "/" + b.variable : "");
            CompatFinding finding = new CompatFinding(code, coordinated || review ? CompatFinding.Level.INFO : CompatFinding.Level.WARNING, title, evidence, sources, false);
            result.merge(code, finding, (left, right) -> left.detail().contains(right.detail()) ? left
                    : new CompatFinding(code, left.level(), left.title(), left.detail() + "\n" + right.detail(), sources, false));
        }
        return List.copyOf(result.values());
    }
    private static boolean sameMethod(String a, String b) {
        String left = a.contains("(") ? a.substring(0, a.indexOf('(')) : a;
        String right = b.contains("(") ? b.substring(0, b.indexOf('(')) : b;
        if (left.contains("*") && right.contains("*")) return true;
        if (left.contains("*") || right.contains("*")) return glob(left, right) || glob(right, left);
        return left.equals(right) && (a.contains("*") || b.contains("*") || !a.contains("(") || !b.contains("(") || a.equals(b));
    }
    private static boolean glob(String pattern, String name) {
        String regex = Arrays.stream(pattern.split("\\*", -1)).map(java.util.regex.Pattern::quote).collect(java.util.stream.Collectors.joining(".*"));
        return name.matches(regex);
    }
    private static boolean ambiguousMethod(String a, String b) { return a.contains("*") || b.contains("*") || a.contains("(") != b.contains("("); }
    private static String remap(JsonObject refs, String key) { return refs.has(key) && refs.get(key).isJsonPrimitive() ? refs.get(key).getAsString() : key; }
    private static int number(Object value, int fallback) { return value instanceof Number number ? number.intValue() : fallback; }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : value == null ? List.of() : List.of(value); }
    private static Object value(AnnotationNode annotation, String key) {
        if (annotation.values != null) for (int i = 0; i < annotation.values.size(); i += 2) if (key.equals(annotation.values.get(i))) return annotation.values.get(i + 1);
        return null;
    }
    private static List<AnnotationNode> annotations(List<AnnotationNode> a, List<AnnotationNode> b) {
        List<AnnotationNode> result = new ArrayList<>(); if (a != null) result.addAll(a); if (b != null) result.addAll(b); return result;
    }
    private static AnnotationNode annotation(List<AnnotationNode> a, List<AnnotationNode> b, String name) {
        return annotations(a, b).stream().filter(n -> n.desc.endsWith("/" + name + ";")).findFirst().orElse(null);
    }
}
