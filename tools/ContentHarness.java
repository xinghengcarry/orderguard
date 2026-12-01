import com.immortaladdon.orderguard.content.*;
import java.util.*;
import java.lang.reflect.*;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;

public final class ContentHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        DcrAccess.Bridge bridge = new DcrAccess.Bridge(FakeDcr.class);
        bridge.set(null, "RADIANT", ContentCategory.ALL, false);
        check(ContentState.parse(bridge.body()).disabled("RADIANT", ContentCategory.ALL), "non-whitelist profession can be disabled");
        int writes = FakeDcr.writes;
        bridge.set(null, "RADIANT", ContentCategory.ALL, false);
        check(FakeDcr.writes == writes, "duplicate disable request idempotent");
        bridge.set(null, "RADIANT", ContentCategory.TALENT, true);
        check(!ContentState.parse(bridge.body()).disabled("RADIANT", ContentCategory.TALENT)
                && ContentState.parse(bridge.body()).disabled("RADIANT", ContentCategory.EVENT), "whole disabled expands to categories");
        bridge.set(null, "RADIANT", ContentCategory.ALL, true);
        check(ContentState.parse(bridge.body()).mask("RADIANT") == 0, "enable all clears partially disabled state");
        bridge.set(null, "RADIANT", ContentCategory.WEAPON, false);
        check(ContentState.parse(bridge.body()).mask("RADIANT") == 4, "single weapon switch changes only weapon state");
        writes = FakeDcr.writes; bridge.set(null, "RADIANT", ContentCategory.WEAPON, false);
        check(FakeDcr.writes == writes, "duplicate category request idempotent");
        bridge.set(null, "RADIANT", ContentCategory.WEAPON, true);
        check(ContentState.parse(bridge.body()).mask("RADIANT") == 0, "category re-enabled");
        FakeDcr.fail = true;
        try { bridge.set(null, "RADIANT", ContentCategory.ALL, false); throw new AssertionError("failed backend accepted"); }
        catch (IllegalStateException expected) { check(true, "backend failure propagated"); }
        FakeDcr.fail = false;
        // Every normalized DCR mask, every category, explicit on/off and duplicate request.
        // Assert the public Bridge contract, including preservation of unrelated professions.
        for (int mask = 0; mask < 8; mask++) for (ContentCategory kind : ContentCategory.values()) for (boolean enabled : List.of(false, true)) {
            FakeDcr.masks.clear(); FakeDcr.masks.put("TEST", mask); FakeDcr.masks.put("OTHER", 5);
            bridge.set(null, "TEST", kind, enabled);
            int expected;
            if (kind == ContentCategory.ALL) expected = enabled ? 0 : 7;
            else { int bit = 1 << (kind.ordinal() - 1); expected = enabled ? mask & ~bit : mask | bit; }
            ContentState after = ContentState.parse(bridge.body());
            check(after.mask("TEST") == expected && after.mask("OTHER") == 5, "explicit switch preserves other categories/professions: " + mask + "/" + kind + "/" + enabled);
            int count = FakeDcr.writes; bridge.set(null, "TEST", kind, enabled);
            check(FakeDcr.writes == count, "all normalized switch transitions are idempotent: " + mask + "/" + kind + "/" + enabled);
        }
        // Fail both before and after a backend mutation, including whole toggles from partial masks.
        for (int mask = 0; mask < 8; mask++) for (ContentCategory kind : ContentCategory.values()) for (boolean enabled : List.of(false, true)) {
            int desired = kind == ContentCategory.ALL ? (enabled ? 0 : 7) : enabled ? mask & ~kind.mask : mask | kind.mask;
            int calls = kind == ContentCategory.ALL && (desired == 7 || mask == 7) && mask != desired ? 1 : Integer.bitCount(mask ^ desired);
            for (int call = 1; call <= calls; call++) for (boolean afterWrite : List.of(false, true)) {
                FakeDcr.masks.clear(); FakeDcr.masks.put("TEST", mask); FakeDcr.masks.put("OTHER", 5);
                FakeDcr.failAt = FakeDcr.writes + call; FakeDcr.failAfter = afterWrite;
                try { bridge.set(null, "TEST", kind, enabled); throw new AssertionError("injected fault accepted"); }
                catch (IllegalStateException expected) {
                    check(FakeDcr.masks.get("TEST") == mask && FakeDcr.masks.get("OTHER") == 5,
                            "rollback preserves original mask " + mask + "/" + kind + "/" + enabled + "/" + call + "/" + afterWrite);
                }
            }
            if (calls > 0) {
                FakeDcr.masks.put("TEST", mask); FakeDcr.failAt = -1; FakeDcr.bodyFailAt = FakeDcr.reads + 2;
                try { bridge.set(null, "TEST", kind, enabled); throw new AssertionError("verification fault accepted"); }
                catch (IllegalStateException expected) { check(FakeDcr.masks.get("TEST") == mask, "verification failure restores partial mask " + mask + "/" + kind); }
            }
        }
        FakeDcr.failAt = -1; FakeDcr.bodyFailAt = -1;
        FakeDcr.masks.put("TEST", 1); FakeDcr.bodyFailAt = FakeDcr.reads + 2; FakeDcr.failRestore = true;
        try { bridge.set(null, "TEST", ContentCategory.ALL, false); throw new AssertionError("failed rollback accepted"); }
        catch (IllegalStateException expected) {
            check(expected.getSuppressed().length >= 1 && FakeDcr.masks.get("TEST") != 1,
                    "rollback failure is attached to original error, never reported as restored");
        }
        FakeDcr.failRestore = false; FakeDcr.bodyFailAt = -1;
        ContentClientState.adopt("P:RADIANT\n", true, true, "updated");
        check(ContentClientState.editable && ContentClientState.state.disabled("RADIANT", ContentCategory.ALL), "server reply drives client state");
        ContentClientState.clear();
        check(!ContentClientState.loaded && !ContentClientState.editable && ContentClientState.state.mask("RADIANT") == 0, "disconnect clears world state and permission");
        check(ContentNet.accepts(net.minecraftforge.network.NetworkRegistry.ABSENT.version()), "missing optional channel accepted");
        check(ContentNet.accepts("1"), "same content protocol accepted");
        check(!ContentNet.accepts("incompatible"), "incompatible content protocol rejected");
        codec("Change", new Class<?>[]{String.class,ContentCategory.class,boolean.class}, new Object[]{"RADIANT",ContentCategory.WEAPON,false});
        codec("State", new Class<?>[]{String.class,boolean.class,boolean.class,String.class}, new Object[]{"P:RADIANT\n",false,true,"只读"});
        Class<?> base = Class.forName("com.immortaladdon.orderguard.client.OrderGuardScreen", false, ContentHarness.class.getClassLoader());
        check(base.getSuperclass().getName().equals("com.tearhpi.uikit.screen.UiScreen"), "actual core UI window inherited");
        for (String name : List.of("DlcSortScreen","DlcSortPreviewScreen","DlcContentScreen"))
            check(Class.forName("com.immortaladdon.orderguard.client."+name, false, ContentHarness.class.getClassLoader()).getSuperclass() == base, "screen shares core UI: "+name);
        System.out.println("CONTENT FRAMEWORK PASS (" + checks + " checks)");
    }
    private static void codec(String name, Class<?>[] arguments, Object[] values) throws Exception {
        Class<?> type = Class.forName("com.immortaladdon.orderguard.content.ContentNet$"+name);
        Constructor<?> constructor = type.getDeclaredConstructor(arguments); constructor.setAccessible(true);
        Object packet = constructor.newInstance(values);
        Method encode = type.getDeclaredMethod("encode", type,FriendlyByteBuf.class), decode = type.getDeclaredMethod("decode",FriendlyByteBuf.class);
        encode.setAccessible(true); decode.setAccessible(true);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            encode.invoke(null, packet, buffer);
            check(packet.equals(decode.invoke(null, buffer)) && !buffer.isReadable(), name+" actual packet codec roundtrip");
        } finally { buffer.release(); }
    }
    private static void check(boolean ok, String name) { checks++; if(!ok)throw new AssertionError(name); }
    public static final class FakeDcr {
        public enum Category { TALENT, EVENT, WEAPON }
        static final Map<String,Integer> masks=new HashMap<>(); static int writes, reads, failAt = -1, bodyFailAt = -1; static boolean fail, failAfter, failRestore;
        public static String body() {
            if (++reads == bodyFailAt) throw new IllegalStateException("injected verification failure");
            StringBuilder out=new StringBuilder();
            masks.forEach((id,mask)-> { if(mask==7)out.append("P:").append(id).append('\n');
                else for(Category category:Category.values()) if((mask&(1<<category.ordinal()))!=0)out.append("C:").append(id).append(':').append(category).append('\n'); });
            return out.toString();
        }
        static void fault(boolean after) {
            if (writes == failAt && after == failAfter) throw new IllegalStateException("injected toggle failure");
        }
        public static boolean toggle(MinecraftServer server,String id) {
            writes++; fault(false); if(fail)throw new IllegalStateException("injected failure");
            boolean off=masks.getOrDefault(id,0)!=7; masks.put(id,off?7:0); fault(true); return off;
        }
        public static boolean toggle(MinecraftServer server,String id,Category category) {
            if (failRestore) throw new IllegalStateException("injected persistent rollback failure");
            writes++; fault(false); int bit=1<<category.ordinal(), mask=masks.getOrDefault(id,0)^bit; masks.put(id,mask); fault(true); return (mask&bit)!=0;
        }
    }
}
