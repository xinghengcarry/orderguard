import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;

/** 核对安装 JAR 的实际目标签名、静态属性和注入参数；不宣称执行了 Mixin 变换。 */
public final class MixinTargetCheck {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Map<String,ClassNode> targets = new HashMap<>();
        Map<String,String> owners = TestFixtures.owners();
        Set<String> loaded = TestFixtures.installedIds();
        int skipped = 0;
        for (Path jar : TestFixtures.jars()) {
            try(JarFile archive=new JarFile(jar.toFile())) {
                for(var entries=archive.entries();entries.hasMoreElements();) {
                    var entry=entries.nextElement(); String name=entry.getName();
                    if(name.endsWith(".class") && (name.startsWith("com/tearhpi/immortal/") || name.startsWith("com/immortaladdon/") || name.startsWith("com/immortaldlc/") || name.startsWith("com/mydlc/") || name.startsWith("cn/blockforge/generated/radiantcultivator/"))) {
                        ClassNode cls=new ClassNode(); new ClassReader(archive.getInputStream(entry)).accept(cls,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES); targets.put(cls.name,cls);
                    }
                }
            }
        }
        Path root=Path.of("build/classes/java/main/com/immortaladdon/orderguard/mixin");
        int explorationPriority = 0;
        for(Path file:Files.list(root).filter(path->path.toString().endsWith(".class")).toList()) {
            ClassNode mixin=new ClassNode(); new ClassReader(Files.readAllBytes(file)).accept(mixin,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            AnnotationNode declaration=annotation(mixin.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(declaration==null)declaration=annotation(mixin.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(mixin.name.endsWith("/ExplorationContentMixin")) explorationPriority = priority(declaration);
            @SuppressWarnings("unchecked") List<String> names=(List<String>)value(declaration,"targets");
            for(String name:names) {
                ClassNode target=targets.get(name.replace('.','/'));
                if (target == null) {
                    String internal = name.replace('.', '/');
                    String owner = owners.entrySet().stream().filter(e -> internal.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst().orElse("");
                    boolean pseudo = annotation(mixin.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;") != null
                            || annotation(mixin.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Pseudo;") != null;
                    if (pseudo && !internal.startsWith("com/tearhpi/") && !owner.isEmpty()) {
                        System.out.println("SKIP optional @Pseudo target absent: " + name + " ownerInstalled=" + loaded.contains(owner));
                        skipped++;
                        continue;
                    }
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
                        checks++;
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
                        checks++;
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
                    checks++;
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
        verifyRedeemerPoolComposition();
        int competitors = 0;
        for(ClassNode cls : targets.values()) {
            if(!cls.name.endsWith("/DcrExplorationWeaponPoolMixin"))continue;
            AnnotationNode declaration=annotation(cls.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(declaration==null)declaration=annotation(cls.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
            if(explorationPriority <= priority(declaration))throw new AssertionError("DCR can return before complete weapon filter: "+cls.name);
            competitors++;
        }
        if (skipped > 0) System.out.println("SKIP optional target signatures: " + skipped + " absent @Pseudo targets; see ownerInstalled details above");
        System.out.println("INSTALLED MIXIN ORDER PASS ("+competitors+" competitors)");
    }
    private static void verifyRedeemerPoolComposition() throws Exception {
        Path redeemer=TestFixtures.containing("com/immortaladdon/redeemer/mixin/TalentRollerMixin.class");
        if(redeemer==null) {
            if (TestFixtures.installedIds().contains("redeemer"))
                throw new AssertionError("Installed Redeemer no longer provides TalentRollerMixin");
            System.out.println("SKIP optional Redeemer pool composition: DLC is not installed");
            return;
        }
        ClassNode redeemerMixin;
        try(JarFile jar=new JarFile(redeemer.toFile());var input=jar.getInputStream(jar.getJarEntry("com/immortaladdon/redeemer/mixin/TalentRollerMixin.class"))) {
            redeemerMixin=new ClassNode();new ClassReader(input).accept(redeemerMixin,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        AnnotationNode declaration=annotation(redeemerMixin.visibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
        if(declaration==null)declaration=annotation(redeemerMixin.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;");
        @SuppressWarnings("unchecked") List<Type> targets=(List<Type>)value(declaration,"value");
        if(targets.stream().noneMatch(type->type.getClassName().equals("com.tearhpi.immortal.profession.TalentRoller")))
            throw new AssertionError("Redeemer pool mixin no longer targets core TalentRoller");
        boolean postProcess=redeemerMixin.methods.stream().anyMatch(method->{
            AnnotationNode inject=annotation(method.visibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Inject;");
            if(inject==null)inject=annotation(method.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Inject;");
            if(inject==null)return false;
            @SuppressWarnings("unchecked") List<String> selectors=(List<String>)value(inject,"method");
            AnnotationNode at=firstAnnotation(value(inject,"at"));
            return selectors.contains("available")&&Boolean.TRUE.equals(value(inject,"cancellable"))
                    && "RETURN".equals(value(at,"value"));
        });
        if(!postProcess)throw new AssertionError("Redeemer available RETURN post-processing changed");
        ClassNode gateMixin=new ClassNode();
        Path gateClass=Path.of("build/classes/java/main/com/immortaladdon/orderguard/mixin/TalentContentMixin.class");
        new ClassReader(Files.readAllBytes(gateClass)).accept(gateMixin,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        boolean redirectsBasePool=gateMixin.methods.stream().anyMatch(method->{
            AnnotationNode redirect=annotation(method.visibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Redirect;");
            if(redirect==null)redirect=annotation(method.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/injection/Redirect;");
            if(redirect==null)return false;
            AnnotationNode at=firstAnnotation(value(redirect,"at"));
            @SuppressWarnings("unchecked") List<String> selectors=(List<String>)value(redirect,"method");
            return selectors.contains("available")
                    && "INVOKE".equals(value(at,"value"))
                    && "Lcom/tearhpi/immortal/profession/Talent;all()Ljava/util/List;".equals(value(at,"target"));
        });
        if(!redirectsBasePool)throw new AssertionError("OrderGuard must filter Talent.all before Redeemer RETURN post-processing");
        System.out.println("INSTALLED REDEEMER POOL COMPOSITION PASS (pre-pool gate + 1.9.22 post-process)");
    }
    private static AnnotationNode annotation(List<AnnotationNode> nodes,String descriptor) { if(nodes!=null)for(var node:nodes)if(node.desc.equals(descriptor))return node; return null; }
    private static int priority(AnnotationNode node) {
        if(node==null)throw new AssertionError("mixin declaration missing");
        if(node.values!=null)for(int i=0;i<node.values.size();i+=2)if(node.values.get(i).equals("priority"))return (Integer)node.values.get(i+1);
        return 1000;
    }
    private static AnnotationNode firstAnnotation(Object value) {
        if(value instanceof AnnotationNode annotation)return annotation;
        if(value instanceof List<?> list)for(Object element:list)if(element instanceof AnnotationNode annotation)return annotation;
        throw new AssertionError("nested annotation missing");
    }
    private static Object value(AnnotationNode node,String key) { for(int i=0;i<node.values.size();i+=2)if(node.values.get(i).equals(key))return node.values.get(i+1);throw new IllegalArgumentException(key); }
}
