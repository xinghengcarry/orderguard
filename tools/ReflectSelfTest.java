import com.immortaladdon.orderguard.util.Reflect;

public final class ReflectSelfTest {
    private static int checks;
    static class ReadProbe { static final Object VALUE = new Object(); }
    static class WriteProbe { static Object VALUE = new Object(); }
    static class Child extends ReadProbe { }
    static class Invalid { static int NUMBER = 7; Object instance; }

    public static void main(String[] args) {
        Object read = Reflect.getStatic(ReadProbe.class, "VALUE");
        check(read != null && read == ReadProbe.VALUE, "read initializes class");
        check(Reflect.getStatic(Child.class, "VALUE") == ReadProbe.VALUE, "inherited declaring class");
        Object next = new Object();
        check(Reflect.putStatic(WriteProbe.class, "VALUE", next) && WriteProbe.VALUE == next,
                "write survives class initialization");
        rejects(() -> Reflect.getStatic(Invalid.class, "NUMBER"), "primitive rejected");
        rejects(() -> Reflect.getStatic(Invalid.class, "instance"), "instance field rejected");
        System.out.println("REFLECT PASS (" + checks + " checks)");
    }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (IllegalArgumentException expected) { check(true, name); return; }
        check(false, name);
    }
    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError(name);
    }
}
