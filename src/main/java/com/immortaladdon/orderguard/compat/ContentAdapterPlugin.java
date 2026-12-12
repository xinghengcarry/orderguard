package com.immortaladdon.orderguard.compat;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.immortaladdon.orderguard.content.ContentCategory;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.mixin.extensibility.*;
import org.spongepowered.asm.service.MixinService;

/** Selects optional adapters as a whole, before Shadow resolution. Missing optional classes are
 * ordinary absence; installed but incompatible classes are exposed as unsupported capabilities. */
public final class ContentAdapterPlugin implements IMixinConfigPlugin, Opcodes {
    private static final String PREFIX="com.immortaladdon.orderguard.mixin.";
    private static final String INJECT="Lorg/spongepowered/asm/mixin/injection/";
    private static final org.apache.logging.log4j.Logger LOG=org.apache.logging.log4j.LogManager.getLogger("OrderGuard/ContentAdapter");
    private static final Map<String,String> UNSUPPORTED=new ConcurrentHashMap<>();
    private static final Map<String,String> AFFECTED=new ConcurrentHashMap<>();
    private static final Map<String,Integer> AFFECTED_MASKS=new ConcurrentHashMap<>();
    private static final Set<String> GUARDED_CALLBACKS=ConcurrentHashMap.newKeySet();
    private static final Set<String> VERIFIED_CALLBACKS=ConcurrentHashMap.newKeySet();
    private static final Set<String> DISPATCH_CALLBACKS=ConcurrentHashMap.newKeySet();
    public static Map<String,String> unsupportedAdapters(){return Collections.unmodifiableMap(new TreeMap<>(UNSUPPORTED));}
    public static Map<String,String> unsupportedProfessions() {
        var result=new TreeMap<String,String>();
        UNSUPPORTED.forEach((key,reason)->{for(String profession:AFFECTED.getOrDefault(key,"*").split(","))result.merge(profession,key+": "+reason,(a,b)->a+"; "+b);});
        return Collections.unmodifiableMap(result);
    }
    public static Optional<String> disabledReason(String profession) {
        return disabledReason(profession,ContentCategory.ALL.mask);
    }
    public static Optional<String> disabledReason(String profession,int disabledMask) {
        return UNSUPPORTED.entrySet().stream().filter(e->{String affected=AFFECTED.getOrDefault(e.getKey(),"*");
            int mask=AFFECTED_MASKS.getOrDefault(e.getKey(),ContentCategory.ALL.mask);
            return (mask&disabledMask)!=0&&(affected.equals("*")||Arrays.asList(affected.split(",")).contains(profession));})
            .sorted(Map.Entry.comparingByKey()).map(e->e.getKey()+": "+e.getValue()).findFirst();
    }
    public void onLoad(String pkg) {
        // Inspect all optional target groups before the management service reads persisted state;
        // deferring until first class use could otherwise advertise an unchecked disabled category.
        try(var input=getClass().getResourceAsStream("/orderguard.mixins.json")) {
            if(input==null)throw new IllegalStateException("Missing adapter declaration");
            var config=com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            for(var item:config.getAsJsonArray("mixins")) {
                String mixin=pkg+"."+item.getAsString();ClassNode adapter=raw(mixin);
                if(annotation(adapter.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;")==null
                        &&annotation(adapter.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;")==null)continue;
                AnnotationNode declaration=annotation(adapter.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
                if(declaration==null)declaration=annotation(adapter.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
                Object targets=value(declaration,"targets");
                if(targets instanceof List<?> list)for(Object target:list)shouldApplyMixin(target.toString(),mixin);
            }
        }catch(Exception failure) {
            unavailable("unresolved.optional.targets",pkg,"Capability discovery failed: "+failure);
        }
    }
    public String getRefMapperConfig(){return null;}
    public void acceptTargets(Set<String> mine,Set<String> others){}
    public List<String> getMixins(){return null;}
    public void preApply(String target,ClassNode node,String mixin,IMixinInfo info){}
    public boolean shouldApplyMixin(String target,String mixin) {
        try {
            ClassNode adapter=raw(mixin);
            if(annotation(adapter.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;")==null
                    &&annotation(adapter.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;")==null)return true;
            ClassNode actual;
            try{actual=raw(target);}catch(ClassNotFoundException absent){return false;}
            String failure=unsupported(actual,adapter);
            if(failure==null) {
                if(adapter.name.endsWith("/FrameworkCallbackMixin")&&verifiedCallbackDispatch(actual))DISPATCH_CALLBACKS.add(actual.name);
                return true;
            }
            // A concrete callback cannot be replaced with a Proxy. Keep a verified RETURN
            // guard nevertheless, so persisted disabled state is checked on every dispatch.
            if(adapter.name.endsWith("/FrameworkCallbackMixin")&&callbackReturnFailure(actual)!=null
                    &&callbackBoundary(actual)&&unsupported(actual,adapter,false)==null) {
                if(verifiedCallbackDispatch(actual)) {
                    GUARDED_CALLBACKS.add(actual.name);VERIFIED_CALLBACKS.add(actual.name);return true;
                }
                unavailable(target,mixin,failure);
                GUARDED_CALLBACKS.add(actual.name);return true;
            }
            unavailable(target,mixin,failure);
            return false;
        } catch(Exception failure) {
            // Optional compatibility failures must not abort unrelated core sorting.
            unavailable(target,mixin,"Unable to inspect adapter: "+failure);return false;
        }
    }
    private static ClassNode raw(String name)throws Exception {
        // Use the provider's supported inspection path. ModLauncher rejects
        // runTransformers=false; its default path returns a ClassNode without
        // defining or initializing the inspected class.
        return MixinService.getService().getBytecodeProvider().getClassNode(name);
    }
    private static void unavailable(String target,String mixin,String reason) {
        String key=target+" <- "+mixin.substring(mixin.lastIndexOf('.')+1);
        AFFECTED.put(key,affected(target));AFFECTED_MASKS.put(key,maskFor(mixin));UNSUPPORTED.put(key,reason);
        LOG.error("[OG-CONTENT-CAPABILITY] UNSUPPORTED {}: {}; managed changes for {} must report unavailable",key,reason,affected(target));
    }
    private static String affected(String target) {
        if(target.contains(".inventor."))return "INVENTOR";
        if(target.contains(".plague."))return "PLAGUE";
        if(target.contains(".redeemer."))return "REDEEMER";
        if(target.contains(".duelist."))return "DUELIST";
        if(target.contains(".fanren."))return "FANREN_CULTIVATOR";
        if(target.contains(".machina."))return target.contains("Pioneer")||target.contains("MachineLearning")?"MECHANICAL_PIONEER":"SENIOR_ENGINEER";
        if(target.contains(".radiantcultivator."))return "RADIANT_CULTIVATOR,RADIANT";
        if(target.contains(".taiji."))return "TAIJI";
        if(target.contains(".leiyu.")||target.contains(".thunderwalker."))return "THUNDERWALKER,LEIYU";
        return "*";
    }
    private static int maskFor(String mixin) {
        return switch(mixin.substring(mixin.lastIndexOf('.')+1)) {
            case "DuelistEventsMixin","FanrenSkillMixin","PioneerDeathMixin","PlagueSkillMixin","RedeemerEventsMixin" -> ContentCategory.EVENT.mask;
            case "PlagueWandMixin","PlagueRewardMixin" -> ContentCategory.WEAPON.mask;
            case "MachinaTeamTalentMixin" -> ContentCategory.TALENT.mask|ContentCategory.EVENT.mask;
            case "PioneerPoolMixin","PlagueActionMixin","PlagueCardMixin","PlagueProgramMixin","PlagueStarterMixin" -> ContentCategory.EVENT.mask|ContentCategory.WEAPON.mask;
            default -> ContentCategory.ALL.mask;
        };
    }
    /** Pure inspection used by the production selector and isolated variant checks. Null is supported. */
    public static String unsupported(ClassNode target,ClassNode adapter) {
        return unsupported(target,adapter,true);
    }
    private static String unsupported(ClassNode target,ClassNode adapter,boolean callbackContract) {
        if(adapter.name.endsWith("/FrameworkDispatcherMixin")) {
            try { dispatchBoundaries(target,false); }
            catch(RuntimeException unsupported) { return unsupported.getMessage(); }
        }
        if(callbackContract&&adapter.name.endsWith("/FrameworkCallbackMixin")) {
            String failure=callbackReturnFailure(target);if(failure!=null)return failure;
        }
        for(var field:adapter.fields)if(annotation(field.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")!=null
                ||annotation(field.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")!=null) {
            if(target.fields.stream().noneMatch(f->f.name.equals(field.name)&&f.desc.equals(field.desc)
                    &&((f.access&ACC_STATIC)==(field.access&ACC_STATIC))))return "Missing Shadow field "+field.name+":"+field.desc;
        }
        for(var handler:adapter.methods) {
            if(annotation(handler.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")!=null
                    ||annotation(handler.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")!=null) {
                if(target.methods.stream().noneMatch(m->m.name.equals(handler.name)&&m.desc.equals(handler.desc)
                        &&((m.access&ACC_STATIC)==(handler.access&ACC_STATIC))))return "Missing Shadow method "+handler.name+handler.desc;
            }
            for(String type:List.of("Inject","Redirect","ModifyArg","ModifyArgs","ModifyVariable","ModifyConstant")) {
                AnnotationNode inject=annotation(handler.visibleAnnotations,INJECT+type+";");
                if(inject==null)inject=annotation(handler.invisibleAnnotations,INJECT+type+";");if(inject==null)continue;
                Object selectors=value(inject,"method");
                if(!(selectors instanceof List<?> methods))return "Missing method selectors for "+handler.name;
                List<MethodNode> matched=target.methods.stream().filter(m->methods.stream().anyMatch(s->s.equals(m.name)||s.equals(m.name+m.desc))).toList();
                if(matched.isEmpty())return "No callable entry for "+handler.name+" "+methods;
                boolean compatible=false;
                for(var method:matched) {
                    if((method.access&ACC_STATIC)!=(handler.access&ACC_STATIC))return "Static mismatch for "+method.name;
                    if(type.equals("Inject")&&!callbackCompatible(method,handler))return "Changed parameters for "+method.name+method.desc;
                    Object at=value(inject,"at");
                    for(var boundary:annotations(at)) {
                        if("INVOKE".equals(value(boundary,"value"))) {
                            String call=Objects.toString(value(boundary,"target"),"");
                            if(java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false).noneMatch(i->i instanceof MethodInsnNode c&&("L"+c.owner+";"+c.name+c.desc).equals(call)))continue;
                        }
                        compatible=true;
                    }
                }
                if(!compatible)return "No verified value boundary for "+handler.name;
            }
        }
        return null;
    }
    private static boolean callbackBoundary(ClassNode target) {
        var accessors=target.methods.stream().filter(m->m.name.equals("listener")).toList();
        return accessors.size()==1&&Type.getArgumentTypes(accessors.get(0).desc).length==0
                &&Type.getReturnType(accessors.get(0).desc).getSort()==Type.OBJECT
                &&(accessors.get(0).access&(ACC_ABSTRACT|ACC_NATIVE|ACC_STATIC))==0
                &&java.util.stream.StreamSupport.stream(accessors.get(0).instructions.spliterator(),false).anyMatch(i->i.getOpcode()==ARETURN);
    }
    private static String callbackReturnFailure(ClassNode target) {
        try {
            var accessors=target.methods.stream().filter(m->m.name.equals("listener")&&Type.getArgumentTypes(m.desc).length==0).toList();
            if(accessors.size()!=1)return "Missing/ambiguous callback accessor";
            Type result=Type.getReturnType(accessors.get(0).desc);
            if(result.getSort()!=Type.OBJECT)return "Callback accessor returns non-object "+result;
            if(!result.getInternalName().equals("java/lang/Object"))return (raw(result.getClassName()).access&ACC_INTERFACE)!=0?null:"Callback return type has no proxy interface: "+result;
            // Erased generic Hook<T>: validate every actual registration constructor's listener
            // argument comes directly from an interface-typed method parameter.
            String outer=target.name.contains("$")?target.name.substring(0,target.name.indexOf('$')):target.name;
            ClassNode registry=raw(outer);int registrations=0;
            for(MethodNode method:registry.methods) {
                boolean relevant=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals(target.name)&&c.name.equals("<init>"));
                if(!relevant)continue;
                var frames=new Analyzer<SourceValue>(new SourceInterpreter()).analyze(registry.name,method);
                for(int i=0;i<method.instructions.size();i++)if(method.instructions.get(i) instanceof MethodInsnNode call&&call.owner.equals(target.name)&&call.name.equals("<init>")) {
                    var frame=frames[i];if(frame==null)return "Unreachable callback registration";
                    SourceValue listener=frame.getStack(frame.getStackSize()-1);
                    if(listener.insns.size()!=1||!(listener.insns.iterator().next() instanceof VarInsnNode variable)||variable.getOpcode()!=ALOAD)return "Erased callback registration is not an interface parameter";
                    int local=(method.access&ACC_STATIC)!=0?0:1;Type found=null;
                    for(Type parameter:Type.getArgumentTypes(method.desc)){if(local==variable.var)found=parameter;local+=parameter.getSize();}
                    if(found==null||found.getSort()!=Type.OBJECT||(raw(found.getClassName()).access&ACC_INTERFACE)==0)return "Callback registration parameter has no verified interface";
                    registrations++;
                }
            }
            return registrations>0?null:"No verifiable registration for erased callback type";
        }catch(Exception failure){return "Unable to verify callback proxy contract: "+failure;}
    }
    private static boolean callbackCompatible(MethodNode actual,MethodNode handler) {
        Type[] expected=Type.getArgumentTypes(actual.desc),parameters=Type.getArgumentTypes(handler.desc);
        if(parameters.length!=1&&parameters.length!=expected.length+1)return false;
        int callback=parameters.length==1?0:expected.length;
        String result=Type.getReturnType(actual.desc).equals(Type.VOID_TYPE)?"CallbackInfo":"CallbackInfoReturnable";
        if(!parameters[callback].getDescriptor().equals("Lorg/spongepowered/asm/mixin/injection/callback/"+result+";"))return false;
        for(int i=0;i<callback;i++)if(!parameters[i].equals(expected[i])&&!parameters[i].getDescriptor().equals("Ljava/lang/Object;"))return false;
        return true;
    }
    /** A private final holder cannot expose a new public callback entry. Validate its actual
     * enclosing registry's complete set of accesses, including the concrete registration types.
     * Unknown/public holders, escaped lists and mismatching descriptors stay unsupported. */
    private static boolean verifiedCallbackDispatch(ClassNode holder) {
        try {
            if((holder.access&ACC_FINAL)==0||!holder.name.contains("$"))return false;
            String enclosing=holder.name.substring(0,holder.name.indexOf('$'));ClassNode registry=raw(enclosing);
            if(registry.innerClasses.stream().noneMatch(i->holder.name.equals(i.name)&&enclosing.equals(i.outerName)
                    &&(i.access&(ACC_PRIVATE|ACC_STATIC|ACC_FINAL))==(ACC_PRIVATE|ACC_STATIC|ACC_FINAL)))return false;
            if(holder.methods.stream().filter(m->m.name.equals("<init>")).anyMatch(m->(m.access&ACC_PRIVATE)==0))return false;
            if(holder.fields.stream().anyMatch(f->(f.access&(ACC_PRIVATE|ACC_FINAL))!=(ACC_PRIVATE|ACC_FINAL)))return false;
            dispatchBoundaries(registry,false);
            String descriptor=holder.methods.stream().filter(m->m.name.equals("listener")).findFirst().orElseThrow().desc;
            Set<String> fields=new HashSet<>();
            for(FieldNode field:registry.fields)if(field.signature!=null&&field.signature.contains("L"+holder.name)) {
                if((field.access&(ACC_PRIVATE|ACC_STATIC|ACC_FINAL))!=(ACC_PRIVATE|ACC_STATIC|ACC_FINAL))return false;
                fields.add(field.name);
            }
            if(fields.isEmpty())return false;
            Map<String,Set<String>> contracts=new HashMap<>();int accesses=0;
            for(MethodNode method:registry.methods) {
                boolean readsList=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false)
                    .anyMatch(i->i instanceof FieldInsnNode f&&f.owner.equals(enclosing)&&fields.contains(f.name));
                int returned=Type.getReturnType(method.desc).getSort();
                if(readsList&&(returned==Type.OBJECT||returned==Type.ARRAY))return false;
                for(AbstractInsnNode instruction:method.instructions)if(instruction instanceof MethodInsnNode call
                        &&call.owner.equals(holder.name)&&call.name.equals("listener")) {
                    if(!call.desc.equals(descriptor))return false;
                    String field=precedingList(method,call,enclosing,fields);if(field==null)return false;
                    MethodInsnNode callback=null;
                    for(AbstractInsnNode next=call.getNext();next!=null;next=next.getNext())
                        if(next instanceof MethodInsnNode c&&(c.getOpcode()==INVOKEINTERFACE||c.getOpcode()==INVOKEVIRTUAL)
                                &&(c.owner.startsWith("com/immortaldlc/core/DlcEvents$")||c.owner.equals("com/immortaldlc/api/DlcManaListener"))) {callback=c;break;}
                    if(callback==null)return false;
                    contracts.computeIfAbsent(field,key->new HashSet<>()).add(callback.owner);accesses++;
                    Type result=Type.getReturnType(descriptor);
                    if(!result.getInternalName().equals("java/lang/Object")&&!subtype(result.getInternalName(),callback.owner,new HashSet<>()))return false;
                }
            }
            if(accesses==0)return false;
            int registrations=0;
            for(MethodNode method:registry.methods) {
                boolean registers=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false)
                    .anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals(holder.name)&&c.name.equals("<init>"));
                if(!registers)continue;
                var frames=new Analyzer<SourceValue>(new SourceInterpreter()).analyze(registry.name,method);
                for(int index=0;index<method.instructions.size();index++)if(method.instructions.get(index) instanceof MethodInsnNode call
                        &&call.owner.equals(holder.name)&&call.name.equals("<init>")) {
                    String field=precedingList(method,call,enclosing,fields);
                    if(field==null||!contracts.containsKey(field))return false;
                    var frame=frames[index];if(frame==null)return false;
                    SourceValue listener=frame.getStack(frame.getStackSize()-1);
                    if(listener.insns.size()!=1||!(listener.insns.iterator().next() instanceof VarInsnNode v)||v.getOpcode()!=ALOAD)return false;
                    int local=(method.access&ACC_STATIC)!=0?0:1;Type parameter=null;
                    for(Type candidate:Type.getArgumentTypes(method.desc)){if(local==v.var)parameter=candidate;local+=candidate.getSize();}
                    if(parameter==null||parameter.getSort()!=Type.OBJECT)return false;
                    for(String contract:contracts.get(field))if(!subtype(parameter.getInternalName(),contract,new HashSet<>()))return false;
                    registrations++;
                }
            }
            return registrations>0;
        }catch(Exception|LinkageError unavailable){return false;}
    }
    private static String precedingList(MethodNode method,AbstractInsnNode operation,String owner,Set<String> fields) {
        for(AbstractInsnNode previous=operation.getPrevious();previous!=null;previous=previous.getPrevious())
            if(previous instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(owner)&&fields.contains(f.name))return f.name;
        return null;
    }
    private static boolean subtype(String type,String contract,Set<String> seen)throws Exception {
        if(type.equals(contract))return true;if(!seen.add(type))return false;ClassNode actual=raw(type);
        for(String implemented:actual.interfaces)if(subtype(implemented,contract,seen))return true;
        return actual.superName!=null&&!actual.superName.equals("java/lang/Object")&&subtype(actual.superName,contract,seen);
    }
    private static List<AnnotationNode> annotations(Object node) {
        if(node instanceof AnnotationNode a)return List.of(a);
        if(node instanceof List<?> list)return list.stream().filter(AnnotationNode.class::isInstance).map(AnnotationNode.class::cast).toList();
        return List.of();
    }
    private static AnnotationNode annotation(List<AnnotationNode> list,String desc) {
        if(list!=null)for(var a:list)if(a.desc.equals(desc))return a;return null;
    }
    private static Object value(AnnotationNode a,String key) {
        if(a.values!=null)for(int i=0;i<a.values.size();i+=2)if(a.values.get(i).equals(key))return a.values.get(i+1);return null;
    }
    public void postApply(String target,ClassNode node,String mixin,IMixinInfo info) {
        String name=mixin.substring(mixin.lastIndexOf('.')+1);
        if(name.equals("FrameworkDispatcherMixin")) {
            // Another Mixin may change the node after raw capability discovery. Validate
            // every boundary before mutating any of them; an optional shape fault is a
            // capability rejection, not a partial rewrite or an application-startup crash.
            try { dispatchBoundaries(node,false); }
            catch(RuntimeException|LinkageError unsupported) {
                unavailable(target,mixin,"Transformed dispatcher boundary changed: "+unsupported.getMessage());return;
            }
            dispatchBoundaries(node,true);
        }
        if(name.equals("FrameworkCallbackMixin")&&(GUARDED_CALLBACKS.contains(node.name)||DISPATCH_CALLBACKS.contains(node.name))) {
            int guarded=0;
            for(var method:node.methods)if(method.name.contains("orderguard$callback"))for(var insn:method.instructions)
                if(insn instanceof MethodInsnNode call&&call.owner.equals("com/immortaladdon/orderguard/content/ContentCallbacks")
                        &&call.name.equals("wrap")&&call.desc.equals("(Ljava/lang/Object;)Ljava/lang/Object;")){
                    call.name=VERIFIED_CALLBACKS.contains(node.name)?"guardVerified":DISPATCH_CALLBACKS.contains(node.name)?"wrapForDispatch":"guard";guarded++;
                }
            if(guarded!=1)throw new IllegalStateException("Missing concrete callback dispatch guard: "+node.name);
        }
        if(name.equals("EquipmentContentMixin"))pool(node,"randomEquipment","orderguard$equipment",true,"ModEquipmentItems");
        if(name.equals("WeaponContentMixin"))pool(node,"randomWeapon","orderguard$filter",true,"ModWeaponItems");
        if(name.equals("ExplorationContentMixin")) {
            pool(node,"weaponPool","orderguard$filter",false,"ModWeaponItems");
            pool(node,"armorPool","orderguard$filter",false,"ModEquipmentItems");
        }
    }
    /** Every guarded access must be caught within its own callback iteration. Only the dedicated
     * skip signal bypasses the original error logger; real callback exceptions keep its handler. */
    private static void dispatchBoundaries(ClassNode node,boolean apply) {
        int boundaries=0;
        for(MethodNode method:node.methods) {
            var calls=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false)
                .filter(i->i instanceof MethodInsnNode c&&c.name.equals("listener")
                    &&(c.owner.equals("com/immortaldlc/core/DlcEvents$Hook")||c.owner.equals("com/immortaldlc/core/ContentRegistry$ManaHook"))).toList();
            var patched=Collections.newSetFromMap(new IdentityHashMap<TryCatchBlockNode,Boolean>());
            for(var instruction:calls) {
                MethodInsnNode accessor=(MethodInsnNode)instruction;
                if(Type.getArgumentTypes(accessor.desc).length!=0||Type.getReturnType(accessor.desc).getSort()!=Type.OBJECT)
                    throw new IllegalStateException("Unsupported listener invocation "+node.name+"."+method.name);
                int index=method.instructions.indexOf(accessor);
                var catches=method.tryCatchBlocks.stream().filter(t->"java/lang/Throwable".equals(t.type)
                    &&method.instructions.indexOf(t.start)<=index&&index<method.instructions.indexOf(t.end)).toList();
                if(catches.size()!=1)throw new IllegalStateException("Listener lacks isolated Throwable boundary: "+node.name+"."+method.name);
                TryCatchBlockNode boundary=catches.get(0);
                AbstractInsnNode store=boundary.handler.getNext();while(store!=null&&store.getOpcode()<0)store=store.getNext();
                AbstractInsnNode exit=boundary.handler.getPrevious();while(exit!=null&&exit.getOpcode()<0)exit=exit.getPrevious();
                if(!(store instanceof VarInsnNode variable)||variable.getOpcode()!=ASTORE
                        ||!(exit instanceof JumpInsnNode continuation)||continuation.getOpcode()!=GOTO
                        ||method.instructions.indexOf(continuation.label)<=method.instructions.indexOf(boundary.handler))
                    throw new IllegalStateException("Unsupported callback catch continuation: "+node.name+"."+method.name);
                MethodInsnNode invoke=null;
                for(AbstractInsnNode next=accessor.getNext();next!=null&&next!=boundary.end;next=next.getNext())
                    if(next instanceof MethodInsnNode candidate&&(candidate.getOpcode()==INVOKEINTERFACE||candidate.getOpcode()==INVOKEVIRTUAL)
                            &&(candidate.owner.startsWith("com/immortaldlc/core/DlcEvents$")||candidate.owner.equals("com/immortaldlc/api/DlcManaListener"))){invoke=candidate;break;}
                if(invoke==null)throw new IllegalStateException("No verified callback operation: "+node.name+"."+method.name);
                boundaries++;
                if(apply) {
                    InsnList guard=new InsnList();guard.add(new InsnNode(DUP));guard.add(new LdcInsnNode(invoke.name));
                    guard.add(new MethodInsnNode(INVOKESTATIC,"com/immortaladdon/orderguard/content/ContentCallbacks","dispatchGuard","(Ljava/lang/Object;Ljava/lang/String;)V",false));
                    method.instructions.insert(accessor,guard);
                    if(patched.add(boundary)) {
                        InsnList skip=new InsnList();skip.add(new VarInsnNode(ALOAD,variable.var));
                        skip.add(new TypeInsnNode(INSTANCEOF,"com/immortaladdon/orderguard/content/ContentCallbacks$SkippedDispatch"));
                        skip.add(new JumpInsnNode(IFNE,continuation.label));method.instructions.insert(store,skip);
                    }
                    method.maxStack+=2;
                }
            }
        }
        if(boundaries==0)throw new IllegalStateException("No callback dispatch boundaries: "+node.name);
    }
    /** The generated List is still on the stack: filter it before any STORE or downstream callback.
     * Core RNG/rarity logic remains in place. Only a pool emptied by management returns EMPTY. */
    private static FrameNode poolFrame(ClassNode owner,MethodNode method,AbstractInsnNode boundary) {
        try {
            // Preserve actual argument/local reference types. BasicInterpreter normally erases them
            // to Object, which is insufficient for a new JVM stack-map branch target.
            var analyzer=new Analyzer<BasicValue>(new BasicInterpreter(ASM9) {
                @Override public BasicValue newValue(Type type) {
                    if(type!=null&&(type.getSort()==Type.OBJECT||type.getSort()==Type.ARRAY))return new BasicValue(type);
                    return super.newValue(type);
                }
            });
            var current=analyzer.analyze(owner.name,method)[method.instructions.indexOf(boundary)];
            var locals=new ArrayList<Object>();
            for(int i=0;i<current.getLocals();i++) {
                BasicValue value=current.getLocal(i);Type type=value.getType();
                if(type==null)locals.add(TOP);
                else switch(type.getSort()) {
                    case Type.FLOAT -> locals.add(FLOAT);
                    case Type.LONG -> {locals.add(LONG);i++;}
                    case Type.DOUBLE -> {locals.add(DOUBLE);i++;}
                    case Type.OBJECT,Type.ARRAY -> locals.add(type.getInternalName());
                    default -> locals.add(INTEGER);
                }
            }
            while(!locals.isEmpty()&&locals.get(locals.size()-1).equals(TOP))locals.remove(locals.size()-1);
            return new FrameNode(F_NEW,locals.size(),locals.toArray(),1,new Object[]{"java/util/List"});
        }catch(AnalyzerException failure){throw new IllegalStateException("Unable to verify pool return boundary "+owner.name+"."+method.name,failure);}
    }
    private static void pool(ClassNode node,String methodName,String helper,boolean combat,String registry) {
        var methods=node.methods.stream().filter(m->m.name.equals(methodName)
                &&m.instructions!=null&&java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false)
                .anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("com/tearhpi/immortal/item/"+registry)&&c.name.equals("registrationEntries"))).toList();
        if(methods.size()!=1)throw new IllegalStateException("Unsupported core content pool entry: "+node.name+"."+methodName);
        MethodNode method=methods.get(0);
        // Mixin can supply compressed frames. Mixing a new F_NEW frame with those changes
        // their relative-local interpretation and produces an invalid StackMapTable even
        // when ASM's data-flow analyzer accepts the instruction graph. Expand the original
        // frames before introducing the branch; retain every existing frame and method body.
        var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(writer);
        var expanded=new ClassNode();new ClassReader(writer.toByteArray()).accept(expanded,ClassReader.EXPAND_FRAMES);
        String descriptor=method.desc;
        MethodNode normalized=expanded.methods.stream().filter(m->m.name.equals(methodName)&&m.desc.equals(descriptor)).findFirst().orElseThrow();
        node.methods.set(node.methods.indexOf(method),normalized);method=normalized;
        MethodNode filter=node.methods.stream().filter(m->m.name.equals(helper)&&m.desc.equals("(Ljava/util/List;)Ljava/util/List;")).findFirst().orElseThrow();
        var boundaries=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false)
                .filter(i->i instanceof MethodInsnNode c&&c.owner.equals("java/util/stream/Stream")&&c.name.equals("toList")&&c.desc.equals("()Ljava/util/List;")).toList();
        if(boundaries.size()!=1)throw new IllegalStateException("Ambiguous core pool value boundary: "+node.name+"."+methodName+" count="+boundaries.size());
        InsnList code=new InsnList();
        code.add(new MethodInsnNode(INVOKESTATIC,node.name,filter.name,filter.desc,false));
        if(combat) {
            LabelNode keep=new LabelNode();FrameNode frame=poolFrame(node,method,boundaries.get(0));code.add(new InsnNode(DUP));
            code.add(new MethodInsnNode(INVOKESTATIC,"com/immortaladdon/orderguard/content/ContentPools","removedAll","(Ljava/util/List;)Z",false));
            code.add(new JumpInsnNode(IFEQ,keep));code.add(new InsnNode(POP));
            code.add(new FieldInsnNode(GETSTATIC,"net/minecraft/world/item/ItemStack","f_41583_","Lnet/minecraft/world/item/ItemStack;"));
            code.add(new InsnNode(ARETURN));code.add(keep);code.add(frame);
        }
        method.instructions.insert(boundaries.get(0),code);method.maxStack=Math.max(method.maxStack,2);
    }
}
