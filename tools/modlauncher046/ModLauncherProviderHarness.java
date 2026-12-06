import com.google.gson.*;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService.ITransformerLoader;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinLaunchPluginLegacy;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.service.*;
import org.spongepowered.asm.service.modlauncher.MixinServiceModLauncher;

/** Real Mixin/ModLauncher provider contract with an isolated, resource-only bottom loader.
 * Does not start ModLauncher, Forge, Minecraft, apply mixins, or initialise game/DLC classes. */
public final class ModLauncherProviderHarness {
    private static final String PLUGIN = "com.immortaladdon.orderguard.compat.ContentAdapterPlugin";
    private static final String CONTRACT_ERROR = "does not currently support retrieval of untransformed bytecode";
    private static int checks;
    private static final Map<String, Object> report = new LinkedHashMap<>();

    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        JsonObject config = JsonParser.parseString(Files.readString(input)).getAsJsonObject();
        report.put("status", "FAIL");
        report.put("javaVersion", System.getProperty("java.version"));
        report.put("boundary", "Real MixinServiceModLauncher + MixinLaunchPluginLegacy; reflective wiring only. "
                + "ITransformerLoader reads actual installed JAR resources without transformations. "
                + "No ModLauncher launcher/Forge lifecycle, Mixin application, target class definition, or gameplay.");
        Throwable error = null;
        try {
            run(config);
            report.put("status", "PASS");
        } catch (Throwable failure) {
            error = failure;
            report.put("error", failure.toString());
            failure.printStackTrace(System.out);
        } finally {
            report.put("checks", checks);
            Files.writeString(output, new GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create().toJson(report) + "\n");
        }
        System.out.println("MODLAUNCHER PROVIDER " + report.get("status") + " checks=" + checks);
        if (error != null) System.exit(1);
    }

    private static void run(JsonObject config) throws Exception {
        boolean legacy = config.get("expectLegacyFailure").getAsBoolean();
        List<URL> urls = new ArrayList<>();
        for (JsonElement path : config.getAsJsonArray("resourceArchives")) urls.add(Path.of(path.getAsString()).toUri().toURL());
        try (IsolatedResources loader = new IsolatedResources(urls.toArray(URL[]::new))) {
            ClassLoader previous = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(loader);
            ResourceTransformer bottom = new ResourceTransformer(loader);
            try {
                report.put("mixinCodeSource", source(MixinLaunchPluginLegacy.class));
                report.put("serviceCodeSource", source(MixinServiceModLauncher.class));
                report.put("modlauncherCodeSource", source(ITransformerLoader.class));
                check(source(MixinLaunchPluginLegacy.class).equals(Path.of(config.get("mixinJar").getAsString()).toUri()), "actual installed Mixin JAR");
                check(source(ITransformerLoader.class).equals(Path.of(config.get("modlauncherJar").getAsString()).toUri()), "actual installed ModLauncher JAR");
                MixinServiceModLauncher service = new MixinServiceModLauncher();
                MixinLaunchPluginLegacy provider = new MixinLaunchPluginLegacy();
                // initializeLaunch() would bootstrap the complete Mixin platform and Launcher.
                // Wire only its loader field, then use the production service's public onInit().
                set(MixinLaunchPluginLegacy.class, provider, "transformerLoader", bottom);
                service.onInit(provider);
                Method get = MixinService.class.getDeclaredMethod("getInstance");
                get.setAccessible(true);
                Object singleton = get.invoke(null);
                set(MixinService.class, singleton, "service", service);
                check(MixinService.getService() == service, "production service installed");
                check(service.getBytecodeProvider() == provider, "production provider returned by production service");
                report.put("providerClass", service.getBytecodeProvider().getClass().getName());
                report.put("serviceClass", MixinService.getService().getClass().getName());
                String probe = "com.tearhpi.immortal.game.room.reward.CombatRewardTemplate";
                int before = bottom.requests.size();
                try {
                    service.getBytecodeProvider().getClassNode(probe, false);
                    throw new AssertionError("real provider incorrectly accepted runTransformers=false");
                } catch (IllegalArgumentException expected) {
                    check(expected.getMessage().contains(CONTRACT_ERROR), "real provider rejects false with original error");
                    report.put("falseContractException", expected.toString());
                }
                check(bottom.requests.size() == before, "unsupported false mode never reaches bottom loader");
                check(service.getBytecodeProvider().getClassNode(probe).name.equals(probe.replace('.', '/')), "default overload reads actual core bytecode");
                Class<?> pluginClass = Class.forName(PLUGIN, true, loader);
                check(source(pluginClass).equals(Path.of(config.get("release").getAsString()).toUri()), "sole requested candidate defines plugin");
                IMixinConfigPlugin plugin = (IMixinConfigPlugin)pluginClass.getDeclaredConstructor().newInstance();
                JsonObject declaration;
                try (InputStream stream = loader.getResourceAsStream("orderguard.mixins.json")) {
                    declaration = JsonParser.parseString(new String(Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                }
                String pkg = declaration.get("package").getAsString();
                int onLoadBefore = bottom.requests.size();
                plugin.onLoad(pkg);
                report.put("onLoadResourceRequests", bottom.requests.size() - onLoadBefore);
                Map<String, String> initial = unsupported(pluginClass);
                report.put("unsupportedAfterOnLoad", initial);
                List<Map<String, Object>> decisions = new ArrayList<>();
                int pseudoPresent = 0, pseudoAbsent = 0, accepted = 0;
                String pseudoMixin = null;
                for (String section : List.of("mixins", "client", "server")) {
                    if (!declaration.has(section)) continue;
                    for (JsonElement item : declaration.getAsJsonArray(section)) {
                        String mixin = pkg + "." + item.getAsString();
                        ClassNode adapter = readResource(loader, mixin);
                        boolean pseudo = annotation(adapter, "Lorg/spongepowered/asm/mixin/Pseudo;") != null;
                        if (pseudo) pseudoMixin = mixin;
                        for (String target : targets(adapter)) {
                            boolean present = loader.getResource(target.replace('.', '/') + ".class") != null;
                            boolean apply = plugin.shouldApplyMixin(target, mixin);
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("mixin", mixin); row.put("target", target); row.put("pseudo", pseudo);
                            row.put("targetPresent", present); row.put("apply", apply);
                            decisions.add(row);
                            System.out.println("ADAPTER " + (apply ? "APPLY" : present ? "REJECT" : "ABSENT") + " " + target + " <- " + item.getAsString());
                            if (pseudo) { if (present) pseudoPresent++; else pseudoAbsent++; }
                            if (apply) accepted++;
                        }
                    }
                }
                Map<String, String> issues = unsupported(pluginClass);
                report.put("decisions", decisions);
                report.put("pseudoPresent", pseudoPresent); report.put("pseudoAbsent", pseudoAbsent);
                report.put("accepted", accepted); report.put("unsupportedAdapters", issues);
                report.put("unsupportedProfessions", pluginClass.getMethod("unsupportedProfessions").invoke(null));
                for (Map.Entry<String, String> issue : issues.entrySet()) System.out.println("UNSUPPORTED " + issue.getKey() + ": " + issue.getValue());
                Map<String, Object> disabled = new TreeMap<>();
                for (String profession : List.of("INVENTOR", "PLAGUE", "REDEEMER", "DUELIST", "MECHANICAL_PIONEER", "SENIOR_ENGINEER", "FANREN_CULTIVATOR", "RADIANT_CULTIVATOR", "TAIJI", "THUNDERWALKER", "LEIYU", "STELLAR_AXIS", "DEFAULT")) {
                    Object reason = pluginClass.getMethod("disabledReason", String.class).invoke(null, profession);
                    Optional<?> optional = (Optional<?>)reason;
                    disabled.put(profession, optional.map(Object::toString).orElse(null));
                }
                report.put("disabledReasonByProfession", disabled);
                check(pseudoPresent > 0, "installed optional targets actually exercised");
                check(pseudoMixin != null, "an actual pseudo adapter exists for absence contract");
                String missing = "orderguard.regression.absent.OptionalDlcTarget";
                check(loader.getResource(missing.replace('.', '/') + ".class") == null, "absence probe really missing");
                Map<String, String> beforeMissing = unsupported(pluginClass);
                boolean missingApply = plugin.shouldApplyMixin(missing, pseudoMixin);
                Map<String, String> afterMissing = unsupported(pluginClass);
                report.put("missingOptionalApplied", missingApply);
                report.put("missingOptionalPoisonedCapabilities", !beforeMissing.equals(afterMissing));
                check(!missingApply, "missing optional target does not apply");
                if (legacy) {
                    check(issues.values().stream().anyMatch(reason -> reason.contains(CONTRACT_ERROR)), "0.4.5 reproduces actual provider exception");
                    check(issues.keySet().stream().anyMatch(key -> key.startsWith("unresolved.optional.targets")), "0.4.5 capability discovery creates global unresolved failure");
                    check(accepted == 0, "0.4.5 provider fault rejects every declared target");
                    report.put("result", "LEGACY_FAILURE_REPRODUCED");
                } else {
                    check(issues.values().stream().noneMatch(reason -> reason.contains(CONTRACT_ERROR)), "candidate no longer requests unsupported provider mode");
                    check(issues.keySet().stream().noneMatch(key -> key.startsWith("unresolved.optional.targets")), "candidate has no global unresolved capability failure");
                    check(issues.isEmpty(), "all installed adapter capabilities supported; inspect unsupportedAdapters on failure");
                    check(beforeMissing.equals(afterMissing), "optional absence does not add a capability rejection");
                    for (Map<String, Object> row : decisions) {
                        if ((boolean)row.get("targetPresent")) check((boolean)row.get("apply"), "installed target accepted: " + row.get("target"));
                        else if ((boolean)row.get("pseudo")) check(!(boolean)row.get("apply"), "absent optional target skipped: " + row.get("target"));
                    }
                    report.put("result", "CANDIDATE_PROVIDER_PREFLIGHT_PASS");
                }
            } finally {
                report.put("bottomLoaderRequests", bottom.requests);
                report.put("bottomLoaderRequestCount", bottom.requests.size());
                report.put("targetDefinitionAttempts", loader.blocked);
                report.put("infrastructureOptionalDependencyProbes", loader.dependencyProbes);
                report.put("definedCandidateClasses", loader.defined);
                Thread.currentThread().setContextClassLoader(previous);
                check(loader.blocked.isEmpty(), "no Class.forName/loadClass target definition or initialization attempted");
                check(loader.defined.stream().allMatch(name -> name.equals(PLUGIN) || name.startsWith(PLUGIN + "$")), "only capability plugin classes were defined from candidate");
            }
        }
    }

    private static Map<String, String> unsupported(Class<?> cls) throws Exception {
        @SuppressWarnings("unchecked") Map<String, String> values = (Map<String, String>)cls.getMethod("unsupportedAdapters").invoke(null);
        return new TreeMap<>(values);
    }
    private static URI source(Class<?> cls) throws Exception { return cls.getProtectionDomain().getCodeSource().getLocation().toURI(); }
    private static void set(Class<?> cls, Object target, String name, Object value) throws Exception {
        Field field = cls.getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    private static void check(boolean condition, String label) {
        checks++; if (!condition) throw new AssertionError(label);
    }
    private static ClassNode readResource(ClassLoader loader, String name) throws IOException {
        try (InputStream stream = loader.getResourceAsStream(name.replace('.', '/') + ".class")) {
            ClassNode result = new ClassNode(); new ClassReader(Objects.requireNonNull(stream, name)).accept(result, 0); return result;
        }
    }
    private static AnnotationNode annotation(ClassNode node, String type) {
        for (List<AnnotationNode> list : Arrays.asList(node.visibleAnnotations, node.invisibleAnnotations)) {
            if (list != null) for (AnnotationNode value : list) if (value.desc.equals(type)) return value;
        }
        return null;
    }
    private static List<String> targets(ClassNode adapter) {
        AnnotationNode mixin = annotation(adapter, "Lorg/spongepowered/asm/mixin/Mixin;");
        List<String> names = new ArrayList<>();
        if (mixin == null || mixin.values == null) return names;
        for (int i = 0; i < mixin.values.size(); i += 2) {
            if (List.of("targets", "value").contains(mixin.values.get(i))) {
                for (Object item : (List<?>)mixin.values.get(i + 1)) names.add(item instanceof Type type ? type.getClassName() : item.toString());
            }
        }
        return names;
    }
    private static final class IsolatedResources extends URLClassLoader {
        final List<String> blocked = new ArrayList<>(), defined = new ArrayList<>(), dependencyProbes = new ArrayList<>();
        IsolatedResources(URL[] urls) { super(urls, ModLauncherProviderHarness.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (name.equals(PLUGIN) || name.startsWith(PLUGIN + "$")) {
                    Class<?> value = findLoadedClass(name);
                    if (value == null) { value = findClass(name); defined.add(name); }
                    if (resolve) resolveClass(value);
                    return value;
                }
                // All dependencies must already be on the infrastructure-only system classpath.
                // Never fall back to defining classes out of the game/DLC resource URLs.
                try { return getParent().loadClass(name); }
                catch (ClassNotFoundException absent) {
                    if (findResource(name.replace('.', '/') + ".class") != null
                            || name.startsWith("com.tearhpi.") || name.startsWith("com.immortal")
                            || name.startsWith("net.minecraft.") || name.startsWith("cn.blockforge.")
                            || name.startsWith("com.mydlc.") || name.startsWith("orderguard.regression.")) blocked.add(name);
                    else dependencyProbes.add(name);
                    throw absent;
                }
            }
        }
    }
    private static final class ResourceTransformer implements ITransformerLoader {
        private final IsolatedResources loader;
        final List<Map<String, Object>> requests = new ArrayList<>();
        ResourceTransformer(IsolatedResources loader) { this.loader = loader; }
        @Override public byte[] buildTransformedClassNodeFor(String name) throws ClassNotFoundException {
            String path = name.replace('.', '/') + ".class";
            URL resource = loader.getResource(path);
            Map<String, Object> request = new LinkedHashMap<>(); request.put("name", name); request.put("resource", resource == null ? null : resource.toString());
            requests.add(request);
            if (resource == null) throw new ClassNotFoundException(name);
            try (InputStream stream = resource.openStream()) {
                byte[] bytes = stream.readAllBytes();
                request.put("bytes", bytes.length);
                request.put("sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
                return bytes;
            } catch (Exception failure) { throw new ClassNotFoundException(name, failure); }
        }
    }
}
