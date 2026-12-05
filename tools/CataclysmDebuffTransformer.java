import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;

/** Actual user cataclysm DebuffTypeMixin applied by installed Mixin 0.8.5. No game launch. */
public final class CataclysmDebuffTransformer {
    public static void main(String[] args)throws Exception {
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object instance=get.invoke(null);
        for(var e:Map.of("service",new SelfMixinHarness.OfflineService(),"propertyService",new SelfMixinHarness.Properties()).entrySet()) {
            Field f=MixinService.class.getDeclaredField(e.getKey());f.setAccessible(true);f.set(instance,e.getValue());
        }
        MixinBootstrap.init();MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("audit-cataclysm-debuff.json");
        var ctor=Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();ctor.setAccessible(true);
        var transformer=(IMixinTransformer)ctor.newInstance();String target="com.tearhpi.immortal.effect.DebuffType";
        var node=new SelfMixinHarness.OfflineService().getClassNode(target);
        if(!transformer.transformClass(env,target,node))throw new AssertionError("Actual cataclysm Mixin not applied");
        int checks=0;
        for(var m:node.methods)if((m.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0){new Analyzer<>(new BasicVerifier()).analyze(node.name,m);checks++;}
        if(node.fields.stream().noneMatch(f->f.name.contains("blazingBrand")))throw new AssertionError("Missing actual brand cache");
        // Native ModLauncher computes frames after transformation; this standalone fixture must too.
        var writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);node.accept(writer);
        Path output=Path.of(args[0]).resolve(node.name+".class");Files.createDirectories(output.getParent());Files.write(output,writer.toByteArray());
        System.out.println("ACTUAL CATACLYSM MIXIN PASS: "+checks+" method verifications; actual core + actual DLC Mixin, offline transformer");
    }
}
