import java.nio.file.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
/** Test-only hypothesis: public values adds one stable object absent from raw $VALUES. */
public final class PrepareDebuffValuesFixture {
    public static void main(String[] args)throws Exception {
        Path source=Path.of(args[0]),target=Path.of(args[1]);
        ClassNode node=new ClassNode();new ClassReader(Files.readAllBytes(source)).accept(node,0);
        int writes=0;
        for(var method:node.methods)if(method.name.equals("values"))for(var instruction:method.instructions.toArray())if(instruction.getOpcode()==Opcodes.ARETURN) {
            method.instructions.insertBefore(instruction,new MethodInsnNode(Opcodes.INVOKESTATIC,"com/immortaladdon/orderguard/debuff/InventorDebuffHarness","expose","([Lcom/tearhpi/immortal/effect/DebuffType;)[Lcom/tearhpi/immortal/effect/DebuffType;",false));writes++;
        }
        if(writes!=1)throw new AssertionError("Expected one values return");
        ClassWriter out=new ClassWriter(0);node.accept(out);Files.createDirectories(target.getParent());Files.write(target,out.toByteArray());
        System.out.println("Prepared synthetic values tail fixture (not cataclysm bytecode)");
    }
}
