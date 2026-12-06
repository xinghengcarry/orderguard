package com.immortaladdon.orderguard.debuff;

import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** A bounded bytecode-equivalence check, not a claim that arbitrary core changes are safe.
 * Ignores debug information, constant-pool indices and member order. MobMixin is projected
 * onto the HUD dependency closure while retaining ALL member declarations and annotations;
 * the other five interface/effect/render contracts stay whole.
 * The baseline is frozen at development time, never learned from the running core.
 */
public final class HudBytecodeContract {
    private HudBytecodeContract() {}
    public static final List<String> CLASSES=List.of(
            "com/tearhpi/immortal/mixin/MobMixin.class",
            "com/tearhpi/immortal/event/mob_name/ExtraMobNameTag.class",
            "com/tearhpi/immortal/event/mob_name/ExtraMobNameTag$HudCache.class",
            "com/tearhpi/immortal/entity/mob/_ImmortalMob.class",
            "com/tearhpi/immortal/effect/HudMarks.class",
            "com/tearhpi/immortal/effect/DebuffType.class");
    private static final String MOB="com/tearhpi/immortal/mixin/MobMixin";
    private static final Set<String> ROOT_METHODS=Set.of("<init>","<clinit>",
            "immortal$defineDebuffHudData","immortal$syncDebuffHudData",
            "immortal$hasSyncedDebuff","immortal$getSyncedDebuffLevel",
            "immortal$getSyncedDebuffMask","immortal$getSyncedMarkMask",
            "immortal$getSyncedDebuffRevision");

    public static String sha256(byte[] bytes) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    /** Each member has its own digest so failures identify the incompatible member. */
    public static SortedMap<String,String> fingerprint(String entry,byte[] bytes) {
        ClassNode node=new ClassNode();
        new ClassReader(bytes).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        if(!entry.equals(node.name+".class"))throw new IllegalArgumentException("Class identity mismatch: "+entry+" / "+node.name);
        if(node.name.equals(MOB))projectMob(node);
        var methods=node.methods;var fields=node.fields;
        node.methods=new ArrayList<>();node.fields=new ArrayList<>();
        SortedMap<String,String> parts=new TreeMap<>();
        ClassWriter header=new ClassWriter(0);node.accept(header);
        parts.put("class",sha256(header.toByteArray()));
        for(FieldNode field:fields) {
            ClassWriter writer=memberWriter(node);field.accept(writer);writer.visitEnd();
            putUnique(parts,"field "+field.name+" "+field.desc,sha256(writer.toByteArray()));
        }
        for(MethodNode method:methods) {
            // These are verifier/debug bookkeeping, not instructions. The fingerprint bytes
            // are never loaded as classes. Real transformed classes retain their real maxima.
            method.maxStack=0;method.maxLocals=0;method.parameters=null;
            ClassWriter writer=memberWriter(node);method.accept(writer);writer.visitEnd();
            putUnique(parts,"method "+method.name+method.desc,sha256(writer.toByteArray()));
        }
        return parts;
    }

    private static void putUnique(Map<String,String> parts,String key,String digest) {
        if(parts.putIfAbsent(key,digest)!=null)throw new IllegalArgumentException("Duplicate HUD member: "+key);
    }
    private static ClassWriter memberWriter(ClassNode node) {
        ClassWriter writer=new ClassWriter(0);
        writer.visit(node.version,node.access,node.name,node.signature,node.superName,node.interfaces.toArray(String[]::new));
        return writer;
    }
    private static String key(MethodNode method){return method.name+method.desc;}
    private static String key(FieldInsnNode field){return field.name+":"+field.desc;}

    private static void projectMob(ClassNode node) {
        Set<String> methods=new HashSet<>(),fields=new HashSet<>();
        for(var m:node.methods)if(ROOT_METHODS.contains(m.name))methods.add(key(m));
        for(var f:node.fields)if(f.name.equals("IMMORTAL_DEBUFF_HUD"))fields.add(f.name+":"+f.desc);
        // Include callees, all referenced own fields, and every caller/reader/writer of the
        // selected members. New HUD writers cannot hide behind a different method name.
        boolean changed;
        do {
            changed=false;
            for(var m:node.methods) {
                boolean selected=methods.contains(key(m));
                for(var ins:m.instructions) {
                    if(ins instanceof FieldInsnNode f && f.owner.equals(node.name)) {
                        if(selected)changed|=fields.add(key(f));
                        if(fields.contains(key(f)))changed|=methods.add(key(m));
                    }
                    if(ins instanceof MethodInsnNode call && call.owner.equals(node.name)) {
                        if(selected)changed|=methods.add(call.name+call.desc);
                        if(methods.contains(call.name+call.desc))changed|=methods.add(key(m));
                    }
                    // Bootstrap method handles can also reach the selected state.
                    if(ins instanceof InvokeDynamicInsnNode indy) {
                        changed|=handle(indy.bsm,node.name,key(m),selected,methods,fields);
                        for(Object arg:indy.bsmArgs)changed|=constant(arg,node.name,key(m),selected,methods,fields);
                    }
                    if(ins instanceof LdcInsnNode ldc)changed|=constant(ldc.cst,node.name,key(m),selected,methods,fields);
                }
            }
        } while(changed);
        // Even an unrelated handler's injection target, cancellation flag or shadow declaration
        // can disrupt HUD initialization. Relax only its body, never its declaration/annotations.
        for(var method:node.methods)if(!methods.contains(key(method))) {
            method.instructions.clear();method.tryCatchBlocks.clear();
            method.visibleLocalVariableAnnotations=null;method.invisibleLocalVariableAnnotations=null;
        }
    }
    private static boolean constant(Object value,String owner,String caller,boolean selected,Set<String> methods,Set<String> fields) {
        if(value instanceof Handle h)return handle(h,owner,caller,selected,methods,fields);
        boolean changed=false;
        if(value instanceof ConstantDynamic c) {
            changed|=handle(c.getBootstrapMethod(),owner,caller,selected,methods,fields);
            for(int i=0;i<c.getBootstrapMethodArgumentCount();i++)changed|=constant(c.getBootstrapMethodArgument(i),owner,caller,selected,methods,fields);
        }
        return changed;
    }
    private static boolean handle(Handle h,String owner,String caller,boolean selected,Set<String> methods,Set<String> fields) {
        if(!h.getOwner().equals(owner))return false;
        boolean field=h.getTag()<=Opcodes.H_PUTSTATIC;
        Set<String> targets=field?fields:methods;
        String target=h.getName()+(field?":":"")+h.getDesc();
        boolean changed=selected&&targets.add(target);
        if(targets.contains(target))changed|=methods.add(caller);
        return changed;
    }

    public static List<String> differences(Map<String,String> expected,Map<String,String> actual) {
        var keys=new TreeSet<>(expected.keySet());keys.addAll(actual.keySet());
        List<String> result=new ArrayList<>();
        for(String key:keys)if(!Objects.equals(expected.get(key),actual.get(key)))
            result.add((!actual.containsKey(key)?"missing ":!expected.containsKey(key)?"added ":"changed ")+key);
        return result;
    }
}
