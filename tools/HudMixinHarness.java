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

/** Real installed Mixin transformer, actual core MobMixin plus candidate. No game lifecycle claims. */
public final class HudMixinHarness {
    static int checks;
    public static void main(String[] args)throws Exception {
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object instance=get.invoke(null);
        for(var e:Map.of("service",new SelfMixinHarness.OfflineService(),"propertyService",new SelfMixinHarness.Properties()).entrySet()) {
            Field f=MixinService.class.getDeclaredField(e.getKey());f.setAccessible(true);f.set(instance,e.getValue());
        }
        MixinBootstrap.init();MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("audit-core-hud.json");Mixins.addConfiguration("orderguard-hud.mixins.json");
        var ctor=Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();ctor.setAccessible(true);
        var transformer=(IMixinTransformer)ctor.newInstance();
        for(String target:List.of("net.minecraft.world.entity.Mob","net.minecraftforge.server.ServerLifecycleHooks","com.tearhpi.immortal.event.mob_name.ExtraMobNameTag","com.tearhpi.immortal.event.mob_name.ExtraMobNameTag$HudCache")) {
            var node=new SelfMixinHarness.OfflineService().getClassNode(target);
            check(transformer.transformClass(env,target,node),"transformed "+target);
            for(var m:node.methods)if((m.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0){new Analyzer<>(new BasicVerifier()).analyze(node.name,m);checks++;}
            if(target.endsWith(".Mob")) {
                var sync=node.methods.stream().filter(m->m.name.endsWith("immortal$syncDebuffHudData")).findFirst().orElseThrow();
                check(calls(sync,"sync")==1,"one new producer invocation");
                check(Arrays.stream(sync.instructions.toArray()).noneMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("com/tearhpi/immortal/patch/JcompatHud")),"reviewed helper is fully replaced");
                for(var ins:sync.instructions)check(ins.getOpcode()!=Opcodes.ISHL,"no old shift loop");
                check(node.interfaces.contains("com/immortaladdon/orderguard/debuff/HudAccess"),"HUD carrier accessor");
                for(String name:List.of("immortal$hasSyncedDebuff","immortal$getSyncedDebuffLevel","immortal$getSyncedDebuffMask"))
                    check(node.methods.stream().filter(m->m.name.equals(name)).anyMatch(m->m.instructions.size()<8),"getter redirected "+name);
            }
            if(target.endsWith("ServerLifecycleHooks"))check(node.methods.stream().anyMatch(m->calls(m,"start")>0),"startup guard applied");
            if(target.endsWith("$HudCache"))check(node.methods.stream().anyMatch(m->calls(m,"view")>0),"client full-state consumer applied");
            var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(writer);
            Path output=Path.of(args[0]).resolve(node.name+".class");Files.createDirectories(output.getParent());Files.write(output,writer.toByteArray());
        }
        System.out.println("HUD MIXIN PASS: "+checks+" checks (offline transformer, not native Forge startup)");
    }
    static long calls(MethodNode m,String name){return Arrays.stream(m.instructions.toArray()).filter(i->i instanceof MethodInsnNode c&&c.name.equals(name)).count();}
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
}
