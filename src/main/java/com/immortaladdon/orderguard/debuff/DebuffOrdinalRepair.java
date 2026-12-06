package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.DebuffType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.*;
import java.util.*;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/** Repairs the extension segment transactionally before publishing a HUD dictionary.
 * Keeps $VALUES and texture/type pairing in their current order.
 */
final class DebuffOrdinalRepair {
    private static final String ENUM="com/tearhpi/immortal/effect/DebuffType";
    private static final String SWITCH="$SwitchMap$"+ENUM.replace('/','$');
    private DebuffOrdinalRepair() {}

    static void prepare() {
        synchronized(DebuffType.class) {
            DebuffType[] values=DebuffType.values();
            try {
                var nativeNames=Baseline.of("debuff");
                var rows=new ArrayList<OrdinalRepairPlan.Row>();
                var semantics=new ArrayList<DebuffContract.Entry>();
                for(int i=0;i<values.length;i++) {
                    DebuffType value=values[i];
                    if(value==null)throw new IllegalStateException("Debuff repair: null entry at index="+i);
                    var id=ForgeRegistries.MOB_EFFECTS.getKey(value.effect());
                    rows.add(new OrdinalRepairPlan.Row(value,id==null?null:id.toString()));
                    semantics.add(new DebuffContract.Entry(id==null?null:id.toString(),value.isLeveled(),value.isPowerful(),value.maxLevel()));
                }
                var expectedContract=new DebuffContract(semantics);
                var plan=new OrdinalRepairPlan(rows,nativeNames);
                if(!plan.needed())return;
                // Native names must still refer to the original core constants.
                for(int i=0;i<nativeNames.size();i++)if(Reflect.getStatic(DebuffType.class,nativeNames.get(i))!=values[i])
                    throw new IllegalStateException("Debuff repair: native constant replaced: "+nativeNames.get(i));
                OrderGuardMod.LOG.warn("[OGHUD-ORDINAL] PREFLIGHT {}",plan.descriptions());
                List<OrdinalRepairPlan.Change> changes=new ArrayList<>();
                scanCaches(plan,changes);
                addMobCaches(values,changes);
                Object constants=Reflect.getReferenceField(DebuffType.class,"enumConstants");
                Object directory=Reflect.getReferenceField(DebuffType.class,"enumConstantDirectory");
                changes.add(new OrdinalRepairPlan.Change() {
                    public void check() {
                        if(Reflect.getReferenceField(DebuffType.class,"enumConstants")!=constants
                                ||Reflect.getReferenceField(DebuffType.class,"enumConstantDirectory")!=directory)
                            throw new IllegalStateException("Debuff enum cache changed during preflight");
                    }
                    public void apply(){Reflect.clearEnumCaches(DebuffType.class);}
                    public void rollback(){
                        if(!Reflect.putReferenceField(DebuffType.class,"enumConstants",constants)
                                ||!Reflect.putReferenceField(DebuffType.class,"enumConstantDirectory",directory))
                            throw new IllegalStateException("Debuff enum cache rollback failed");
                    }
                });
                Runnable checkRegistry=()->{
                    if(!same(values,DebuffType.values()))throw new IllegalStateException("Debuff array changed during repair; refusing stale write");
                    for(int i=0;i<values.length;i++)if(!rows.get(i).effectId().equals(String.valueOf(ForgeRegistries.MOB_EFFECTS.getKey(values[i].effect()))))
                        throw new IllegalStateException("Debuff effect changed during repair at index="+i);
                };
                plan.commit(changes,checkRegistry,()->{
                    if(!expectedContract.equals(DebuffSnapshot.capture().contract))throw new IllegalStateException("Debuff semantics changed during repair");
                    if(!same(values,DebuffType.class.getEnumConstants()))throw new IllegalStateException("Debuff enum cache verification failed");
                    for(var value:values)if(Enum.valueOf(DebuffType.class,value.name())!=value)
                        throw new IllegalStateException("Debuff valueOf verification failed: "+value.name());
                });
                OrderGuardMod.LOG.warn("[OGHUD-ORDINAL] REPAIRED {}; array order preserved; checked cache writes={}",plan.descriptions(),changes.size());
            } catch(RuntimeException|LinkageError failure) {
                OrderGuardMod.LOG.error("[OGHUD-ORDINAL] REJECT: {}",describe(values),failure);
                throw failure;
            }
        }
    }
    private static List<String> describe(DebuffType[] values) {
        var rows=new ArrayList<String>();
        for(int i=0;i<values.length;i++)rows.add(i+":"+(values[i]==null?"null":values[i].name()+" ordinal="+values[i].ordinal()));
        return rows;
    }
    private static boolean same(Object[] a,Object[] b) {
        if(b==null||a.length!=b.length)return false;
        for(int i=0;i<a.length;i++)if(a[i]!=b[i])return false;
        return true;
    }
    private static void addMobCaches(DebuffType[] values,List<OrdinalRepairPlan.Change> changes) {
        Class<?> mob=net.minecraft.world.entity.Mob.class;
        Field types=Objects.requireNonNull(Reflect.field(mob,"IMMORTAL_DEBUFF_TYPES"),"Missing Mob debuff types cache");
        Field keys=Objects.requireNonNull(Reflect.field(mob,"IMMORTAL_DEBUFF_LEVEL_KEYS"),"Missing Mob debuff level cache");
        Object oldTypes=Reflect.peekStatic(types),oldKeys=Reflect.peekStatic(keys);
        // An uninitialized Mob will construct these from the repaired enum at its own startup.
        if(oldTypes==null&&oldKeys==null)return;
        if(!(oldTypes instanceof DebuffType[])||!(oldKeys instanceof String[]))throw new IllegalStateException("Unexpected Mob HUD cache type");
        String[] nextKeys=new String[values.length];for(int i=0;i<values.length;i++)nextKeys[i]="L"+i;
        changes.add(referenceChange(types,oldTypes,values.clone()));
        changes.add(referenceChange(keys,oldKeys,nextKeys));
        // ExtraMobNameTag's arrays are paired by object identity, not enum.ordinal().
        // Existing HudCacheMixin / DebuffPresentation rebuild them by stable effect ID.
        // Preserve DLC custom texture pairings and intentionally omitted custom-rendered types.
    }
    private static OrdinalRepairPlan.Change referenceChange(Field field,Object before,Object after) {
        Object[] copy=before instanceof Object[] array?array.clone():null;
        return new OrdinalRepairPlan.Change() {
            public void check(){
                if(Reflect.peekStatic(field)!=before || copy!=null&&!Arrays.equals(copy,(Object[])before))
                    throw new IllegalStateException("Debuff cache changed during preflight: "+field);
            }
            public void apply(){
                check();
                if(!Reflect.putStatic(field.getDeclaringClass(),field,after)||Reflect.peekStatic(field)!=after)
                    throw new IllegalStateException("Debuff cache write failed: "+field);
            }
            public void rollback(){
                Object current=Reflect.peekStatic(field);
                if(current==before)return;
                if(current!=after)throw new IllegalStateException("Debuff cache replaced externally; did not overwrite: "+field);
                if(!Reflect.putStatic(field.getDeclaringClass(),field,before))throw new IllegalStateException("Debuff cache rollback failed: "+field);
            }
        };
    }
    /** Reads Forge-owned resource roots, including nested jars; never runs holder initializers. */
    private static void scanCaches(OrdinalRepairPlan plan,List<OrdinalRepairPlan.Change> changes) {
        ModList mods=Objects.requireNonNull(ModList.get(),"Forge mod list unavailable for debuff cache audit");
        Set<java.net.URI> seen=new HashSet<>();
        Map<Object,OrdinalRepairPlan.Change> migrated=new IdentityHashMap<>();
        int archives=0,classes=0,holders=0;
        for(var info:mods.getModFiles()) {
            var file=info.getFile();
            String source="mod="+file.getFileName(),entry="<root>";
            try {
                // getFilePath() can be a jij: PathPath with an empty toString(). Its
                // toFile() loses the provider and cannot open the nested archive.
                // Forge already owns the mounted view; close only our walk stream.
                Path root=file.findResource("");
                var uri=root.toUri();
                source+=" root="+uri+" provider="+root.getFileSystem().provider().getScheme();
                if(!seen.add(uri))continue;
                if(!Files.isDirectory(root))throw new IllegalStateException("Mod resource root unavailable");
                archives++;
                try(var paths=Files.walk(root)) {
                    var entries=paths.filter(path->path.toString().endsWith(".class")).iterator();
                    while(entries.hasNext()) {
                        Path path=entries.next();entry=root.relativize(path).toString();
                        // Metadata and inactive multi-release overlays cannot hold live static caches.
                        String portable=entry.replace('\\','/');
                        if(portable.equals("module-info.class")||portable.endsWith("/package-info.class")||portable.startsWith("META-INF/versions/"))continue;
                        byte[] bytes;
                        try {bytes=Files.readAllBytes(path);}
                        catch(java.io.IOException|RuntimeException unreadable) {
                            inspectUnreadableClass(portable,unreadable,plan,changes,migrated);continue;
                        }
                        classes++;
                        String markers=new String(bytes,java.nio.charset.StandardCharsets.ISO_8859_1);
                        // Raw collection fields can receive Debuff caches from another factory
                        // without referencing DebuffType in this holder's constant pool.
                        if(!markers.contains(SWITCH)&&!markers.contains("java/util/EnumMap")&&!markers.contains("java/util/EnumSet")
                                &&(!markers.contains(ENUM)||!markers.contains("java/util/")))continue;
                        // Field discovery does not interpret method instructions. Newer class versions
                        // use the same constant-pool/field format; ASM's version ceiling is not a cache failure.
                        byte[] readable=bytes;
                        if(bytes.length>8&&(((bytes[6]&255)<<8)|(bytes[7]&255))>Opcodes.V17){readable=bytes.clone();readable[6]=0;readable[7]=(byte)Opcodes.V17;}
                        ClassNode node=new ClassNode();
                        try {new ClassReader(readable).accept(node,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);}
                        catch(RuntimeException malformed) {inspectUnreadableClass(portable,malformed,plan,changes,migrated);continue;}
                        var candidates=node.fields.stream().filter(f->(f.access&Opcodes.ACC_STATIC)!=0
                                && (f.name.equals(SWITCH)||f.signature!=null&&f.signature.contains(ENUM)
                                ||f.signature==null&&(f.desc.equals("Ljava/util/EnumMap;")||f.desc.equals("Ljava/util/EnumSet;")))).toList();
                        if(candidates.isEmpty())continue;
                        Class<?> holder;
                        try {holder=Class.forName(node.name.replace('/','.'),false,DebuffOrdinalRepair.class.getClassLoader());}
                        catch(ClassNotFoundException|NoClassDefFoundError|UnsupportedClassVersionError unavailable){continue;} // unavailable holder cannot own live state
                        holders++;
                        for(var candidate:candidates) {
                            Field field=Reflect.field(holder,candidate.name);
                            if(field==null)throw new IllegalStateException("Debuff cache field unavailable: "+node.name+"."+candidate.name);
                            Object live=Reflect.peekStatic(field);if(live==null)continue;
                            if(candidate.name.equals(SWITCH)) {
                                if(!(live instanceof int[] old))throw new IllegalStateException("Unexpected debuff switch cache: "+field);
                                ClassNode code=new ClassNode();new ClassReader(readable).accept(code,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                                changes.add(DebuffCacheMigration.switchChange(field,old,DebuffCacheMigration.switchValues(plan,old,code,candidate.name,ENUM)));
                            } else if(live instanceof EnumMap<?,?>&&Reflect.getReferenceField(live,"keyType")==DebuffType.class
                                    ||live instanceof EnumSet<?> && Reflect.getReferenceField(live,"elementType")==DebuffType.class) {
                                DebuffCacheMigration.collect(plan,field,live,changes,migrated);
                            }
                        }
                    }
                }
            } catch(java.io.IOException|RuntimeException|LinkageError failure) {
                throw new IllegalStateException("Debuff cache audit failed: "+source+" entry="+entry+": "+failure,failure);
            }
        }
        OrderGuardMod.LOG.info("[OGHUD-ORDINAL] CACHE-AUDIT files={} classes={} holders={}",archives,classes,holders);
    }
    /** A resource failure is scoped using the real holder, without initializing it.
     * Unavailable classes cannot own live caches; unrelated loaded fields need no bytecode.
     * Related caches still migrate, or report their specific unrecoverable identity slot.
     */
    private static void inspectUnreadableClass(String entry,Throwable failure,OrdinalRepairPlan plan,
            List<OrdinalRepairPlan.Change> changes,Map<Object,OrdinalRepairPlan.Change> migrated) {
        String binary=entry.substring(0,entry.length()-6).replace('/','.');
        Class<?> holder;
        try {holder=Class.forName(binary,false,DebuffOrdinalRepair.class.getClassLoader());}
        catch(ClassNotFoundException|NoClassDefFoundError|UnsupportedClassVersionError absent){return;}
        try {
            for(Field field:holder.getDeclaredFields()) {
                if(!Modifier.isStatic(field.getModifiers())||field.getType().isPrimitive())continue;
                Object live=Reflect.peekStatic(field);if(live==null)continue;
                if(field.getName().equals(SWITCH)) {
                    if(!(live instanceof int[] old))throw new IllegalStateException("Unexpected debuff switch cache: "+field);
                    changes.add(DebuffCacheMigration.switchChange(field,old,plan.switchValues(old,field.toString())));
                } else if(live instanceof EnumMap<?,?>&&Reflect.getReferenceField(live,"keyType")==DebuffType.class
                        ||live instanceof EnumSet<?> && Reflect.getReferenceField(live,"elementType")==DebuffType.class) {
                    DebuffCacheMigration.collect(plan,field,live,changes,migrated);
                }
            }
            OrderGuardMod.LOG.warn("[OGHUD-ORDINAL] Resource audit recovered using loaded holder: {} ({})",entry,failure.toString());
        } catch(RuntimeException|LinkageError related) {
            related.addSuppressed(failure);throw related;
        }
    }
}
