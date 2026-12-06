import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;
import com.immortaladdon.orderguard.content.*;

/** Execute actual Mixin-transformed dispatch bodies, with isolated MC/DCR/logger ports.
 * Unrelated methods/fields and static initialization are projected away after transformation;
 * the selected dispatch and registration bodies and the transformed accessors are unchanged.
 * No Minecraft startup, world, filesystem persistence, or live mod deployment is involved. */
public final class DispatcherExecutionHarness implements Opcodes {
    static String variant;
    static int checks, errors;
    static final String EVENTS="com.immortaldlc.core.DlcEvents", REGISTRY="com.immortaldlc.core.ContentRegistry";
    static final String PROBE="com/immortaldlc/fanren/DispatchProbe";
    public static final class Service extends SelfMixinHarness.OfflineService {
        @Override public ClassNode getClassNode(String name,boolean transforms)throws ClassNotFoundException,java.io.IOException {
            ClassNode node=super.getClassNode(name,transforms);
            if(Set.of("erased-concrete","public-erased").contains(variant)&&node.name.equals(EVENTS.replace('.','/')))
                for(MethodNode m:node.methods)if(Set.of("onTick","onRunEnd","onEntityHeal").contains(m.name)&&java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false)
                        .anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("com/immortaldlc/core/DlcEvents$Hook")&&c.name.equals("<init>"))) {
                    Type[] params=Type.getArgumentTypes(m.desc);
                    params[params.length-1]=Type.getObjectType(PROBE);
                    m.desc=Type.getMethodDescriptor(Type.getReturnType(m.desc),params);
                }
            if(variant.equals("public-erased"))for(InnerClassNode nested:node.innerClasses)
                if(nested.name.equals("com/immortaldlc/core/DlcEvents$Hook"))nested.access=(nested.access&~ACC_PRIVATE)|ACC_PUBLIC;
            if(variant.equals("concrete-mana")) {
                if(node.name.equals("com/immortaldlc/core/ContentRegistry$ManaHook"))
                    for(MethodNode m:node.methods)if(m.name.equals("listener")) {
                        m.desc="()L"+PROBE+";";
                        for(AbstractInsnNode i:m.instructions.toArray())if(i.getOpcode()==ARETURN)
                            m.instructions.insertBefore(i,new TypeInsnNode(CHECKCAST,PROBE));
                    }
                if(node.name.equals(REGISTRY.replace('.','/')))
                    for(MethodNode m:node.methods)for(AbstractInsnNode i:m.instructions)
                        if(i instanceof MethodInsnNode c&&c.owner.equals("com/immortaldlc/core/ContentRegistry$ManaHook")&&c.name.equals("listener"))
                            c.desc="()L"+PROBE+";";
            }
            return node;
        }
    }
    public static void main(String[] args)throws Exception {
        variant=args[0];Path output=Path.of(args[1]);Files.createDirectories(output);
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object instance=get.invoke(null);
        for(var entry:Map.of("service",new Service(),"propertyService",new SelfMixinHarness.Properties()).entrySet()) {
            Field f=MixinService.class.getDeclaredField(entry.getKey());f.setAccessible(true);f.set(instance,entry.getValue());
        }
        if(variant.equals("normal"))rejectedBoundaries();
        MixinBootstrap.init();MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.SERVER);
        Mixins.addConfiguration("dispatcher-execution.json");
        var ctor=Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();ctor.setAccessible(true);
        var transformer=(IMixinTransformer)ctor.newInstance();Map<String,byte[]> classes=new TreeMap<>();
        for(String target:List.of(EVENTS+"$Hook",REGISTRY+"$ManaHook",EVENTS,REGISTRY)) {
            ClassNode node=new Service().getClassNode(target,false);
            ClassWriter input=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(input);
            // Use the actual Mixin byte-array pipeline (TreeTransformer writes with its
            // MixinClassWriter). Only afterwards preserve its generated StackMapTable.
            byte[] full=transformer.transformClassBytes(target,target,input.toByteArray());
            node=new ClassNode();new ClassReader(full).accept(node,ClassReader.EXPAND_FRAMES);
            check(node.methods.stream().flatMap(m->java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false))
                .anyMatch(i->i instanceof MethodInsnNode c&&(c.name.contains("orderguard$")||c.name.equals("dispatchGuard"))),"actual target transformed: "+target);
            Path file=output.resolve(target.replace('.','/')+".class");Files.createDirectories(file.getParent());Files.write(file,full);
            if(target.equals(EVENTS))project(node,Set.of("onTick","onRunEnd","onEntityHeal","tick","fireRunEnd","resetResources","onLivingHeal"),Set.of("TICKS","RUN_ENDS","HEALS"));
            if(target.equals(REGISTRY))project(node,Set.of("registerManaListener","notifyManaSpent"),Set.of("MANA_LISTENERS"));
            ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(writer);classes.put(target,writer.toByteArray());
        }
        ClassLoader loader=new ClassLoader(DispatcherExecutionHarness.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
                synchronized(getClassLoadingLock(name)) {
                    Class<?> loaded=findLoadedClass(name);
                    if(loaded==null&&classes.containsKey(name)) {byte[] b=classes.get(name);loaded=defineClass(name,b,0,b.length);}
                    if(loaded==null)loaded=super.loadClass(name,false);if(resolve)resolveClass(loaded);return loaded;
                }
            }
        };
        Object logger=Proxy.newProxyInstance(loader,new Class<?>[]{org.slf4j.Logger.class},(p,m,a)-> {
            if(m.getName().equals("error"))errors++;
            if(m.getReturnType()==boolean.class)return true;return null;
        });
        com.immortaldlc.core.Log.LOGGER=(org.slf4j.Logger)logger;
        Class<?> events=Class.forName(EVENTS,true,loader),registry=Class.forName(REGISTRY,true,loader);
        Object probe=Class.forName(variant.equals("runtime-proxy-failure")?"com.immortaldlc.fanren.ProxyFailureProbe":PROBE.replace('/','.'),true,loader).getConstructor().newInstance();
        Object unrelated=Class.forName("validation.UnmanagedProbe",true,loader).getConstructor().newInstance();
        Class<?> player=Class.forName("net.minecraft.server.level.ServerPlayer",true,loader);
        Object playerValue=player.getConstructor().newInstance();
        register(events,"onTick",probe);register(events,"onRunEnd",probe);register(events,"onEntityHeal",probe);
        register(registry,"registerManaListener",probe);
        Method tick=events.getMethod("tick",player),mana=registry.getMethod("notifyManaSpent",player,int.class);
        Method cleanup=events.getMethod("fireRunEnd",Class.forName("net.minecraft.server.MinecraftServer",false,loader));
        Method heal=events.getMethod("onLivingHeal",Class.forName("net.minecraftforge.event.entity.living.LivingHealEvent",false,loader));
        ContentState enabled=ContentState.parse("");DcrAccess.current=enabled;
        tick.invoke(null,playerValue);mana.invoke(null,playerValue,3);
        check(counter(probe,"ticks")==1&&counter(probe,"mana")==3,"enabled actual dispatch produces both effects");
        Object healing=heal.getParameterTypes()[0].getConstructor(float.class).newInstance(4f);heal.invoke(null,healing);
        check(amount(healing)==6f&&counter(probe,"heals")==1,"enabled actual healing dispatch applies listener result");
        check(errors==0,"enabled valid listeners emit no framework ERROR");
        Object holder=first(events,"TICKS");Method accessor=holder.getClass().getMethod("listener");accessor.setAccessible(true);
        Object returned=accessor.invoke(holder);
        check(Set.of("erased-concrete","public-erased","runtime-proxy-failure").contains(variant)?returned==probe:Proxy.isProxyClass(returned.getClass()),"erased accessor shape chooses guard/proxy correctly");
        Object manaHolder=first(registry,"MANA_LISTENERS");Method manaAccessor=manaHolder.getClass().getMethod("listener");manaAccessor.setAccessible(true);
        returned=manaAccessor.invoke(manaHolder);
        check(Set.of("concrete-mana","runtime-proxy-failure").contains(variant)?returned==probe:Proxy.isProxyClass(returned.getClass()),"typed mana accessor preserves concrete identity or supplies interface proxy");
        check(com.immortaladdon.orderguard.compat.ContentAdapterPlugin.disabledReason("FANREN_CULTIVATOR").isPresent()==variant.equals("public-erased"),"only complete private dispatch contract remains an available management capability");
        check(ContentRuntimeCapabilities.disabledReason("FANREN_CULTIVATOR").isPresent()==Set.of("public-erased","runtime-proxy-failure").contains(variant),"runtime shape fault is exposed for unknown public callers or an actually failing proxy");
        DcrAccess.current=ContentState.parse("P:FANREN_CULTIVATOR");int baselineErrors=errors;
        for(int i=0;i<1200;i++){tick.invoke(null,playerValue);mana.invoke(null,playerValue,3);}
        healing=heal.getParameterTypes()[0].getConstructor(float.class).newInstance(4f);heal.invoke(null,healing);
        check(counter(probe,"ticks")==1&&counter(probe,"mana")==3&&counter(probe,"heals")==1,"1200 disabled tick/mana dispatches never execute an effect");
        check(amount(healing)==4f,"disabled actual healing keeps input amount");
        check(errors==baselineErrors,"disabled dispatches generate zero framework ERROR calls");
        cleanup.invoke(null,new Object[]{null});check(counter(probe,"cleanups")==1,"actual run-end dispatch cleans up while owner remains disabled");
        check(errors==baselineErrors,"disabled cleanup emits no ERROR");
        // Restore authority without re-registering any listener.
        DcrAccess.current=enabled;tick.invoke(null,playerValue);mana.invoke(null,playerValue,2);
        check(counter(probe,"ticks")==2&&counter(probe,"mana")==5,"same listeners resume after authority change");
        probe.getClass().getField("fail").setBoolean(probe,true);
        tick.invoke(null,playerValue);mana.invoke(null,playerValue,1);
        check(errors==baselineErrors+2,"ordinary callback exceptions retain original two framework error handlers");
        if(Set.of("erased-concrete","public-erased").contains(variant)) {
            var constructor=holder.getClass().getDeclaredConstructors()[0];constructor.setAccessible(true);
            Field list=events.getDeclaredField("TICKS");list.setAccessible(true);
            @SuppressWarnings("unchecked") List<Object> hooks=(List<Object>)list.get(null);hooks.add(constructor.newInstance("fixture",unrelated));
        }else register(events,"onTick",unrelated);
        DcrAccess.current=ContentState.parse("P:FANREN_CULTIVATOR");
        tick.invoke(null,playerValue);
        check(counter(unrelated,"ticks")==1&&errors==baselineErrors+2,"disabled failing owner cannot prevent next unrelated listener or emit ERROR");
        unrelated.getClass().getField("fail").setBoolean(unrelated,true);tick.invoke(null,playerValue);
        check(errors==baselineErrors+3,"unrelated genuine exception still logs while managed owner is disabled");
        proxyDamageNeutral(events,loader);
        System.out.println("DISPATCHER EXECUTION PASS "+variant+" ("+checks+" checks; actual transformed dispatch/accessor bodies, isolated MC/DCR/logger ports; 1200 disabled iterations)");
    }
    private static void proxyDamageNeutral(Class<?> events,ClassLoader loader)throws Exception {
        // This actual framework version has no boolean damage callback. Exercise its actual
        // erased accessor with an interface having the legacy boolean DamagePre contract.
        if(Set.of("erased-concrete","public-erased").contains(variant))return;
        Object listener=Class.forName("com.immortaldlc.fanren.DamageProbe",true,loader).getConstructor().newInstance();
        Class<?> holder=Class.forName(EVENTS+"$Hook",true,events.getClassLoader());
        var ctor=holder.getDeclaredConstructors()[0];ctor.setAccessible(true);Object hook=ctor.newInstance("fixture",listener);
        Method accessor=holder.getMethod("listener");accessor.setAccessible(true);Object proxy=accessor.invoke(hook);
        var method=Class.forName("validation.DamageCallback",true,loader).getMethod("onDamagePre");
        check((Boolean)method.invoke(proxy)&&counter(listener,"calls")==0,"disabled accessor-produced DamagePre proxy returns neutral true");
        DcrAccess.current=ContentState.parse("");
        check(!(Boolean)method.invoke(proxy)&&counter(listener,"calls")==1,"enabled same DamagePre proxy invokes original false result");
    }
    private static void register(Class<?> owner,String method,Object listener)throws Exception {
        Method entry=Arrays.stream(owner.getMethods()).filter(m->m.getName().equals(method)).findFirst().orElseThrow();
        entry.invoke(null,"fixture",listener);
    }
    private static Object first(Class<?> owner,String field)throws Exception {Field f=owner.getDeclaredField(field);f.setAccessible(true);return ((List<?>)f.get(null)).get(0);}
    private static int counter(Object object,String field)throws Exception{return object.getClass().getField(field).getInt(object);}
    private static float amount(Object event)throws Exception{return (Float)event.getClass().getMethod("getAmount").invoke(event);}
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static void rejectedBoundaries()throws Exception {
        ClassNode marker=new Service().getClassNode("com.immortaladdon.orderguard.mixin.FrameworkDispatcherMixin",false);
        for(String mutation:List.of("valid","missing-catch","narrow-catch","ambiguous-catch","backward-continuation","unknown-callback")) {
            ClassNode node=new Service().getClassNode(EVENTS,false);MethodNode tick=node.methods.stream().filter(m->m.name.equals("tick")).findFirst().orElseThrow();
            TryCatchBlockNode boundary=tick.tryCatchBlocks.get(0);
            switch(mutation) {
                case "missing-catch"->tick.tryCatchBlocks.clear();
                case "narrow-catch"->boundary.type="java/lang/RuntimeException";
                case "ambiguous-catch"->tick.tryCatchBlocks.add(new TryCatchBlockNode(boundary.start,boundary.end,boundary.handler,boundary.type));
                case "backward-continuation"->{AbstractInsnNode exit=boundary.handler.getPrevious();while(exit.getOpcode()<0)exit=exit.getPrevious();((JumpInsnNode)exit).label=boundary.start;}
                case "unknown-callback"->{for(AbstractInsnNode instruction:tick.instructions)if(instruction instanceof MethodInsnNode c&&c.name.equals("onTick"))c.owner="validation/UnknownCallback";}
            }
            String reason=com.immortaladdon.orderguard.compat.ContentAdapterPlugin.unsupported(node,marker);
            check((reason==null)==mutation.equals("valid"),"dispatcher capability rejects unverified boundary: "+mutation);
        }
    }
    private static void project(ClassNode node,Set<String> methods,Set<String> fields) {
        node.methods.removeIf(m->!methods.contains(m.name));node.fields.removeIf(f->!fields.contains(f.name));
        MethodNode init=new MethodNode(ACC_STATIC,"<clinit>","()V",null,null);
        for(FieldNode field:node.fields){init.instructions.add(new TypeInsnNode(NEW,"java/util/concurrent/CopyOnWriteArrayList"));init.instructions.add(new InsnNode(DUP));
            init.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/util/concurrent/CopyOnWriteArrayList","<init>","()V",false));init.instructions.add(new FieldInsnNode(PUTSTATIC,node.name,field.name,field.desc));}
        init.instructions.add(new InsnNode(RETURN));init.maxStack=2;node.methods.add(init);
    }
}
