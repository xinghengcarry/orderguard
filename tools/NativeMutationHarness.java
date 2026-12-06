import com.immortaladdon.orderguard.core.CoreNativeOrder;
import java.util.*;
import org.objectweb.asm.*;

/** Execute only synthetic JDK-only fixtures, then ensure raw parsing never
 * accepts their pre-mutation contents as the final native baseline. */
public final class NativeMutationHarness implements Opcodes {
    static final String NAME="com/tearhpi/immortal/profession/TalentRoller";
    static void field(MethodVisitor m,int opcode,String name){m.visitFieldInsn(opcode,NAME,name,"Ljava/util/List;");}
    static void mutate(MethodVisitor m,String operation) {
        switch(operation) {
            case "swap" -> {m.visitInsn(ICONST_0);m.visitInsn(ICONST_1);m.visitMethodInsn(INVOKESTATIC,"java/util/Collections","swap","(Ljava/util/List;II)V",false);}
            case "sort" -> {m.visitMethodInsn(INVOKESTATIC,"java/util/Comparator","reverseOrder","()Ljava/util/Comparator;",true);m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","sort","(Ljava/util/Comparator;)V",true);}
            case "set" -> {m.visitInsn(ICONST_0);m.visitLdcInsn("gamma");m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","set","(ILjava/lang/Object;)Ljava/lang/Object;",true);m.visitInsn(POP);}
            case "add" -> {m.visitLdcInsn("gamma");m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","add","(Ljava/lang/Object;)Z",true);m.visitInsn(POP);}
            case "remove" -> {m.visitInsn(ICONST_0);m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","remove","(I)Ljava/lang/Object;",true);m.visitInsn(POP);}
            case "clear" -> m.visitMethodInsn(INVOKEINTERFACE,"java/util/List","clear","()V",true);
            case "escape" -> {m.visitMethodInsn(INVOKESTATIC,"java/lang/System","identityHashCode","(Ljava/lang/Object;)I",false);m.visitInsn(POP);}
            default -> throw new AssertionError(operation);
        }
    }
    static byte[] fixture(String scenario) {
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
        w.visit(V17,ACC_PUBLIC,NAME,null,"java/lang/Object",null);
        w.visitField(ACC_PUBLIC|ACC_STATIC,"TAGS","Ljava/util/List;",null,null).visitEnd();
        w.visitField(ACC_PUBLIC|ACC_STATIC,"ALIAS","Ljava/util/List;",null,null).visitEnd();
        MethodVisitor m=w.visitMethod(ACC_STATIC,"<clinit>","()V",null,null);m.visitCode();
        m.visitInsn(ICONST_2);m.visitTypeInsn(ANEWARRAY,"java/lang/String");
        m.visitInsn(DUP);m.visitInsn(ICONST_0);m.visitLdcInsn("alpha");m.visitInsn(AASTORE);
        m.visitInsn(DUP);m.visitInsn(ICONST_1);m.visitLdcInsn("beta");m.visitInsn(AASTORE);
        m.visitInsn(DUP);m.visitVarInsn(ASTORE,0);
        m.visitMethodInsn(INVOKESTATIC,"java/util/Arrays","asList","([Ljava/lang/Object;)Ljava/util/List;",false);
        if(!scenario.equals("array")) {
            m.visitVarInsn(ASTORE,1);m.visitTypeInsn(NEW,"java/util/ArrayList");m.visitInsn(DUP);m.visitVarInsn(ALOAD,1);
            m.visitMethodInsn(INVOKESPECIAL,"java/util/ArrayList","<init>","(Ljava/util/Collection;)V",false);
        }
        if(scenario.equals("before")) {m.visitInsn(DUP);mutate(m,"swap");}
        field(m,PUTSTATIC,"TAGS");
        if(scenario.equals("array")) {
            m.visitVarInsn(ALOAD,0);m.visitInsn(ICONST_0);m.visitLdcInsn("gamma");m.visitInsn(AASTORE);
        }else if(scenario.equals("helper")||scenario.equals("helperGlobal")||scenario.equals("helperEscape")) {
            boolean global=scenario.equals("helperGlobal");if(!global)field(m,GETSTATIC,"TAGS");
            m.visitMethodInsn(INVOKESTATIC,NAME,"effect",global?"()V":"(Ljava/util/List;)V",false);
        }else if(scenario.equals("alias")) {
            field(m,GETSTATIC,"TAGS");field(m,PUTSTATIC,"ALIAS");field(m,GETSTATIC,"ALIAS");mutate(m,"swap");
        }else if(scenario.equals("local")) {
            field(m,GETSTATIC,"TAGS");m.visitVarInsn(ASTORE,2);m.visitVarInsn(ALOAD,2);mutate(m,"swap");
        }else if(scenario.equals("view")) {
            field(m,GETSTATIC,"TAGS");m.visitMethodInsn(INVOKESTATIC,"java/util/Collections","synchronizedList","(Ljava/util/List;)Ljava/util/List;",false);mutate(m,"swap");
        }else if(scenario.equals("arrayEscape")) {
            m.visitInsn(ICONST_1);m.visitTypeInsn(ANEWARRAY,"java/lang/Object");m.visitInsn(DUP);m.visitInsn(ICONST_0);field(m,GETSTATIC,"TAGS");m.visitInsn(AASTORE);
            m.visitInsn(ICONST_0);m.visitInsn(AALOAD);m.visitTypeInsn(CHECKCAST,"java/util/List");mutate(m,"swap");
        }else if(!scenario.equals("pure")&&!scenario.equals("before")) {field(m,GETSTATIC,"TAGS");mutate(m,scenario);}
        m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();
        if(scenario.startsWith("helper")) {
            boolean global=scenario.equals("helperGlobal");m=w.visitMethod(ACC_STATIC,"effect",global?"()V":"(Ljava/util/List;)V",null,null);m.visitCode();
            if(global)field(m,GETSTATIC,"TAGS");else m.visitVarInsn(ALOAD,0);
            mutate(m,scenario.equals("helperEscape")?"escape":"swap");m.visitInsn(RETURN);m.visitMaxs(0,0);m.visitEnd();
        }
        w.visitEnd();return w.toByteArray();
    }
    public static void main(String[] args)throws Exception {
        int checks=0;
        for(String scenario:List.of("pure","swap","set","add","remove","clear","sort","helper","helperGlobal","helperEscape","alias","local","view","before","array","arrayEscape")) {
            byte[] bytes=fixture(scenario);
            class Loader extends ClassLoader {Class<?> make(){return defineClass(NAME.replace('/','.'),bytes,0,bytes.length);}}
            Object actual=new Loader().make().getField("TAGS").get(null);
            if(!Set.of("pure","helperEscape").contains(scenario)&&actual.equals(List.of("alpha","beta")))throw new AssertionError("Fixture did not mutate: "+scenario);
            List<String> parsed=null;IllegalStateException failure=null;
            try {parsed=CoreNativeOrder.readTable(Map.of(NAME+".class",bytes),"tags");}catch(IllegalStateException rejected){failure=rejected;}
            if(scenario.equals("pure")) {if(failure!=null||!actual.equals(parsed))throw new AssertionError("Pure fixture failed",failure);}
            else if(failure==null)throw new AssertionError("Accepted unproven final sequence: "+scenario+" parsed="+parsed+" actual="+actual);
            System.out.println("PASS "+scenario+" actual="+actual+(failure==null?" parsed="+parsed:" rejected="+failure.getMessage()));checks++;
        }
        System.out.println("NATIVE_MUTATION_PASS checks="+checks);
    }
}
