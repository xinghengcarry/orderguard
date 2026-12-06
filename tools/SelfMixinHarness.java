import com.google.gson.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;

/** Uses the installed Mixin 0.8.5 transformer on actual release/DLC bytecode, without launching the game. */
public final class SelfMixinHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--registration-guard")) {
            for (String name : List.of("com.immortaldlc.machina.PioneerPool", "com.immortaldlc.machina.MachinaTalents")) {
                for (boolean installedOnly : List.of(false, true)) {
                    try {
                        checkedTarget(Map.of(), name, installedOnly, true);
                        throw new IllegalStateException("missing registration was accepted: " + name);
                    } catch (AssertionError expected) {
                        checks++;
                    }
                }
                check(checkedTarget(Map.of(),name,true,false)==null,"absent optional owner may skip in installed mode");
            }
            System.out.println("MIXIN REGISTRATION GUARD PASS (" + checks + " checks)");
            return;
        }
        Class<?> services = MixinService.class;
        Method get = services.getDeclaredMethod("getInstance"); get.setAccessible(true);
        Object singleton = get.invoke(null);
        set(services, singleton, "service", new OfflineService());
        set(services, singleton, "propertyService", new Properties());
        MixinBootstrap.init();
        MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        MixinEnvironment env = MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("orderguard.mixins.json");
        Set<String> targets = targets("orderguard.mixins.json");
        int dcrCarriers = 0;
        for (String config : List.of("audit-taiji.json", "audit-stellaraxis.json", "audit-thunderwalker.json")) {
            String owner = config.substring("audit-".length(), config.length() - ".json".length());
            if (Boolean.getBoolean("orderguard.installedOnly")
                    && !present("com/immortaladdon/" + owner + "/dcr/mixin/DcrWeaponPoolMixin.class")) {
                System.out.println("SKIP optional DCR carrier absent: " + owner);
                continue;
            }
            Mixins.addConfiguration(config); targets.addAll(targets(config));
            dcrCarriers++;
        }
        if (!Boolean.getBoolean("orderguard.installedOnly") || present("plague.mixins.json")) {
            Mixins.addConfiguration("plague.mixins.json"); targets.addAll(targets("plague.mixins.json"));
        } else System.out.println("SKIP optional plague mixins: not installed");
        if(Boolean.getBoolean("orderguard.installedOnly")) targets.removeIf(target->{
            if(present(target.replace('.','/')+".class"))return false;
            System.out.println("SKIP optional target: "+target);return true;
        });
        Constructor<?> ctor = Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();
        ctor.setAccessible(true); IMixinTransformer transformer = (IMixinTransformer) ctor.newInstance();
        Path output = Path.of(System.getProperty("orderguard.mixinOutput", "build/audit-checks/self-mixin/transformed")); Files.createDirectories(output);
        Map<String,ClassNode> transformed = new TreeMap<>();
        for (String target : targets) {
            ClassNode node = new OfflineService().getClassNode(target);
            check(transformer.transformClass(env, target, node), "no transformation: " + target);
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); node.accept(writer);
            byte[] bytes = writer.toByteArray();
            ClassNode verified = new ClassNode(); new ClassReader(bytes).accept(verified, 0);
            for (MethodNode method : verified.methods) if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0) {
                new Analyzer<>(new BasicVerifier()).analyze(verified.name, method); checks++;
            }
            Path file = output.resolve(node.name + ".class"); Files.createDirectories(file.getParent()); Files.write(file, bytes);
            transformed.put(target, verified);
        }
        ClassNode combat = transformed.get("com.tearhpi.immortal.game.room.reward.CombatRewardTemplate");
        for (String methodName : List.of("randomWeapon", "randomEquipment")) {
            MethodNode method = combat.methods.stream().filter(m -> m.name.equals(methodName) && m.desc.contains(methodName.equals("randomWeapon") ? "ImmortalRarity" : ";II)")).findFirst().orElseThrow();
            int pool = -1, filter = -1, pick = -1, empty = -1, dcr = 0;
            for (int i = 0; i < method.instructions.size(); i++) if (method.instructions.get(i) instanceof MethodInsnNode call) {
                if (call.owner.equals("java/util/stream/Stream") && call.name.equals("toList")) pool = i;
                if (call.name.contains("orderguard$filter") || call.name.contains("orderguard$equipment")) filter = i;
                if (call.owner.equals("com/immortaladdon/orderguard/content/ContentPools") && call.name.equals("removedAll")) empty = i;
                if (call.name.contains("dcr$filterDisabledDlcWeapons")) dcr++;
                if (call.owner.equals("com/tearhpi/immortal/seed/RunSeeds") && call.name.equals("pick")) pick = i;
            }
            check(pool >= 0 && filter > pool && empty > filter && pick > empty, "core pool and RNG flow: " + methodName);
            check(returnBetween(method, empty, pick, Opcodes.ARETURN), "management-empty pool exits before RNG: " + methodName);
            boolean emptyStack = false;
            for (int i = empty + 1; i < pick; i++) if (method.instructions.get(i) instanceof FieldInsnNode field
                    && field.getOpcode() == Opcodes.GETSTATIC && field.owner.equals("net/minecraft/world/item/ItemStack")
                    && field.desc.equals("Lnet/minecraft/world/item/ItemStack;")) emptyStack = true;
            check(emptyStack, "management-empty pool returns ItemStack.EMPTY: " + methodName);
            if (methodName.equals("randomWeapon")) check(dcr == dcrCarriers, "all installed DCR weapon filters preserved");
        }
        ClassNode exploration = transformed.get("com.tearhpi.immortal.unknownarea.exploration.ExplorationEffects");
        for (String methodName : List.of("weaponPool", "armorPool")) {
            MethodNode method = exploration.methods.stream().filter(m -> m.name.equals(methodName)).findFirst().orElseThrow();
            int filter = -1, firstDcr = Integer.MAX_VALUE, dcr = 0;
            for (int i = 0; i < method.instructions.size(); i++) if (method.instructions.get(i) instanceof MethodInsnNode call) {
                if (call.name.contains("orderguard$filter")) filter = i;
                if (call.name.contains("dcr$filterDisabledDlcWeapons")) { firstDcr = Math.min(firstDcr, i); dcr++; }
            }
            check(filter >= 0 && filter < firstDcr, "exploration filter precedes callbacks: " + methodName);
            if (methodName.equals("weaponPool")) check(dcr == dcrCarriers, "all installed exploration callbacks preserved");
        }
        for (String holder : List.of("com.immortaldlc.core.DlcEvents$Hook", "com.immortaldlc.core.ContentRegistry$ManaHook")) {
            ClassNode callback = checkedTarget(transformed, holder);
            if(callback==null)continue;
            MethodNode accessor = method(callback, "listener");
            int wrap = callIndex(accessor, "orderguard$callback");
            check(wrap >= 0, "actual listener accessor wraps callbacks: " + holder);
            AbstractInsnNode last = accessor.instructions.getLast();
            while (last.getOpcode() < 0) last = last.getPrevious();
            check(last.getOpcode() == Opcodes.ARETURN, "listener object return preserved: " + holder);
        }
        ClassNode pioneer = checkedTarget(transformed, "com.immortaldlc.machina.PioneerPool");
        if(pioneer!=null) {
        MethodNode nodeStart = method(pioneer, "onNodeStart");
        int cardGuard = callIndex(nodeStart, "orderguard$card"), readQueue = callIndex(nodeStart, "text");
        check(cardGuard >= 0 && readQueue > cardGuard, "pioneer node guard precedes pending queue read");
        check(returnBetween(nodeStart, cardGuard, readQueue, Opcodes.RETURN), "disabled pioneer returns before consuming pending card");
        }
        ClassNode talents = checkedTarget(transformed, "com.immortaldlc.machina.MachinaTalents");
        if(talents!=null) {
        for (String[] query : List.of(new String[]{"hasCurrentDriver","orderguard$team","special"}, new String[]{"currentDriverLevel","orderguard$level","level"})) {
            MethodNode target = method(talents,query[0]);
            int guard=callIndex(target,query[1]), original=callIndex(target,query[2]);
            check(guard >= 0 && original > guard, "team gate precedes actual query: " + query[0]);
            check(returnBetween(target,guard,original,Opcodes.IRETURN), "disabled team query exits before reading saved talent: " + query[0]);
        }
        }
        System.out.println("SELF MIXIN TRANSFORM PASS (" + targets.size() + " actual targets, " + checks + " checks)");
    }
    private static boolean present(String resource) {
        return SelfMixinHarness.class.getClassLoader().getResource(resource)!=null;
    }
    private static ClassNode checkedTarget(Map<String,ClassNode> transformed, String name) {
        return checkedTarget(transformed,name,Boolean.getBoolean("orderguard.installedOnly"),present(name.replace('.','/')+".class"));
    }
    private static ClassNode checkedTarget(Map<String,ClassNode> transformed, String name, boolean installedOnly, boolean available) {
        if(installedOnly && !available)return null;
        ClassNode target=transformed.get(name);
        check(target!=null,"expected registered Mixin target missing: "+name);
        return target;
    }
    private static MethodNode method(ClassNode cls,String name) {
        return cls.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }
    private static int callIndex(MethodNode method,String fragment) {
        for (int i=0;i<method.instructions.size();i++)
            if (method.instructions.get(i) instanceof MethodInsnNode call
                    && (fragment.startsWith("orderguard$") ? call.name.contains(fragment) : call.name.equals(fragment))) return i;
        return -1;
    }
    private static boolean returnBetween(MethodNode method,int start,int end,int opcode) {
        for (int i=start+1;i<end;i++) if(method.instructions.get(i).getOpcode()==opcode) return true;
        return false;
    }
    private static Set<String> targets(String config) throws Exception {
        Set<String> out = new TreeSet<>();
        try (InputStream input = SelfMixinHarness.class.getClassLoader().getResourceAsStream(config)) {
            JsonObject json = JsonParser.parseString(new String(Objects.requireNonNull(input).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            List<JsonElement> selected = new ArrayList<>();
            for (String section : List.of("mixins", "client")) if (json.has(section)) json.getAsJsonArray(section).forEach(selected::add);
            for (JsonElement name : selected) {
                ClassNode cls = new OfflineService().getClassNode(json.get("package").getAsString() + "." + name.getAsString());
                for (AnnotationNode annotation : cls.invisibleAnnotations) if (annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) {
                    for (int i = 0; i < annotation.values.size(); i += 2) if (annotation.values.get(i).equals("targets")) {
                        @SuppressWarnings("unchecked") List<String> names = (List<String>) annotation.values.get(i + 1); out.addAll(names);
                    }
                    for (int i = 0; i < annotation.values.size(); i += 2) if (annotation.values.get(i).equals("value")) {
                        @SuppressWarnings("unchecked") List<Type> types = (List<Type>) annotation.values.get(i + 1); types.forEach(type -> out.add(type.getClassName()));
                    }
                }
            }
        }
        return out;
    }
    private static void set(Class<?> cls, Object instance, String name, Object value) throws Exception {
        Field field = cls.getDeclaredField(name); field.setAccessible(true); field.set(instance, value);
    }
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); }
    public static class OfflineService extends MixinServiceAbstract implements IClassProvider, IClassBytecodeProvider, ITransformerProvider {
        public String getName() { return "OrderguardOfflineAudit"; }
        public boolean isValid() { return true; }
        public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.DEFAULT; }
        public IClassProvider getClassProvider() { return this; }
        public IClassBytecodeProvider getBytecodeProvider() { return this; }
        public ITransformerProvider getTransformerProvider() { return this; }
        public IClassTracker getClassTracker() { return null; }
        public IMixinAuditTrail getAuditTrail() { return null; }
        public Collection<String> getPlatformAgents() { return List.of(); }
        public IContainerHandle getPrimaryContainer() { return new ContainerHandleVirtual("offline-audit"); }
        public InputStream getResourceAsStream(String name) { return SelfMixinHarness.class.getClassLoader().getResourceAsStream(name); }
        public URL[] getClassPath() { return new URL[0]; }
        public Class<?> findClass(String name) throws ClassNotFoundException { return findClass(name, false); }
        public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException { return Class.forName(name, initialize, SelfMixinHarness.class.getClassLoader()); }
        public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException { return findClass(name, initialize); }
        public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException { return getClassNode(name, true); }
        public ClassNode getClassNode(String name, boolean transformers) throws ClassNotFoundException, IOException {
            // Match the actual ModLauncher provider contract so this fixture
            // cannot silently accept a mode that fails at game startup.
            if (!transformers) throw new IllegalArgumentException("ModLauncher service does not currently support retrieval of untransformed bytecode");
            try (InputStream input = getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (input == null) throw new ClassNotFoundException(name);
                ClassNode node = new ClassNode(); new ClassReader(input).accept(node, 0); return node;
            }
        }
        public Collection<ITransformer> getTransformers() { return List.of(); }
        public Collection<ITransformer> getDelegatedTransformers() { return List.of(); }
        public void addTransformerExclusion(String name) { }
    }
    public static final class Properties implements IGlobalPropertyService {
        private record Key(String value) implements IPropertyKey { }
        private final Map<IPropertyKey,Object> values = new HashMap<>();
        public IPropertyKey resolveKey(String name) { return new Key(name); }
        @SuppressWarnings("unchecked") public <T> T getProperty(IPropertyKey key) { return (T) values.get(key); }
        public void setProperty(IPropertyKey key, Object value) { values.put(key, value); }
        public <T> T getProperty(IPropertyKey key, T fallback) { T value = getProperty(key); return value == null ? fallback : value; }
        public String getPropertyString(IPropertyKey key, String fallback) { Object value = getProperty(key); return value == null ? fallback : value.toString(); }
    }
}
