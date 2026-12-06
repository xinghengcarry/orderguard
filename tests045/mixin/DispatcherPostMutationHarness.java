import java.lang.reflect.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.service.MixinService;
import com.immortaladdon.orderguard.compat.ContentAdapterPlugin;

/** Other Mixins can change a dispatcher after raw selection; optional rejection remains atomic. */
public final class DispatcherPostMutationHarness {
    public static void main(String[] args)throws Exception {
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object singleton=get.invoke(null);
        Field service=MixinService.class.getDeclaredField("service");service.setAccessible(true);service.set(singleton,new SelfMixinHarness.OfflineService());
        var plugin=new ContentAdapterPlugin();int checks=0;
        for(String mutation:List.of("missing-catch","changed-catch","wrong-continuation")) {
            var node=new SelfMixinHarness.OfflineService().getClassNode("com.immortaldlc.core.DlcEvents",false);
            // Mutate a late method so a one-pass implementation would already have patched tick.
            MethodNode method=node.methods.stream().filter(m->m.name.equals("onLivingHeal")).findFirst().orElseThrow();
            TryCatchBlockNode boundary=method.tryCatchBlocks.get(0);
            switch(mutation) {
                case "missing-catch"->method.tryCatchBlocks.clear();
                case "changed-catch"->boundary.type="java/lang/Exception";
                case "wrong-continuation"->{AbstractInsnNode exit=boundary.handler.getPrevious();while(exit.getOpcode()<0)exit=exit.getPrevious();((JumpInsnNode)exit).label=boundary.start;}
            }
            byte[] before=bytes(node);
            plugin.postApply("com.immortaldlc.core.DlcEvents",node,"com.immortaladdon.orderguard.mixin.FrameworkDispatcherMixin",null);
            if(!Arrays.equals(before,bytes(node)))throw new AssertionError("partial dispatch rewrite on "+mutation);checks++;
            if(ContentAdapterPlugin.disabledReason("FANREN_CULTIVATOR").isEmpty())throw new AssertionError("missing explicit optional rejection");checks++;
        }
        var valid=new SelfMixinHarness.OfflineService().getClassNode("com.immortaldlc.core.DlcEvents",false);
        plugin.postApply("com.immortaldlc.core.DlcEvents",valid,"com.immortaladdon.orderguard.mixin.FrameworkDispatcherMixin",null);
        long guards=valid.methods.stream().flatMap(m->java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false))
            .filter(i->i instanceof MethodInsnNode c&&c.name.equals("dispatchGuard")).count();
        if(guards==0)throw new AssertionError("valid dispatcher not patched");checks++;
        System.out.println("DISPATCH POST-MUTATION PASS ("+checks+" checks; optional rejection has no startup throw or partial rewrite)");
    }
    private static byte[] bytes(ClassNode node){var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(writer);return writer.toByteArray();}
}
