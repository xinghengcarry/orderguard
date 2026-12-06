import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.*;
import com.immortaladdon.orderguard.debuff.*;
import com.immortaladdon.orderguard.compat.ContentAdapterPlugin;

public final class MixinCapabilityHarness implements Opcodes {
    static int checks;
    static ClassNode read(String name)throws Exception{return new SelfMixinHarness.OfflineService().getClassNode(name);}
    static ClassNode copy(ClassNode n){ClassNode out=new ClassNode();n.accept(out);return out;}
    static void check(boolean b,String label){checks++;if(!b)throw new AssertionError(label);}
    static boolean calls(MethodNode m,String name){for(var i:m.instructions)if(i instanceof MethodInsnNode c&&c.name.contains(name))return true;return false;}
    static void rejected(Runnable run,String label){try{run.run();throw new AssertionError(label);}catch(RuntimeException good){checks++;}}
    static ClassNode merged()throws Exception {
        ClassNode n=read("com.tearhpi.immortal.mixin.MobMixin");String old=n.name;n.name="net/minecraft/world/entity/Mob";
        for(var m:n.methods){if(m.visibleAnnotations!=null)for(var a:m.visibleAnnotations)if(a.desc.endsWith("MixinMerged;"))a.values=List.of("mixin","third.party.NewOwner");
            for(var i:m.instructions)if(i instanceof FieldInsnNode f&&f.owner.equals(old))f.owner=n.name;else if(i instanceof MethodInsnNode c&&c.owner.equals(old))c.owner=n.name;}
        MethodNode caller=new MethodNode(ACC_PUBLIC,"testTick","()V",null,null);caller.instructions.add(new VarInsnNode(ALOAD,0));caller.instructions.add(new InsnNode(ACONST_NULL));caller.instructions.add(new MethodInsnNode(INVOKESPECIAL,n.name,"immortal$syncDebuffHudData","(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",false));caller.instructions.add(new InsnNode(RETURN));caller.maxLocals=1;caller.maxStack=2;n.methods.add(caller);return n;
    }
    public static void main(String[] args)throws Exception {
        var bytes=new HashMap<String,byte[]>();try(JarFile jar=new JarFile(args[0])){for(String e:HudCapabilities.classes(true))try(var in=jar.getInputStream(jar.getJarEntry(e))){bytes.put(e,in.readAllBytes());}}
        HudCapabilities.check(bytes,true);checks++;var server=new HashMap<>(bytes);server.keySet().removeIf(s->s.contains("/event/mob_name/"));HudCapabilities.check(server,false);checks++;
        rejected(()->HudCapabilities.check(server,true),"client renderer still required");
        var node=merged();MethodNode caller=node.methods.get(node.methods.size()-1);var copy=new InsnList();copy.add(new VarInsnNode(ALOAD,0));copy.add(new InsnNode(ACONST_NULL));copy.add(new MethodInsnNode(INVOKESPECIAL,node.name,"immortal$syncDebuffHudData","(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",false));caller.instructions.insert(copy);
        new HudAdapterPlugin().postApply(node.name,node,"HudMobAdapterMixin",null);check(node.methods.stream().filter(m->m.name.endsWith("immortal$syncDebuffHudData")).allMatch(m->calls(m,"sync")&&m.instructions.size()==4),"two callers + changed owner replaced");
        var noCall=merged();noCall.methods.remove(noCall.methods.size()-1);rejected(()->new HudAdapterPlugin().postApply(noCall.name,noCall,"HudMobAdapterMixin",null),"unreachable producer rejected");
        var wrong=merged();wrong.fields.removeIf(f->f.name.equals("IMMORTAL_DEBUFF_HUD"));rejected(()->new HudAdapterPlugin().postApply(wrong.name,wrong,"HudMobAdapterMixin",null),"actual missing field rejected");
        var multi=merged();var producer=multi.methods.stream().filter(m->m.name.equals("immortal$syncDebuffHudData")).findFirst().orElseThrow();var extra=new MethodNode(ASM9,producer.access,"foreign$immortal$syncDebuffHudData",producer.desc,null,null);producer.accept(extra);multi.methods.add(extra);new HudAdapterPlugin().postApply(multi.name,multi,"HudMobAdapterMixin",null);check(calls(extra,"sync")&&extra.instructions.size()==4,"all producer entries replaced");
        // Pure capability variants model optional class presence independently of actual installation.
        for(String simple:List.of("InventorMenuMixin","FrameworkItemMixin","PlagueWandMixin")) {
            var adapter=read("com.immortaladdon.orderguard.mixin."+simple);ClassNode shape=new ClassNode();shape.name="fixture/"+simple;
            for(var f:adapter.fields)if(f.visibleAnnotations!=null&&f.visibleAnnotations.stream().anyMatch(a->a.desc.endsWith("Shadow;")))shape.fields.add(new FieldNode(f.access,f.name,f.desc,null,null));
            for(var m:adapter.methods) {
                var annotations=new ArrayList<AnnotationNode>();if(m.visibleAnnotations!=null)annotations.addAll(m.visibleAnnotations);if(m.invisibleAnnotations!=null)annotations.addAll(m.invisibleAnnotations);
                for(var a:annotations) {
                    if(a.desc.endsWith("Shadow;"))shape.methods.add(new MethodNode(m.access,m.name,m.desc,null,null));
                    if(a.desc.endsWith("Inject;")||a.desc.endsWith("Redirect;")) {
                        Object selectors=value(a,"method");if(selectors instanceof List<?> list)for(Object sel:list){String s=sel.toString();String name=s.contains("(")?s.substring(0,s.indexOf('(')):s;
                            Type[] params=Type.getArgumentTypes(m.desc);String desc;if(a.desc.endsWith("Redirect;"))desc=m.desc;else if(s.contains("("))desc=s.substring(s.indexOf('('));else {StringBuilder b=new StringBuilder("(");for(int j=0;j<params.length-1;j++)b.append(params[j].getDescriptor());b.append(')').append(params[params.length-1].getDescriptor().contains("Returnable")?"Z":"V");desc=b.toString();}
                            MethodNode actual=new MethodNode(m.access,name,desc,null,null);Object at=value(a,"at");if(at instanceof List<?> ats)at=ats.get(0);if(at instanceof AnnotationNode boundary){Object target=value(boundary,"target");if(target!=null){String t=target.toString();actual.instructions.add(new MethodInsnNode(INVOKESTATIC,t.substring(1,t.indexOf(';')),t.substring(t.indexOf(';')+1,t.indexOf('(')),t.substring(t.indexOf('(')),false));}}
                            shape.methods.add(actual);
                        }
                    }
                }
            }
            check(ContentAdapterPlugin.unsupported(shape,adapter)==null,"complete optional group "+simple);
            ClassNode broken=copy(shape);if(!broken.fields.isEmpty())broken.fields.remove(0);else broken.methods.removeIf(m->m.name.equals("path")||m.name.equals("clearBonuses"));check(ContentAdapterPlugin.unsupported(broken,adapter)!=null,"missing Shadow rejected as group "+simple);
        }
        // Real Mixin transformation for pool adapters; checks original exception/RNG and callbacks survive.
        Method get=MixinService.class.getDeclaredMethod("getInstance");get.setAccessible(true);Object instance=get.invoke(null);
        for(var e:Map.of("service",new SelfMixinHarness.OfflineService(),"propertyService",new SelfMixinHarness.Properties()).entrySet()){Field f=MixinService.class.getDeclaredField(e.getKey());f.setAccessible(true);f.set(instance,e.getValue());}
        MixinBootstrap.init();MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);Mixins.addConfiguration("pool-fixture.json");
        var ctor=Class.forName("org.spongepowered.asm.mixin.transformer.MixinTransformer").getDeclaredConstructor();ctor.setAccessible(true);var transformer=(IMixinTransformer)ctor.newInstance();
        var verifiedClasses=new TreeMap<String,byte[]>();
        for(String target:List.of("com.tearhpi.immortal.game.room.reward.CombatRewardTemplate","com.tearhpi.immortal.unknownarea.exploration.ExplorationEffects")) {
            ClassNode n=read(target);check(transformer.transformClass(env,target,n),"real pool transformer "+target);
            for(var m:n.methods){if((m.access&(ACC_ABSTRACT|ACC_NATIVE))==0){new Analyzer<>(new BasicVerifier()).analyze(n.name,m);checks++;}
                if(m.name.equals("randomEquipment")||m.name.equals("randomWeapon")&&m.desc.contains("ImmortalRarity")||m.name.equals("weaponPool")||m.name.equals("armorPool")) {
                    check(calls(m,"orderguard$"),"pool filtered "+m.name);check(m.instructions.toArray().length>20,"core body retained "+m.name);
                    if(m.name.startsWith("random"))check(calls(m,"removedAll")&&calls(m,"pick"),"empty sentinel and RNG retained "+m.name);
                }
            }
            var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);n.accept(writer);verifiedClasses.put(target,writer.toByteArray());
        }
        JvmVerify.verify(verifiedClasses);
        System.out.println("MIXIN CAPABILITY PASS "+checks+" checks; offline only");
    }
    static Object value(AnnotationNode a,String key){if(a.values!=null)for(int i=0;i<a.values.size();i+=2)if(a.values.get(i).equals(key))return a.values.get(i+1);return null;}
}
