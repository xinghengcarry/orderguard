import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;

/** 核对安装 JAR 的实际目标签名、静态属性和注入参数；不宣称执行了 Mixin 变换。 */
public final class CoreMixinTargetCheck {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Map<String,ClassNode> targets = new HashMap<>();
        Map<String,String> owners = Map.of();
        Set<String> loaded = Set.of();
        int skipped = 0;
        for (Path jar : List.of(Path.of(args[0]))) {
            try(JarFile archive=new JarFile(jar.toFile())) {
                for(var entries=archive.entries();entries.hasMoreElements();) {
                    var entry=entries.nextElement(); String name=entry.getName();
                    if(name.endsWith(".class") && (name.startsWith("com/tearhpi/immortal/") || name.startsWith("com/immortaladdon/") || name.startsWith("com/immortaldlc/") || name.startsWith("com/mydlc/") || name.startsWith("cn/blockforge/generated/radiantcultivator/"))) {
                        ClassNode cls=new ClassNode(); new ClassReader(archive.getInputStream(entry)).accept(cls,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES); targets.put(cls.name,cls);
                    }
                }
            }
        }
        Path root=Path.of(args[1]);
        int explorationPriority = 0;
        for(Path file:Files.list(root).filter(path->path.toString().endsWith(".class")).toList()) {
            ClassNode mixin=new ClassNode(); new ClassReader(Files.readAllBytes(file)).accept(mixin,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            AnnotationNode declaration=annotation(mixin.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(declaration==null)declaration=annotation(mixin.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(mixin.name.endsWith("/ExplorationContentMixin")) explorationPriority = priority(declaration);
            @SuppressWarnings("unchecked") List<String> names=(List<String>)value(declaration,"targets");
            for(String name:names) {
                if (!name.startsWith("com.tearhpi.")) continue;
                ClassNode target=targets.get(name.replace('.','/'));
                if (target == null) {
                    String internal = name.replace('.', '/');
                    String owner = owners.entrySet().stream().filter(e -> internal.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst().orElse("");
                    if (internal.startsWith("com/tearhpi/") || owner.isEmpty() || loaded.contains(owner))
                        throw new AssertionError("installed target absent: " + name + " owner=" + owner);
                    skipped++;
                    continue;
                }
                for(MethodNode handler:mixin.methods) {
                    AnnotationNode inject=annotation(handler.visibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Inject;");
                    if(inject==null)inject=annotation(handler.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Inject;");
                    if(inject==null)continue;
                    @SuppressWarnings("unchecked") List<String> selectors=(List<String>)value(inject,"method");
                    List<MethodNode> matched=target.methods.stream().filter(method->selectors.stream().anyMatch(selector->selector.equals(method.name)||selector.equals(method.name+method.desc))).toList();
                    if(matched.isEmpty())throw new AssertionError("target method absent: "+name+" "+selectors);
                    for(MethodNode method:matched) {
                        Type[] params=Type.getArgumentTypes(method.desc), actual=Type.getArgumentTypes(handler.desc);
                        boolean callbackOnly = actual.length == 1;
                        int callbackIndex = callbackOnly ? 0 : params.length;
                        boolean captures = actual.length > params.length + 1 && inject.values.contains("locals");
                        if(!callbackOnly && params.length+1!=actual.length && !captures)throw new AssertionError("handler arity: "+name+" "+handler.name);
                        String callback = Type.getReturnType(method.desc).equals(Type.VOID_TYPE) ? "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;" : "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
                        if(!actual[callbackIndex].getDescriptor().equals(callback))throw new AssertionError("callback return type: "+name+" "+method.name);
                        if((method.access&Opcodes.ACC_STATIC)!=(handler.access&Opcodes.ACC_STATIC))throw new AssertionError("static mismatch: "+name);
                        if(!callbackOnly)for(int i=0;i<params.length;i++) if(!params[i].equals(actual[i]) && !actual[i].getDescriptor().equals("Ljava/lang/Object;"))throw new AssertionError("handler argument: "+name+" "+i);
                        checks++; System.out.println("PASS " + name + " " + handler.name);
                    }
                }
                for(MethodNode handler:mixin.methods) {
                    AnnotationNode modify=annotation(handler.visibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/ModifyVariable;");
                    if(modify==null)modify=annotation(handler.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/ModifyVariable;");
                    if(modify==null)continue;
                    @SuppressWarnings("unchecked") List<String> selectors=(List<String>)value(modify,"method");
                    List<MethodNode> matched=target.methods.stream().filter(method->selectors.contains(method.name)||selectors.contains(method.name+method.desc)).toList();
                    if(matched.isEmpty() || !handler.desc.equals("(Ljava/util/List;)Ljava/util/List;"))throw new AssertionError("pool variable handler mismatch: "+handler.name);
                    if(!value((AnnotationNode)value(modify,"at"),"value").equals("STORE") || !value(modify,"ordinal").equals(0))throw new AssertionError("pool variable selector mismatch");
                    for(MethodNode method:matched) {
                        long stores=java.util.stream.StreamSupport.stream(method.instructions.spliterator(),false).filter(insn->insn.getOpcode()==Opcodes.ASTORE).count();
                        if(stores!=1)throw new AssertionError("pool STORE no longer unique: "+name+" "+method.name);
                        if((method.access&Opcodes.ACC_STATIC)!=(handler.access&Opcodes.ACC_STATIC))throw new AssertionError("pool static mismatch");
                        checks++; System.out.println("PASS " + name + " " + handler.name);
                    }
                }
                for(MethodNode handler:mixin.methods) {
                    AnnotationNode redirect=annotation(handler.visibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Redirect;");
                    if(redirect==null)redirect=annotation(handler.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Redirect;");
                    if(redirect==null)continue;
                    @SuppressWarnings("unchecked") List<String> selectors=(List<String>)value(redirect,"method");
                    AnnotationNode at=(AnnotationNode)value(redirect,"at");
                    String selector=(String)value(at,"target");
                    int close=selector.indexOf(';'), descAt=selector.indexOf('(');
                    String owner=selector.substring(1,close), callName=selector.substring(close+1,descAt), desc=selector.substring(descAt);
                    boolean found=false;
                    for(MethodNode method:target.methods)if(selectors.contains(method.name)||selectors.contains(method.name+method.desc)) {
                        for(AbstractInsnNode instruction:method.instructions)if(instruction instanceof MethodInsnNode call && call.owner.equals(owner)&&call.name.equals(callName)&&call.desc.equals(desc)) {
                            if(call.getOpcode()!=Opcodes.INVOKESTATIC || !handler.desc.equals(desc))throw new AssertionError("unsupported redirect signature: "+handler.name);
                            found=true;
                        }
                    }
                    if(!found)throw new AssertionError("redirect invocation absent: "+name+" "+selector);
                    checks++; System.out.println("PASS " + name + " " + handler.name);
                }
                for(FieldNode field:mixin.fields) {
                    if(annotation(field.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")==null && annotation(field.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")==null)continue;
                    if(target.fields.stream().noneMatch(actual->actual.name.equals(field.name)&&actual.desc.equals(field.desc)))throw new AssertionError("shadow field absent: "+name+" "+field.name);
                }
                for(MethodNode method:mixin.methods) {
                    if(annotation(method.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")==null && annotation(method.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Shadow;")==null)continue;
                    if(target.methods.stream().noneMatch(actual->actual.name.equals(method.name)&&actual.desc.equals(method.desc)))throw new AssertionError("shadow method absent: "+name+" "+method.name);
                }
            }
        }
        System.out.println("INSTALLED MIXIN TARGET PASS ("+checks+" signatures)");
        int competitors = 0;
        for(ClassNode cls : targets.values()) {
            if(!cls.name.endsWith("/DcrExplorationWeaponPoolMixin"))continue;
            AnnotationNode declaration=annotation(cls.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(declaration==null)declaration=annotation(cls.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(explorationPriority <= priority(declaration))throw new AssertionError("DCR can return before complete weapon filter: "+cls.name);
            competitors++;
        }
        if (skipped > 0) System.out.println("SKIP optional target signatures: " + skipped + " targets belong to uninstalled DLCs");
        System.out.println("INSTALLED MIXIN ORDER PASS ("+competitors+" competitors)");
    }
    private static AnnotationNode annotation(List<AnnotationNode> nodes,String descriptor) { if(nodes!=null)for(var node:nodes)if(node.desc.equals(descriptor))return node; return null; }
    private static int priority(AnnotationNode node) {
        if(node==null)throw new AssertionError("mixin declaration missing");
        if(node.values!=null)for(int i=0;i<node.values.size();i+=2)if(node.values.get(i).equals("priority"))return (Integer)node.values.get(i+1);
        return 1000;
    }
    private static Object value(AnnotationNode node,String key) { for(int i=0;i<node.values.size();i+=2)if(node.values.get(i).equals(key))return node.values.get(i+1);throw new IllegalArgumentException(key); }
}
