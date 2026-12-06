package com.immortaladdon.orderguard.core;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Interprets identities in raw archive bytes only. Never executes a core class or
 * learns a baseline from a transformed runtime table. Unknown data flow fails locally. */
public final class CoreNativeOrder implements Opcodes {
    private CoreNativeOrder() { }
    public static Map<String,List<String>> read(Map<String,byte[]> classes) {
        var result=new LinkedHashMap<String,List<String>>();
        for(String table:CoreProfiles.TABLES)result.put(table,readTable(classes,table));
        return Collections.unmodifiableMap(result);
    }
    /** A table has no parse dependency on unrelated core tables. */
    public static List<String> readTable(Map<String,byte[]> classes,String table) {
        int index=CoreProfiles.TABLES.indexOf(table);
        if(index<0)throw new IllegalArgumentException("Unknown native table: "+table);
        String entry=CoreProfiles.CLASSES.get(index);
        var node=new ClassNode();new ClassReader(Objects.requireNonNull(classes.get(entry),entry)).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        if(!entry.equals(node.name+".class"))throw new IllegalStateException("Wrong native class "+entry);
        try {
            var reader=new Reader(node);
            List<String> names=switch(table) {
                case "profession","debuff" -> reader.enums();
                case "talent" -> reader.talents();
                case "tags" -> reader.strings(reader.field("TAGS",new HashSet<>()));
                default -> throw new IllegalArgumentException(table);
            };
            reader.verifySequenceUses();
            if(names.isEmpty()||names.stream().anyMatch(String::isBlank)||new HashSet<>(names).size()!=names.size())
                throw new IllegalStateException("Native registration identities incomplete/duplicate: "+table);
            return List.copyOf(names);
        }catch(AnalyzerException e){throw new IllegalStateException("Cannot read native registration operands: "+table,e);}
    }
    private record Ref(Context context,SourceValue value,int before) { }
    private record ArrayValue(List<Object> values) { }
    private record TalentValue(String id) { }
    private static final class Context {
        final MethodNode method;final Frame<SourceValue>[] frames;final Map<Integer,Ref> arguments;
        Context(ClassNode owner,MethodNode method,Map<Integer,Ref> arguments)throws AnalyzerException {
            this.method=method;this.arguments=arguments;
            frames=new Analyzer<>(new SourceInterpreter(ASM9){
                @Override public SourceValue copyOperation(AbstractInsnNode ins,SourceValue value){return value;}
                @Override public SourceValue newParameterValue(boolean instance,int local,Type type){return new SourceValue(type.getSize(),new VarInsnNode(ALOAD,local));}
            }).analyze(owner.name,method);
        }
        Ref stack(int at,int below){var frame=frames[at];if(frame==null)throw new IllegalStateException("Unreachable native registration");return new Ref(this,frame.getStack(frame.getStackSize()-1-below),at);}
    }
    private static final class Reader {
        final ClassNode owner;final Context clinit;
        final Map<Context,Map<Integer,Context>> calls=new IdentityHashMap<>();
        final Map<Context,Set<AbstractInsnNode>> sequenceSources=new IdentityHashMap<>();
        final Map<Context,Set<AbstractInsnNode>> allowedWrites=new IdentityHashMap<>();
        final Set<String> sequenceFields=new HashSet<>();
        final Set<String> aliasHelpers=new HashSet<>();
        Reader(ClassNode owner)throws AnalyzerException {this.owner=owner;clinit=context(method("<clinit>","()V"),Map.of());}
        Context context(MethodNode method,Map<Integer,Ref> args)throws AnalyzerException{return new Context(owner,method,args);}
        MethodNode method(String name,String desc){return owner.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).findFirst().orElseThrow(()->bad("Missing helper "+name+desc));}
        IllegalStateException bad(String why){return new IllegalStateException(why+" in "+owner.name);}
        List<String> strings(Object value){
            List<?> list=value instanceof ArrayValue array?array.values():value instanceof List<?> l?l:null;
            if(list==null)throw bad("Native sequence unavailable");
            var result=new ArrayList<String>();for(Object item:list){if(!(item instanceof String s))throw bad("Native identity is not a string");result.add(s);}return result;
        }
        Object field(String name,Set<String> active)throws AnalyzerException {
            String key="field:"+name;if(!active.add(key))throw bad("Recursive native field "+name);
            try {
                var f=owner.fields.stream().filter(x->x.name.equals(name)).findFirst().orElseThrow(()->bad("Missing field "+name));
                var assignments=new ArrayList<Ref>();assignments(clinit,name,assignments,new HashSet<>());
                if(assignments.size()>1)throw bad("Multiple native assignments: "+name);
                if(assignments.isEmpty()){if(f.value!=null)return f.value;throw bad("Native assignment unavailable: "+name);}
                Object result=value(assignments.get(0),active);
                if(isSequence(result))sequenceFields.add(name);
                return result;
            }finally{active.remove(key);}
        }
        boolean writesField(MethodNode method,String name,Set<String> seen) {
            if(!seen.add(method.name+method.desc))return false;
            for(var ins:method.instructions) {
                if(ins instanceof FieldInsnNode f&&f.getOpcode()==PUTSTATIC&&f.owner.equals(owner.name)&&f.name.equals(name))return true;
                if(ins instanceof MethodInsnNode call&&call.getOpcode()==INVOKESTATIC&&call.owner.equals(owner.name)&&writesField(method(call.name,call.desc),name,seen))return true;
            }
            return false;
        }
        void assignments(Context c,String name,List<Ref> result,Set<String> active)throws AnalyzerException {
            String key=c.method.name+c.method.desc;if(!active.add(key))throw bad("Recursive native field initializer");
            try {for(int i=0;i<c.method.instructions.size();i++) {
                var ins=c.method.instructions.get(i);
                if(ins instanceof FieldInsnNode put&&put.getOpcode()==PUTSTATIC&&put.owner.equals(owner.name)&&put.name.equals(name)){unconditional(c,i,-1);result.add(c.stack(i,0));}
                if(ins instanceof MethodInsnNode call&&call.getOpcode()==INVOKESTATIC&&call.owner.equals(owner.name)&&writesField(method(call.name,call.desc),name,new HashSet<>())) {
                    unconditional(c,i,-1);assignments(called(c,i,call),name,result,active);
                }
            }}finally{active.remove(key);}
        }
        Object value(Ref ref,Set<String> active)throws AnalyzerException {
            Object result=resolve(ref,active);
            if(isSequence(result))sequenceSources.computeIfAbsent(ref.context(),unused->new HashSet<>()).addAll(ref.value().insns);
            return result;
        }
        boolean isSequence(Object value){return value instanceof ArrayValue||value instanceof List<?>;}
        Object resolve(Ref ref,Set<String> active)throws AnalyzerException {
            if(ref.value()==null||ref.value().insns.size()!=1)throw bad("Ambiguous native operand");
            var ins=ref.value().insns.iterator().next();var c=ref.context();int at=c.method.instructions.indexOf(ins);
            if(ins instanceof VarInsnNode variable&&at<0){var bound=c.arguments.get(variable.var);if(bound==null)throw bad("Unbound helper parameter");return value(bound,active);}
            if(ins instanceof LdcInsnNode ldc)return ldc.cst;
            if(ins instanceof IntInsnNode number)return number.operand;
            if(ins.getOpcode()>=ICONST_M1&&ins.getOpcode()<=ICONST_5)return ins.getOpcode()-ICONST_0;
            if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(owner.name)) {
                if((owner.access&ACC_ENUM)!=0&&f.desc.equals("L"+owner.name+";"))return f.name;
                return field(f.name,active);
            }
            if(ins.getOpcode()==CHECKCAST)return value(c.stack(at,0),active);
            if(ins instanceof TypeInsnNode allocation&&allocation.getOpcode()==ANEWARRAY) {
                Object count=value(c.stack(at,0),active);if(!(count instanceof Integer length)||length<0||length>100000)throw bad("Invalid native array size");
                var slots=new TreeMap<Integer,Object>();
                for(int i=at+1;i<ref.before();i++)if(c.method.instructions.get(i).getOpcode()==AASTORE&&c.frames[i]!=null&&c.stack(i,2).value().insns.equals(ref.value().insns)) {
                    unconditional(c,i,ref.before());
                    Object index=value(c.stack(i,1),active);if(!(index instanceof Integer n)||n<0||n>=length||slots.containsKey(n))throw bad("Invalid/duplicate native array slot");
                    slots.put(n,value(c.stack(i,0),active));
                    allowedWrites.computeIfAbsent(c,unused->new HashSet<>()).add(c.method.instructions.get(i));
                }
                if(slots.size()!=length)throw bad("Native array has holes");return new ArrayValue(List.copyOf(slots.values()));
            }
            if(ins instanceof TypeInsnNode allocation&&allocation.getOpcode()==NEW) {
                MethodInsnNode constructor=null;int ctorAt=-1;
                for(int i=at+1;i<=ref.before();i++)if(c.method.instructions.get(i) instanceof MethodInsnNode call&&call.getOpcode()==INVOKESPECIAL&&call.name.equals("<init>")&&call.owner.equals(allocation.desc)) {
                    int count=Type.getArgumentTypes(call.desc).length;
                    if(c.frames[i]!=null&&c.stack(i,count).value().insns.equals(ref.value().insns)){if(constructor!=null)throw bad("Ambiguous constructor");constructor=call;ctorAt=i;}
                }
                if(constructor==null)throw bad("Native constructor unavailable");var types=Type.getArgumentTypes(constructor.desc);
                if(allocation.desc.equals(owner.name)) {
                    // Follow the actual id field assignment rather than assuming a
                    // particular constructor parameter position or helper signature.
                    var arguments=new LinkedHashMap<Integer,Ref>();int slot=1;
                    for(int i=0;i<types.length;i++){arguments.put(slot,c.stack(ctorAt,types.length-1-i));slot+=types[i].getSize();}
                    var constructorContext=context(method("<init>",constructor.desc),arguments);Ref identity=null;
                    for(int i=0;i<constructorContext.method.instructions.size();i++)if(constructorContext.method.instructions.get(i) instanceof FieldInsnNode put&&put.getOpcode()==PUTFIELD&&put.owner.equals(owner.name)&&put.name.equals("id")) {
                        if(identity!=null)throw bad("Multiple native talent id assignments");identity=constructorContext.stack(i,0);unconditional(constructorContext,i,-1);
                    }
                    if(identity==null)throw bad("Native talent id assignment unavailable");
                    Object id=value(identity,active);if(!(id instanceof String text))throw bad("Native talent id is not a string");return new TalentValue(text);
                }
                if(Set.of("java/util/ArrayList","java/util/LinkedList","java/util/Vector").contains(allocation.desc)) {
                    if(types.length==0)return List.of();
                    if(constructor.desc.equals("(Ljava/util/Collection;)V"))return value(c.stack(ctorAt,0),active);
                }
                throw bad("Unsupported native constructor "+allocation.desc);
            }
            if(ins instanceof MethodInsnNode call) {
                var types=Type.getArgumentTypes(call.desc);int count=types.length;
                if(call.owner.equals(owner.name)&&call.getOpcode()==INVOKESTATIC) {
                    String key="return:"+call.name+call.desc;if(!active.add(key))throw bad("Recursive native helper");
                    try {var nested=called(c,at,call);Object result=null;boolean found=false;
                        for(int i=0;i<nested.method.instructions.size();i++)if(nested.method.instructions.get(i).getOpcode()==ARETURN) {
                            Object next=value(nested.stack(i,0),active);if(found&&!Objects.equals(next,result))throw bad("Ambiguous helper return");result=next;found=true;
                        }
                        if(!found)throw bad("Native helper has no return");return result;
                    }finally{active.remove(key);}
                }
                if((call.owner.equals("java/util/List")&&call.name.equals("of"))||(call.owner.equals("java/util/Arrays")&&call.name.equals("asList"))) {
                    if(count==1&&types[0].getSort()==Type.ARRAY)return strings(value(c.stack(at,0),active));
                    var items=new ArrayList<Object>();for(int i=0;i<count;i++)items.add(value(c.stack(at,count-1-i),active));return List.copyOf(items);
                }
                if(count==1&&((call.owner.equals("java/util/Collections")&&Set.of("unmodifiableList","synchronizedList","checkedList").contains(call.name))||(call.owner.equals("java/util/List")&&call.name.equals("copyOf"))))return value(c.stack(at,0),active);
                if(count==2&&call.owner.equals("java/util/Collections")&&call.name.equals("checkedList"))return value(c.stack(at,1),active);
                if(call.owner.equals("java/util/Collections")&&call.name.equals("singletonList")&&count==1)return List.of(value(c.stack(at,0),active));
            }
            throw bad("Unsupported native identity producer opcode="+ins.getOpcode());
        }
        Context called(Context caller,int at,MethodInsnNode call)throws AnalyzerException {
            var cached=calls.computeIfAbsent(caller,unused->new HashMap<>());if(cached.containsKey(at))return cached.get(at);
            var args=new LinkedHashMap<Integer,Ref>();var types=Type.getArgumentTypes(call.desc);int slot=0;
            for(int i=0;i<types.length;i++){args.put(slot,caller.stack(at,types.length-1-i));slot+=types[i].getSize();}
            var result=context(method(call.name,call.desc),args);cached.put(at,result);return result;
        }
        List<String> enums()throws AnalyzerException {
            String desc="L"+owner.name+";";var fields=new HashSet<String>();
            for(var f:owner.fields)if((f.access&ACC_ENUM)!=0&&f.desc.equals(desc))fields.add(f.name);
            // Locate the actual values() backing field, independently of private method/field names.
            var backing=new HashSet<String>();
            for(var m:owner.methods)if(m.name.equals("values")&&m.desc.equals("()["+desc))for(var ins:m.instructions)
                if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(owner.name)&&f.desc.equals("["+desc))backing.add(f.name);
            if(backing.size()!=1)throw bad("Enum values backing field ambiguous");
            var names=strings(field(backing.iterator().next(),new HashSet<>()));
            if(names.size()!=fields.size()||!new HashSet<>(names).equals(fields))throw bad("Native enum array differs from declared constants");return names;
        }
        List<String> talents()throws AnalyzerException {
            sequenceFields.add("ALL");
            if(!strings(field("ALL",new HashSet<>())).isEmpty())throw bad("Native talent registry is not initially empty");
            var names=new ArrayList<String>();registrations(clinit,names,new HashSet<>());
            long declared=owner.fields.stream().filter(f->(f.access&ACC_STATIC)!=0&&f.desc.equals("L"+owner.name+";")).count();
            if(names.size()!=declared)throw bad("Native talent registration count differs from declarations");return names;
        }
        void registrations(Context c,List<String> names,Set<String> active)throws AnalyzerException {
            String key=c.method.name+c.method.desc;if(!active.add(key))throw bad("Recursive registration helper");
            try {for(int i=0;i<c.method.instructions.size();i++)if(c.method.instructions.get(i) instanceof MethodInsnNode call&&c.frames[i]!=null) {
                if(call.owner.equals(owner.name)&&call.getOpcode()==INVOKESTATIC){int before=names.size();registrations(called(c,i,call),names,active);if(names.size()!=before)unconditional(c,i,-1);}
                else if(call.name.equals("add")&&call.desc.equals("(Ljava/lang/Object;)Z")&&Set.of("java/util/List","java/util/ArrayList","java/util/Collection").contains(call.owner)) {
                    var receiver=c.stack(i,1).value();
                    if(receiver.insns.size()!=1||!(receiver.insns.iterator().next() instanceof FieldInsnNode f)||f.getOpcode()!=GETSTATIC||!f.owner.equals(owner.name)||!f.name.equals("ALL"))continue;
                    unconditional(c,i,-1);
                    Object item=value(c.stack(i,0),new HashSet<>());if(!(item instanceof TalentValue talent))throw bad("Native talent registration identity unavailable");names.add(talent.id());
                    allowedWrites.computeIfAbsent(c,unused->new HashSet<>()).add(call);
                }
            }}finally{active.remove(key);}
        }
        /** Backward extraction identifies a producer, not its final contents. Check
         * every reachable initializer helper as well: an alias, backing array or
         * post-assignment mutator must never silently turn into a stale baseline.
         * Calls with unknown effects are rejected only when the target sequence
         * escapes; unrelated metadata and tables remain independent. */
        void verifySequenceUses()throws AnalyzerException {verifySequenceUses(clinit,new HashSet<>());}
        void verifySequenceUses(Context c,Set<String> active)throws AnalyzerException {
            String key=c.method.name+c.method.desc;if(!active.add(key))throw bad("Recursive native sequence initializer");
            try {for(int i=0;i<c.method.instructions.size();i++) {
                if(c.frames[i]==null)continue;var ins=c.method.instructions.get(i);
                if(ins instanceof MethodInsnNode call) {
                    if(call.getOpcode()==INVOKESTATIC&&call.owner.equals(owner.name)) {verifySequenceUses(called(c,i,call),active);continue;}
                    int count=Type.getArgumentTypes(call.desc).length;boolean tracked=false;
                    for(int arg=0;arg<count+(call.getOpcode()==INVOKESTATIC?0:1);arg++)tracked|=sequenceAlias(c.stack(i,arg),new HashSet<>());
                    if(tracked&&!allowedWrites.getOrDefault(c,Set.of()).contains(ins)&&!safeSequenceCall(call))
                        throw bad("Unresolved native sequence mutation/escape: "+call.owner+"."+call.name+call.desc);
                }else if(ins instanceof InvokeDynamicInsnNode dynamic) {
                    for(int arg=0;arg<Type.getArgumentTypes(dynamic.desc).length;arg++)if(sequenceAlias(c.stack(i,arg),new HashSet<>()))throw bad("Native sequence escapes into dynamic call");
                }else if(ins.getOpcode()==AASTORE) {
                    if(sequenceAlias(c.stack(i,0),new HashSet<>()))throw bad("Native sequence escapes into array element");
                    if(sequenceAlias(c.stack(i,2),new HashSet<>())&&!allowedWrites.getOrDefault(c,Set.of()).contains(ins))throw bad("Unresolved native array mutation");
                }
                else if(ins.getOpcode()==PUTFIELD&&sequenceAlias(c.stack(i,0),new HashSet<>()))throw bad("Native sequence escapes into instance field");
                else if(ins instanceof FieldInsnNode f&&f.getOpcode()==PUTSTATIC&&sequenceAlias(c.stack(i,0),new HashSet<>())&&!f.owner.equals(owner.name))
                    throw bad("Native sequence escapes into external field");
            }}finally{active.remove(key);}
        }
        boolean safeSequenceCall(MethodInsnNode call) {
            // Pure sequence construction/copying is understood by resolve(). No
            // collection mutator or arbitrary consumer is assumed to be harmless.
            if(call.getOpcode()==INVOKESTATIC) {
                if(call.owner.equals("java/util/Arrays")&&call.name.equals("asList")&&call.desc.equals("([Ljava/lang/Object;)Ljava/util/List;"))return true;
                if(call.owner.equals("java/util/List")&&Set.of("of","copyOf").contains(call.name))return true;
                if(call.owner.equals("java/util/Collections")&&Set.of("unmodifiableList","synchronizedList","checkedList","singletonList").contains(call.name))return true;
            }
            return call.getOpcode()==INVOKESPECIAL&&call.name.equals("<init>")&&Set.of("java/util/ArrayList","java/util/LinkedList","java/util/Vector").contains(call.owner)&&Set.of("()V","(Ljava/util/Collection;)V").contains(call.desc);
        }
        boolean sequenceAlias(Ref ref,Set<Ref> seen)throws AnalyzerException {
            if(ref.value()==null||!seen.add(ref))return false;
            Context c=ref.context();
            for(var ins:ref.value().insns) {
                if(sequenceSources.getOrDefault(c,Set.of()).contains(ins))return true;
                int at=c.method.instructions.indexOf(ins);
                if(ins instanceof VarInsnNode variable&&at<0) {var bound=c.arguments.get(variable.var);if(bound!=null&&sequenceAlias(bound,seen))return true;}
                else if(ins.getOpcode()==CHECKCAST&&sequenceAlias(c.stack(at,0),seen))return true;
                else if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(owner.name)) {
                    if(sequenceFields.contains(f.name))return true;
                    var assignments=new ArrayList<Ref>();assignments(clinit,f.name,assignments,new HashSet<>());
                    for(var assignment:assignments)if(sequenceAlias(assignment,seen)){sequenceFields.add(f.name);return true;}
                }else if(ins instanceof MethodInsnNode call&&call.owner.equals(owner.name)&&call.getOpcode()==INVOKESTATIC) {
                    String key=call.name+call.desc;if(!aliasHelpers.add(key))throw bad("Recursive native sequence alias helper");
                    try {var nested=called(c,at,call);
                        for(int i=0;i<nested.method.instructions.size();i++)if(nested.method.instructions.get(i).getOpcode()==ARETURN&&sequenceAlias(nested.stack(i,0),seen))return true;
                    }finally{aliasHelpers.remove(key);}
                }else if(ins instanceof MethodInsnNode call&&safeSequenceCall(call)) {
                    // A later wrapper/view can retain the original backing list
                    // even when it was not part of the extracted field expression.
                    for(int arg=0;arg<Type.getArgumentTypes(call.desc).length;arg++)if(sequenceAlias(c.stack(at,arg),seen))return true;
                }
            }
            return false;
        }
        /** Registration/array writes must occur once on every normal path to the
         * consumer. Metadata-only branches are allowed; conditional identity or
         * registration order is never guessed. Exception handlers around writes
         * and cycles through the write are deliberately unsupported. */
        void unconditional(Context c,int at,int consumer) {
            for(var handler:c.method.tryCatchBlocks)if(c.method.instructions.indexOf(handler.start)<=at&&at<c.method.instructions.indexOf(handler.end))throw bad("Native registration inside exception handler scope");
            var pending=new ArrayDeque<Integer>();var visited=new HashSet<Integer>();pending.add(0);
            while(!pending.isEmpty()) {
                int index=pending.removeFirst();if(index<0||index>=c.method.instructions.size()||index==at||!visited.add(index))continue;
                var ins=c.method.instructions.get(index);int opcode=ins.getOpcode();
                if(index==consumer||(consumer<0&&opcode>=IRETURN&&opcode<=RETURN))throw bad("Conditional native registration/write");
                pending.addAll(successors(c,index));
            }
            pending.addAll(successors(c,at));visited.clear();
            while(!pending.isEmpty()) {
                int index=pending.removeFirst();if(index<0||index>=c.method.instructions.size()||!visited.add(index))continue;
                if(index==at)throw bad("Loop repeats native registration/write");if(index==consumer)continue;pending.addAll(successors(c,index));
            }
        }
        List<Integer> successors(Context c,int index) {
            var ins=c.method.instructions.get(index);int op=ins.getOpcode();
            if((op>=IRETURN&&op<=RETURN)||op==ATHROW)return List.of();
            if(ins instanceof JumpInsnNode jump)return op==GOTO?List.of(c.method.instructions.indexOf(jump.label)):List.of(index+1,c.method.instructions.indexOf(jump.label));
            if(ins instanceof TableSwitchInsnNode branch){var result=new ArrayList<Integer>();result.add(c.method.instructions.indexOf(branch.dflt));for(var label:branch.labels)result.add(c.method.instructions.indexOf(label));return result;}
            if(ins instanceof LookupSwitchInsnNode branch){var result=new ArrayList<Integer>();result.add(c.method.instructions.indexOf(branch.dflt));for(var label:branch.labels)result.add(c.method.instructions.indexOf(label));return result;}
            return List.of(index+1);
        }
    }
}
