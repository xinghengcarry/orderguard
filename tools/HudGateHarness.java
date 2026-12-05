import com.google.gson.*;
import com.immortaladdon.orderguard.debuff.HudBytecodeContract;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Frozen-baseline generator and mutation tests against actual core bytecode. */
public final class HudGateHarness implements Opcodes {
    static int checks;
    static final String MOB=HudBytecodeContract.CLASSES.get(0);
    static byte[] bytes(ZipFile jar,String name)throws Exception {
        try(var in=jar.getInputStream(Objects.requireNonNull(jar.getEntry(name),name))){return in.readAllBytes();}
    }
    static ClassNode read(byte[] bytes) {var n=new ClassNode();new ClassReader(bytes).accept(n,0);return n;}
    static byte[] write(ClassNode n){var w=new ClassWriter(0);n.accept(w);return w.toByteArray();}
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static Map<String,String> contract(JsonObject base,String entry) {
        var result=new TreeMap<String,String>();base.getAsJsonObject(entry).entrySet().forEach(e->result.put(e.getKey(),e.getValue().getAsString()));return result;
    }
    static void compare(JsonObject base,String entry,byte[] bytes,boolean accept,String message) {
        var changes=HudBytecodeContract.differences(contract(base,entry),HudBytecodeContract.fingerprint(entry,bytes));
        check(changes.isEmpty()==accept,message+" "+changes);
        System.out.println((accept?"ACCEPT ":"REJECT ")+message+" "+changes);
    }
    public static void main(String[] args)throws Exception {
        if(args[0].equals("probe")) {
            new com.immortaladdon.orderguard.debuff.HudAdapterPlugin().onLoad("com.immortaladdon.orderguard.mixin.hud");
            System.out.println("HUD_GATE_PLUGIN_PASS");return;
        }
        try(var jar=new ZipFile(args[1])) {
            if(args[0].equals("generate")) {
                // Regeneration is an explicit developer action on the approved raw baseline only.
                var raw=JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject();
                var doc=new JsonObject();doc.addProperty("schema",1);
                doc.addProperty("scope","public13 HUD bytecode equivalence; all declarations retained; Mob HUD dependency closure; debug/frame metadata omitted");
                var classes=new JsonObject();
                for(String entry:HudBytecodeContract.CLASSES) {
                    byte[] bytes=bytes(jar,entry);
                    check(HudBytecodeContract.sha256(bytes).equals(raw.get(entry).getAsString()),"Unapproved baseline "+entry);
                    classes.add(entry,new Gson().toJsonTree(HudBytecodeContract.fingerprint(entry,bytes)));
                }
                doc.add("classes",classes);
                Path target=Path.of(args[3]);
                Files.writeString(target,new GsonBuilder().setPrettyPrinting().create().toJson(doc)+"\n",StandardOpenOption.CREATE_NEW);
                System.out.println("GENERATED frozen baseline after "+checks+" raw checks");return;
            }
            var base=JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject().getAsJsonObject("classes");
            Path fixtures=Path.of(args[3]);Files.createDirectories(fixtures);
            for(String entry:HudBytecodeContract.CLASSES) {
                byte[] original=bytes(jar,entry);
                compare(base,entry,original,true,"original "+entry);
                var stripped=new ClassNode();new ClassReader(original).accept(stripped,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                // Fingerprint-only fixture: verifier frames omitted, not used for native execution.
                compare(base,entry,write(stripped),true,"debug/frame stripped "+entry);
                var reordered=read(original);Collections.reverse(reordered.methods);Collections.reverse(reordered.fields);
                compare(base,entry,write(reordered),true,"member/constant-pool reorder "+entry);
                var debug=read(original);debug.sourceFile="RebuiltPublic13.java";debug.sourceDebug="different debug data";
                for(var m:debug.methods)for(var i:m.instructions)if(i instanceof LineNumberNode line)line.line+=100;
                byte[] changed=write(debug);compare(base,entry,changed,true,"debug rebuild "+entry);
                Path file=fixtures.resolve("equivalent").resolve(entry);Files.createDirectories(file.getParent());Files.write(file,changed);
            }
            byte[] mob=bytes(jar,MOB);
            var unrelated=read(mob);
            var unrelatedMethod=unrelated.methods.stream().filter(m->m.name.equals("immortal$addEnemyAttributes")).findFirst().orElseThrow();
            unrelatedMethod.instructions.insert(new InsnNode(NOP));
            compare(base,MOB,write(unrelated),true,"unrelated attribute handler changed");
            Path equivalent=fixtures.resolve("equivalent").resolve(MOB);
            unrelated.sourceFile="Public13Rebuild.java";Files.write(equivalent,write(unrelated));

            var unrelatedInjection=read(mob);
            var other=unrelatedInjection.methods.stream().filter(m->m.name.equals("immortal$addEnemyAttributes")).findFirst().orElseThrow();
            var otherInject=other.visibleAnnotations.stream().filter(a->a.desc.endsWith("/Inject;")).findFirst().orElseThrow();
            otherInject.values.set(otherInject.values.indexOf("method")+1,new ArrayList<>(List.of("defineSynchedData")));
            compare(base,MOB,write(unrelatedInjection),false,"unrelated handler injection changed");
            save(fixtures,"changed-unrelated-injection",MOB,write(unrelatedInjection));

            var missing=read(mob);missing.methods.removeIf(m->m.name.equals("immortal$getSyncedDebuffLevel"));
            compare(base,MOB,write(missing),false,"missing getter");
            save(fixtures,"missing-getter",MOB,write(missing));
            var field=read(mob);field.fields.stream().filter(f->f.name.equals("IMMORTAL_DEBUFF_HUD")).findFirst().orElseThrow().desc="I";
            compare(base,MOB,write(field),false,"changed data field descriptor");
            var writer=read(mob);
            var added=new MethodNode(ACC_PRIVATE|ACC_STATIC,"otherHudWriter","()V",null,null);
            added.instructions.add(new InsnNode(ACONST_NULL));
            added.instructions.add(new FieldInsnNode(PUTSTATIC,writer.name,"IMMORTAL_DEBUFF_HUD","Lnet/minecraft/network/syncher/EntityDataAccessor;"));
            added.instructions.add(new InsnNode(RETURN));added.maxStack=1;writer.methods.add(added);
            compare(base,MOB,write(writer),false,"new HUD writer");save(fixtures,"new-writer",MOB,write(writer));
            var semantic=read(mob);
            var producer=semantic.methods.stream().filter(m->m.name.equals("immortal$syncDebuffHudData")).findFirst().orElseThrow();
            boolean mutated=false;
            for(var i:producer.instructions)if(i instanceof LdcInsnNode ldc && "Mask".equals(ldc.cst)){ldc.cst="WrongMask";mutated=true;break;}
            check(mutated,"mutated real HUD key");compare(base,MOB,write(semantic),false,"changed wire key");
            save(fixtures,"changed-wire-key",MOB,write(semantic));
            var injection=read(mob);
            var sync=injection.methods.stream().filter(m->m.name.equals("immortal$syncDebuffHudData")).findFirst().orElseThrow();
            var inject=sync.visibleAnnotations.stream().filter(a->a.desc.endsWith("/Inject;")).findFirst().orElseThrow();
            int index=inject.values.indexOf("method");check(index>=0,"real injection selector");inject.values.set(index+1,new ArrayList<>(List.of("aiStep")));
            compare(base,MOB,write(injection),false,"changed injection target");save(fixtures,"changed-injection",MOB,write(injection));
            String cache=HudBytecodeContract.CLASSES.get(2);var cn=read(bytes(jar,cache));
            cn.fields.stream().filter(f->f.name.equals("active")).findFirst().orElseThrow().desc="[J";
            compare(base,cache,write(cn),false,"changed cache array type");save(fixtures,"changed-cache",cache,write(cn));
            String marks=HudBytecodeContract.CLASSES.get(4);var mn=read(bytes(jar,marks));
            var count=mn.methods.stream().filter(m->m.name.equals("count")).findFirst().orElseThrow();
            count.instructions.clear();count.instructions.add(new InsnNode(ICONST_0));count.instructions.add(new InsnNode(IRETURN));
            compare(base,marks,write(mn),false,"changed mark count logic");save(fixtures,"changed-marks",marks,write(mn));
            System.out.println("HUD GATE PASS: "+checks+" assertions; deliberately invalid fixtures are test-only");
        }
    }
    static void save(Path root,String variant,String entry,byte[] bytes)throws Exception {
        Path file=root.resolve(variant).resolve(entry);Files.createDirectories(file.getParent());Files.write(file,bytes);
    }
}
