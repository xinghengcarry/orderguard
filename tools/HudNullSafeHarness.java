import com.google.gson.*;
import com.immortaladdon.orderguard.debuff.HudBytecodeContract;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Actual reported core plus ordinary patches and missing-interface fixtures. */
public final class HudNullSafeHarness implements Opcodes {
    static final String MOB=HudBytecodeContract.CLASSES.get(0);
    static final String HELPER="com/tearhpi/immortal/patch/JcompatHud.class";
    static int checks;
    static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        var base=JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject().getAsJsonObject("classes");
        var entries=new LinkedHashMap<String,byte[]>();
        try(var jar=new ZipFile(args[0])) {
            for(String name:List.of("META-INF/MANIFEST.MF","META-INF/mods.toml",HELPER))entries.put(name,HudGateHarness.bytes(jar,name));
            for(String name:HudBytecodeContract.CLASSES)entries.put(name,HudGateHarness.bytes(jar,name));
        }
        byte[] mob=entries.get(MOB);
        check(HudBytecodeContract.sha256(mob).equals("dd50932907dd375cee029cd4e23fb745574472c66dc1a4de73a2356b455b14f5"),"reported core input");
        var expected=HudGateHarness.contract(base,MOB);
        var originalChanges=HudBytecodeContract.differences(expected,HudBytecodeContract.fingerprint(MOB,mob));
        check(originalChanges.equals(List.of("changed method immortal$syncDebuffHudData(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V")),"only reviewed HUD member differs: "+originalChanges);
        com.immortaladdon.orderguard.debuff.HudCapabilities.check(entries);check(true,"functional HUD interfaces available");
        for(String name:HudBytecodeContract.CLASSES.subList(1,6))check(HudBytecodeContract.differences(HudGateHarness.contract(base,name),HudBytecodeContract.fingerprint(name,entries.get(name))).isEmpty(),"unchanged contract "+name);
        Path out=Path.of(args[2]);Files.createDirectories(out);
        var debug=HudGateHarness.read(mob);debug.sourceFile="RebuiltNullSafe.java";
        for(var m:debug.methods)for(var i:m.instructions)if(i instanceof LineNumberNode line)line.line+=17;
        save(out,"debug",entries,MOB,HudGateHarness.write(debug));
        var unrelated=HudGateHarness.read(mob);
        unrelated.methods.stream().filter(m->m.name.equals("immortal$addEnemyAttributes")).findFirst().orElseThrow().instructions.insert(new InsnNode(NOP));
        save(out,"unrelated-body",entries,MOB,HudGateHarness.write(unrelated));
        var key=HudGateHarness.read(mob);boolean found=false;
        for(var ins:producer(key).instructions)if(ins instanceof LdcInsnNode ldc&&"Mask".equals(ldc.cst)){ldc.cst="WrongMask";found=true;break;}
        check(found,"changed actual wire key");save(out,"changed-key",entries,MOB,HudGateHarness.write(key));
        var inject=HudGateHarness.read(mob);
        var annotation=producer(inject).visibleAnnotations.stream().filter(a->a.desc.endsWith("/Inject;")).findFirst().orElseThrow();
        annotation.values.set(annotation.values.indexOf("method")+1,new ArrayList<>(List.of("aiStep")));
        save(out,"changed-injection",entries,MOB,HudGateHarness.write(inject));
        var duplicate=HudGateHarness.read(mob);var extra=new InsnList();extra.add(new InsnNode(ACONST_NULL));
        extra.add(new MethodInsnNode(INVOKESTATIC,"com/tearhpi/immortal/patch/JcompatHud","durOrOne","(Lnet/minecraft/world/effect/MobEffectInstance;)I",false));extra.add(new InsnNode(POP));producer(duplicate).instructions.insert(extra);
        save(out,"duplicate-helper-call",entries,MOB,HudGateHarness.write(duplicate));
        var field=HudGateHarness.read(mob);field.fields.stream().filter(f->f.name.equals("IMMORTAL_DEBUFF_HUD")).findFirst().orElseThrow().desc="I";
        save(out,"changed-field",entries,MOB,HudGateHarness.write(field));
        var helper=HudGateHarness.read(entries.get(HELPER));
        var method=helper.methods.stream().filter(m->m.name.equals("durOrOne")).findFirst().orElseThrow();
        for(var ins:method.instructions.toArray())if(ins.getOpcode()==ICONST_0)method.instructions.set(ins,new InsnNode(ICONST_1));
        save(out,"changed-helper",entries,HELPER,HudGateHarness.write(helper));
        var initializer=HudGateHarness.read(entries.get(HELPER));
        var clinit=new MethodNode(ACC_STATIC,"<clinit>","()V",null,null);clinit.instructions.add(new InsnNode(RETURN));initializer.methods.add(clinit);
        save(out,"helper-initializer",entries,HELPER,HudGateHarness.write(initializer));
        save(out,"missing-helper",entries,HELPER,null);
        String cache=HudBytecodeContract.CLASSES.get(2);var changedCache=HudGateHarness.read(entries.get(cache));
        changedCache.fields.stream().filter(f->f.name.equals("active")).findFirst().orElseThrow().desc="[J";
        save(out,"changed-cache",entries,cache,HudGateHarness.write(changedCache));
        System.out.println("HUD_CAPABILITIES_FIXTURES_PASS checks="+checks);
    }
    static MethodNode producer(ClassNode node){return node.methods.stream().filter(m->m.name.equals("immortal$syncDebuffHudData")).findFirst().orElseThrow();}
    static void save(Path out,String name,Map<String,byte[]> entries,String replaced,byte[] replacement)throws Exception {
        try(var zip=new ZipOutputStream(Files.newOutputStream(out.resolve(name+".jar")))) {
            for(var e:entries.entrySet()) {
                byte[] bytes=e.getKey().equals(replaced)?replacement:e.getValue();if(bytes==null)continue;
                zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(bytes);zip.closeEntry();
            }
        }
    }
}
