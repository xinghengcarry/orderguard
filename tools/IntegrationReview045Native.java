import com.immortaladdon.orderguard.core.CoreNativeOrder;
import java.util.*;
import org.objectweb.asm.*;

/** Isolated baseline-soundness probe. No core/game execution; only this synthetic JDK-only class loads. */
public final class IntegrationReview045Native implements Opcodes {
    private static final String NAME="com/tearhpi/immortal/profession/TalentRoller";
    private static byte[] fixture() {
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V17,ACC_PUBLIC,NAME,null,"java/lang/Object",null);
        w.visitField(ACC_PUBLIC|ACC_STATIC,"TAGS","Ljava/util/List;","Ljava/util/List<Ljava/lang/String;>;",null).visitEnd();
        MethodVisitor m=w.visitMethod(ACC_STATIC,"<clinit>","()V",null,null);
        m.visitCode();
        m.visitInsn(ICONST_2);m.visitTypeInsn(ANEWARRAY,"java/lang/String");
        m.visitInsn(DUP);m.visitInsn(ICONST_0);m.visitLdcInsn("alpha");m.visitInsn(AASTORE);
        m.visitInsn(DUP);m.visitInsn(ICONST_1);m.visitLdcInsn("beta");m.visitInsn(AASTORE);
        m.visitMethodInsn(INVOKESTATIC,"java/util/Arrays","asList","([Ljava/lang/Object;)Ljava/util/List;",false);
        m.visitFieldInsn(PUTSTATIC,NAME,"TAGS","Ljava/util/List;");
        // A real mutable list can be changed after its sole static assignment.
        m.visitFieldInsn(GETSTATIC,NAME,"TAGS","Ljava/util/List;");
        m.visitInsn(ICONST_0);m.visitInsn(ICONST_1);
        m.visitMethodInsn(INVOKESTATIC,"java/util/Collections","swap","(Ljava/util/List;II)V",false);
        m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();w.visitEnd();return w.toByteArray();
    }
    public static void main(String[] args)throws Exception {
        byte[] bytes=fixture();
        List<String> parsed=null;
        try { parsed=CoreNativeOrder.readTable(Map.of(NAME+".class",bytes),"tags"); }
        catch(IllegalStateException rejected) { System.out.println("SAFE_REJECTION "+rejected);return; }
        class Loader extends ClassLoader {Class<?> make(){return defineClass(NAME.replace('/','.'),bytes,0,bytes.length);}}
        Object actual=new Loader().make().getField("TAGS").get(null);
        System.out.println("parsed="+parsed+" actual="+actual);
        if(!parsed.equals(actual))throw new AssertionError("Native parser accepted an incorrect final TAGS order");
        System.out.println("FINAL_NATIVE_ORDER_PASS");
    }
}
