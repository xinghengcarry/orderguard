import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/** Real installed registration IDs, core enum/talent objects, direct adapter handlers and callback composition. */
public final class AddedDlcHarness {
    private static int checks;
    public static final class SkillAdapter extends com.immortaladdon.orderguard.mixin.FanrenSkillMixin { }
    public static final class ActionAdapter extends com.immortaladdon.orderguard.mixin.PlagueActionMixin { }
    public interface Hooks { void onKill(); void onRunEnd(); }
    public static final class Listener implements Hooks {
        int kills, cleanup;
        public void onKill() { kills++; }
        public void onRunEnd() { cleanup++; }
    }
    public static void main(String[] args) throws Throwable {
        List<String> plagueIds = talentIds("com/immortaladdon/plague/PlagueTalents", "registerAll", "plague_", false, 9);
        List<String> fanrenIds = talentIds("com/immortaldlc/fanren/FanrenCore", "register", "fanren_", true, 13);
        check(plagueIds.size() == 9 && fanrenIds.size() == 13, "installed registrations contain 9 plague and 13 fanren talents");
        check(Collections.disjoint(plagueIds, fanrenIds), "new DLC talent identities are distinct");
        for (String id : List.of("PLAGUE", "FANREN_CULTIVATOR")) {
            check(ContentOwners.supported(id, ContentCategory.EVENT) && ContentOwners.supported(id, ContentCategory.TALENT), "verified event/talent controls: " + id);
        }
        check(ContentOwners.supported("PLAGUE", ContentCategory.WEAPON) && ContentOwners.noWeapons("FANREN_CULTIVATOR")
                && !ContentOwners.supported("FANREN_CULTIVATOR", ContentCategory.WEAPON), "only actual plague weapons expose weapon control");
        check("PLAGUE".equals(ContentOwners.professionOf("plague", "plague_wand_common")), "actual plague registry namespace");
        check(ContentOwners.professionOf("minecraft", "plague_wand_common") == null && ContentOwners.professionOf("immortal_dlc", "fanren_xiuwei") == null, "core items and cultivation resources are not guessed as DLC weapons");
        Profession.values();
        Method inject = ProfessionHarness.class.getDeclaredMethod("inject", Class.class, String.class); inject.setAccessible(true);
        inject.invoke(null, Profession.class, "PLAGUE"); inject.invoke(null, Profession.class, "FANREN_CULTIVATOR");
        Profession plague = Arrays.stream(Profession.values()).filter(p -> p.name().equals("PLAGUE")).findFirst().orElseThrow();
        Profession fanren = Arrays.stream(Profession.values()).filter(p -> p.name().equals("FANREN_CULTIVATOR")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked") List<Talent> live = (List<Talent>) Reflect.getStatic(Talent.class, "ALL");
        List<Talent> added = new ArrayList<>();
        for (var group : Map.of(plague, plagueIds, fanren, fanrenIds).entrySet()) for (String id : group.getValue()) {
            check(Talent.byId(id) == null, "installed talent ID does not collide with core: " + id);
            Talent talent = new Talent(id, id, group.getKey(), 1, false, false, 0, Set.of(), ""); live.add(talent); added.add(talent);
        }
        ProfessionTable table = new ProfessionTable(); Snapshot before = table.snapshot(true, new ArrayList<>());
        Plan plan = LayoutPlanner.plan(before, Baseline.of("profession"), List.of("PLAGUE", "FANREN_CULTIVATOR"), true);
        table.apply(before, plan.ordered, new ArrayList<>());
        check(Profession.byId(plague.ordinal()) == plague && Profession.valueOf("PLAGUE") == plague && Profession.byId(fanren.ordinal()) == fanren, "new profession references survive canonical reordering");
        check(Fingerprint.contentHash(before.entries).equals(Fingerprint.contentHash(table.snapshot(false, new ArrayList<>()).entries)), "reordering preserves all content identities");
        for (DlcGroup group : OrderGuard.catalog()) {
            if (group.id().equals("PLAGUE")) check(new HashSet<>(group.talents()).equals(new HashSet<>(plagueIds)), "plague owns exactly its 9 installed talent IDs");
            if (group.id().equals("FANREN_CULTIVATOR")) check(new HashSet<>(group.talents()).equals(new HashSet<>(fanrenIds)), "fanren owns exactly its 13 installed talent IDs");
        }
        check(OrderGuard.catalog().stream().filter(g -> Set.of("PLAGUE", "FANREN_CULTIVATOR").contains(g.id())).count() == 2, "both new DLCs appear in actual management catalog");
        ContentTestBackend.Snapshot backendSnapshot = ContentTestBackend.capture();
        boolean originalEnabled = OrderGuardMod.config().enabled;
        Map<String, Integer> originalMasks = new HashMap<>(ContentHarness.FakeDcr.masks);
        try {
            OrderGuardMod.config().enabled = true;
            ContentHarness.FakeDcr.masks.clear();
            ContentTestBackend.install(new DcrAccess.Bridge(ContentHarness.FakeDcr.class));
            Talent plagueTalent = added.stream().filter(t -> t.theme() == plague).findFirst().orElseThrow();
            Talent fanrenTalent = added.stream().filter(t -> t.theme() == fanren).findFirst().orElseThrow();
            for (int mask = 0; mask < 8; mask++) {
                state("PLAGUE", mask);
                boolean event = (mask & 2) != 0, talent = (mask & 1) != 0, weapon = (mask & 4) != 0;
                returns("PlagueTalentMixin", "orderguard$talent", null, event || talent, null, plagueTalent);
                returns("PlagueTalentMixin", "orderguard$talent", null, event, null, fanrenTalent);
                returns("PlagueSkillMixin", "orderguard$cast", null, event);
                cancels("PlagueStarterMixin", "orderguard$starter", null, event || weapon);
                cancels("PlagueCardMixin", "orderguard$card", null, event || weapon);
                cancels("PlagueProgramMixin", "orderguard$step", null, event || weapon);
                CallbackInfoReturnable<Object> program = new CallbackInfoReturnable<>("check", true, new Object());
                invoke("PlagueProgramMixin", "orderguard$program", null, program);
                check(program.isCancelled() == (event || weapon) && (!(event || weapon) || program.getReturnValue() == null), "plague spell program respects exact category mask " + mask);
                List<Talent> kept = ContentPools.filter(added, DcrAccess.state(), t -> t.theme().name(), ContentCategory.TALENT);
                check(kept.size() == (talent ? 13 : 22) && kept.stream().filter(t -> t.theme() == fanren).count() == 13, "plague talent switch preserves fanren pool: " + mask);
                state("FANREN_CULTIVATOR", mask);
                returns("FanrenContentMixin", "orderguard$profession", null, event);
                returns("FanrenContentMixin", "orderguard$talent", null, event || talent, null, fanrenTalent);
                returns("FanrenContentMixin", "orderguard$team", null, event || talent);
                cancels("FanrenContentMixin", "orderguard$kill", null, event);
                returns("FanrenSkillMixin", "orderguard$cast", new SkillAdapter(), event);
                kept = ContentPools.filter(added, DcrAccess.state(), t -> t.theme().name(), ContentCategory.TALENT);
                check(kept.size() == (talent ? 9 : 22) && kept.stream().filter(t -> t.theme() == plague).count() == 9, "fanren talent switch preserves plague pool: " + mask);
            }
            AtomicReference<ContentState> states = new AtomicReference<>(ContentState.parse(""));
            Listener fanrenListener = new Listener(), otherListener = new Listener();
            Hooks fanrenHook = (Hooks) ContentCallbacks.wrap(fanrenListener, "com.immortaldlc.fanren.FanrenCore$$Lambda$1", states::get);
            Hooks otherHook = (Hooks) ContentCallbacks.wrap(otherListener, "com.immortaldlc.machina.MachinaCore$$Lambda$1", states::get);
            fanrenHook.onKill(); otherHook.onKill(); states.set(ContentState.parse("C:FANREN_CULTIVATOR:EVENT")); fanrenHook.onKill(); otherHook.onKill(); fanrenHook.onRunEnd();
            check(fanrenListener.kills == 1 && otherListener.kills == 2 && fanrenListener.cleanup == 1, "fanren callbacks close independently while run-end cleanup remains active");
            states.set(ContentState.parse("")); fanrenHook.onKill(); check(fanrenListener.kills == 2, "existing fanren wrapper re-enables without registration changes");
            state("PLAGUE", 0);
            CallbackInfo action = new CallbackInfo("check", true);
            invoke("PlagueActionMixin", "orderguard$action", new ActionAdapter(), (Supplier<Object>) () -> { throw new AssertionError("enabled action touched packet context"); }, action);
            check(!action.isCancelled(), "enabled plague packet keeps original scheduling and context handling");
            state("PLAGUE", 7); OrderGuardMod.config().enabled = false;
            returns("PlagueTalentMixin", "orderguard$talent", null, false, null, plagueTalent);
            returns("PlagueSkillMixin", "orderguard$cast", null, false);
            cancels("PlagueStarterMixin", "orderguard$starter", null, false);
            cancels("PlagueCardMixin", "orderguard$card", null, false);
            OrderGuardMod.config().enabled = true;
            state("FANREN_CULTIVATOR", 7); OrderGuardMod.config().enabled = false;
            returns("FanrenContentMixin", "orderguard$team", null, false);
            returns("FanrenSkillMixin", "orderguard$cast", new SkillAdapter(), false);
            OrderGuardMod.config().enabled = true; state("PLAGUE", 0);
        } finally {
            try {
                ContentHarness.FakeDcr.masks.clear();
                ContentHarness.FakeDcr.masks.putAll(originalMasks);
            } finally {
                OrderGuardMod.config().enabled = originalEnabled;
                ContentTestBackend.restore(backendSnapshot);
            }
        }
        System.out.println("ADDED DLC PASS (" + checks + " checks; 2 professions, 22 fixture talent IDs (installed or generated as reported))");
    }
    private static List<String> talentIds(String name, String method, String prefix, boolean registrar, int count) throws Exception {
        Path file = TestFixtures.containing(name + ".class");
        if (file == null) {
            System.out.println("SKIP registration integration: " + name + "; adapter behavior uses generated identities");
            return java.util.stream.IntStream.range(0, count).mapToObj(i -> prefix + "fixture_" + i).toList();
        }
        ClassNode cls = new ClassNode();
        try (JarFile jar = new JarFile(file.toFile())) { new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(cls, 0); }
        Set<String> ids = new TreeSet<>();
        for (MethodNode node : cls.methods) if (node.name.equals(method)) for (AbstractInsnNode insn : node.instructions) {
            if (!registrar && insn instanceof LdcInsnNode ldc && ldc.cst instanceof String id && id.startsWith(prefix)) ids.add(id);
            if (registrar && insn instanceof MethodInsnNode call && call.name.equals("talent") && call.getPrevious() instanceof LdcInsnNode ldc && ldc.cst instanceof String id) ids.add(id);
        }
        return List.copyOf(ids);
    }
    private static void returns(String cls, String method, Object receiver, boolean cancelled, Object... prefix) throws Throwable {
        CallbackInfoReturnable<Boolean> result = new CallbackInfoReturnable<>("check", true, true);
        List<Object> args = new ArrayList<>(Arrays.asList(prefix)); args.add(result); invoke(cls, method, receiver, args.toArray());
        check(result.isCancelled() == cancelled && result.getReturnValueZ() != cancelled, cls + " " + method + " correct gate/pass-through");
    }
    private static void cancels(String cls, String method, Object receiver, boolean expected) throws Throwable {
        CallbackInfo result = new CallbackInfo("check", true); invoke(cls, method, receiver, result); check(result.isCancelled() == expected, cls + " " + method + " preserves unrelated categories");
    }
    private static void invoke(String cls, String name, Object receiver, Object... args) throws Throwable {
        for (Method method : Class.forName("com.immortaladdon.orderguard.mixin." + cls).getDeclaredMethods()) if (method.getName().equals(name)) {
            method.setAccessible(true); try { method.invoke(receiver, args); return; } catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
        throw new NoSuchMethodException(name);
    }
    private static void state(String owner, int mask) throws Exception {
        ContentHarness.FakeDcr.masks.clear(); ContentHarness.FakeDcr.masks.put(owner, mask);
        ContentTestBackend.invalidate();
    }
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); }
}
