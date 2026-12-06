import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;
import com.immortaladdon.orderguard.compat.ContentAdapterPlugin;
public final class OptionalAdapterHarness {
    static String variant;
    public static final class VariantService extends SelfMixinHarness.OfflineService {
        @Override public ClassNode getClassNode(String name,boolean transforms)throws ClassNotFoundException,java.io.IOException {
            ClassNode node=super.getClassNode(name,transforms);
            if(variant.equals("missing-path")&&node.name.equals("com/immortaldlc/api/DlcItem"))node.methods.removeIf(m->m.name.equals("path"));
            if(variant.equals("missing-clear")&&node.name.equals("com/immortaladdon/plague/PlagueWand"))node.methods.removeIf(m->m.name.equals("clearBonuses"));
            if(variant.equals("concrete-callback")&&node.name.equals("com/immortaldlc/core/ContentRegistry$ManaHook"))
                node.methods.stream().filter(m->m.name.equals("listener")).forEach(m->{m.desc="()Ljava/lang/String;";m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();m.instructions.add(new InsnNode(Opcodes.ACONST_NULL));m.instructions.add(new InsnNode(Opcodes.ARETURN));m.maxStack=1;m.maxLocals=1;});
            if(variant.equals("erased-concrete")&&node.name.equals("com/immortaldlc/core/DlcEvents"))
                for(var m:node.methods)if(java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("com/immortaldlc/core/DlcEvents$Hook")&&c.name.equals("<init>"))) {
                    var parameters=org.objectweb.asm.Type.getArgumentTypes(m.desc);
                    for(int i=0;i<parameters.length;i++)if(parameters[i].getSort()==org.objectweb.asm.Type.OBJECT&&!parameters[i].getInternalName().startsWith("java/"))parameters[i]=org.objectweb.asm.Type.getType(String.class);
                    m.desc=org.objectweb.asm.Type.getMethodDescriptor(org.objectweb.asm.Type.getReturnType(m.desc),parameters);
                }
            return node;
        }
    }
    public static void main(String[] args)throws Exception {
        variant=args[0];String rejected=switch(variant){case "missing-path"->"com.immortaldlc.api.DlcItem";case "missing-clear"->"com.immortaladdon.plague.PlagueWand";case "concrete-callback"->"com.immortaldlc.core.ContentRegistry$ManaHook";case "erased-concrete"->"com.immortaldlc.core.DlcEvents$Hook";default->"";};
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object instance=get.invoke(null);
        for(var e:Map.of("service",new VariantService(),"propertyService",new SelfMixinHarness.Properties()).entrySet()){Field f=MixinService.class.getDeclaredField(e.getKey());f.setAccessible(true);f.set(instance,e.getValue());}
        MixinBootstrap.init();MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);Mixins.addConfiguration("optional-fixture.json");
        var ctor=Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();ctor.setAccessible(true);var transformer=(IMixinTransformer)ctor.newInstance();int checks=0;var verified=new TreeMap<String,byte[]>();
        for(String target:List.of("com.immortaldlc.api.DlcItem","com.immortaladdon.plague.PlagueWand","com.immortaldlc.core.DlcEvents$Hook","com.immortaldlc.core.ContentRegistry$ManaHook","com.immortaldlc.core.DlcEvents","com.immortaldlc.core.ContentRegistry")) {
            ClassNode node=new VariantService().getClassNode(target);boolean transformed=transformer.transformClass(env,target,node);
            if(rejected.equals(target)){
                boolean callback=variant.contains("concrete");
                if(transformed!=callback)throw new AssertionError("incompatible group/guard selection "+target);
                if(callback) {
                    long guards=node.methods.stream().filter(m->m.name.contains("orderguard$callback"))
                        .flatMap(m->java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false))
                        .filter(i->i instanceof MethodInsnNode c&&c.owner.equals("com/immortaladdon/orderguard/content/ContentCallbacks")&&c.name.equals("guard")).count();
                    if(guards!=1)throw new AssertionError("missing per-access guard "+target);checks++;
                    var writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES);node.accept(writer);verified.put(target,writer.toByteArray());
                }
                String profession=target.contains("plague")?"PLAGUE":"ANY";
                if(ContentAdapterPlugin.disabledReason(profession).isEmpty())throw new AssertionError("missing explicit capability status "+target);
                checks++;continue;
            }
            if(!transformed)throw new AssertionError("normal target skipped "+target+": "+ContentAdapterPlugin.unsupportedAdapters());
            boolean called=false;for(var m:node.methods){if((m.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0){new Analyzer<>(new BasicVerifier()).analyze(node.name,m);checks++;}for(var i:m.instructions)if(i instanceof MethodInsnNode c&&c.name.contains("orderguard$"))called=true;}
            if(target.equals("com.immortaldlc.core.DlcEvents")||target.equals("com.immortaldlc.core.ContentRegistry")) {
                boolean guarded=node.methods.stream().flatMap(m->java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false)).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals("dispatchGuard"));
                if(!guarded)throw new AssertionError("no per-dispatch guard "+target);
            }else if(!called)throw new AssertionError("no actual handler coverage "+target);checks++;
            var writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES);node.accept(writer);verified.put(target,writer.toByteArray());
        }
        JvmVerify.verify(verified);
        if(args[0].equals("normal")&&!ContentAdapterPlugin.unsupportedAdapters().isEmpty())throw new AssertionError("known actual optional mismatch "+ContentAdapterPlugin.unsupportedAdapters());
        System.out.println("OPTIONAL ADAPTER PASS "+args[0]+" "+checks+" checks");
    }
}
