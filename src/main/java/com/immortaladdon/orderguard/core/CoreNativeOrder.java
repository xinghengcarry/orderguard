package com.immortaladdon.orderguard.core;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Reads native registration order from the selected archive without executing core
 * classes or learning a baseline from DLC-mutated runtime tables. No hash allowlist.
 */
public final class CoreNativeOrder implements Opcodes {
    private CoreNativeOrder() {}
    public static Map<String,List<String>> read(Map<String,byte[]> classes) {
        try {
            var result=new LinkedHashMap<String,List<String>>();
            result.put("profession",enums(node(classes,CoreProfiles.CLASSES.get(0))));
            result.put("talent",talents(node(classes,CoreProfiles.CLASSES.get(1))));
            result.put("tags",tags(node(classes,CoreProfiles.CLASSES.get(2))));
            result.put("debuff",enums(node(classes,CoreProfiles.CLASSES.get(3))));
            for(var entry:result.entrySet())if(entry.getValue().isEmpty()||entry.getValue().stream().anyMatch(String::isBlank)||new HashSet<>(entry.getValue()).size()!=entry.getValue().size())
                throw new IllegalStateException("Native registration identities incomplete/duplicate: "+entry.getKey());
            return Collections.unmodifiableMap(result);
        }catch(AnalyzerException e){throw new IllegalStateException("Cannot read native registration operands",e);}
    }
    private static ClassNode node(Map<String,byte[]> classes,String entry) {
        var n=new ClassNode();new ClassReader(Objects.requireNonNull(classes.get(entry),entry)).accept(n,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        if(!entry.equals(n.name+".class"))throw new IllegalStateException("Wrong native class "+entry);return n;
    }
    private static List<String> enums(ClassNode n) {
        String desc="L"+n.name+";";
        var declared=new HashSet<String>();for(var f:n.fields)if((f.access&ACC_ENUM)!=0&&f.desc.equals(desc))declared.add(f.name);
        var method=n.methods.stream().filter(m->m.name.equals("$values")&&m.desc.equals("()["+desc)).findFirst().orElseThrow(()->new IllegalStateException("Native enum array builder unavailable: "+n.name));
        var names=new ArrayList<String>();for(var ins:method.instructions)if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(n.name)&&f.desc.equals(desc))names.add(f.name);
        if(names.size()!=declared.size()||!new HashSet<>(names).equals(declared))throw new IllegalStateException("Native enum array differs from declared constants: "+n.name);
        return List.copyOf(names);
    }
    private static MethodNode initializer(ClassNode n){return n.methods.stream().filter(m->m.name.equals("<clinit>")).findFirst().orElseThrow();}
    private static Frame<SourceValue>[] frames(ClassNode n,MethodNode m)throws AnalyzerException {
        return new Analyzer<>(new SourceInterpreter(ASM9){
            @Override public SourceValue copyOperation(AbstractInsnNode ins,SourceValue value){return value;}
        }).analyze(n.name,m);
    }
    private static Object literal(SourceValue value) {
        if(value==null||value.insns.size()!=1)throw new IllegalStateException("Native identity is not a single literal");
        var ins=value.insns.iterator().next();
        if(ins instanceof LdcInsnNode ldc)return ldc.cst;
        if(ins instanceof IntInsnNode number)return number.operand;
        if(ins.getOpcode()>=ICONST_M1&&ins.getOpcode()<=ICONST_5)return ins.getOpcode()-ICONST_0;
        throw new IllegalStateException("Native identity literal unavailable");
    }
    private static List<String> talents(ClassNode n)throws AnalyzerException {
        var m=initializer(n);var frames=frames(n,m);var names=new ArrayList<String>();
        String returned="L"+n.name+";";
        for(int i=0;i<m.instructions.size();i++)if(m.instructions.get(i) instanceof MethodInsnNode c&&c.getOpcode()==INVOKESTATIC&&c.owner.equals(n.name)&&c.name.equals("add")&&Type.getReturnType(c.desc).getDescriptor().equals(returned)) {
            var args=Type.getArgumentTypes(c.desc);
            if(args.length==0||!args[0].getDescriptor().equals("Ljava/lang/String;"))throw new IllegalStateException("Native talent registration has no identity argument");
            names.add((String)literal(frames[i].getStack(frames[i].getStackSize()-args.length)));
        }
        long declared=n.fields.stream().filter(f->(f.access&ACC_STATIC)!=0&&f.desc.equals(returned)).count();
        if(names.size()!=declared)throw new IllegalStateException("Native talent registration count differs from declarations");
        return List.copyOf(names);
    }
    private static List<String> tags(ClassNode n)throws AnalyzerException {
        var m=initializer(n);var frames=frames(n,m);
        for(int i=0;i<m.instructions.size();i++)if(m.instructions.get(i) instanceof FieldInsnNode f&&f.getOpcode()==PUTSTATIC&&f.owner.equals(n.name)&&f.name.equals("TAGS")) {
            var source=frames[i].getStack(frames[i].getStackSize()-1);
            if(source.insns.size()!=1||!(source.insns.iterator().next() instanceof MethodInsnNode call)||!call.owner.equals("java/util/List")||!call.name.equals("of"))throw new IllegalStateException("Native TAGS list constructor unavailable");
            int at=m.instructions.indexOf(call);var frame=frames[at];var args=Type.getArgumentTypes(call.desc);var names=new ArrayList<String>();
            if(args.length==1&&args[0].getSort()==Type.ARRAY) {
                var array=frame.getStack(frame.getStackSize()-1);var slots=new TreeMap<Integer,String>();
                if(array.insns.size()!=1||!(array.insns.iterator().next() instanceof TypeInsnNode allocation)||allocation.getOpcode()!=ANEWARRAY)throw new IllegalStateException("Native TAGS array allocation unavailable");
                var allocationFrame=frames[m.instructions.indexOf(allocation)];int length=(Integer)literal(allocationFrame.getStack(allocationFrame.getStackSize()-1));
                for(int j=0;j<at;j++)if(m.instructions.get(j).getOpcode()==AASTORE) {
                    var a=frames[j];int size=a.getStackSize();if(!a.getStack(size-3).insns.equals(array.insns))continue;
                    int index=(Integer)literal(a.getStack(size-2));String value=(String)literal(a.getStack(size-1));
                    if(slots.putIfAbsent(index,value)!=null)throw new IllegalStateException("Native TAGS duplicate array slot");
                }
                for(int j=0;j<length;j++)names.add(Objects.requireNonNull(slots.get(j),"Native TAGS hole"));
                if(slots.size()!=length)throw new IllegalStateException("Native TAGS array size mismatch");
            }else for(int j=0;j<args.length;j++)names.add((String)literal(frame.getStack(frame.getStackSize()-args.length+j)));
            return List.copyOf(names);
        }
        throw new IllegalStateException("Native TAGS assignment unavailable");
    }
}
