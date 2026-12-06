import com.immortaladdon.orderguard.core.*;
import com.immortaladdon.orderguard.layout.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class CoreNativeOrderHarness implements Opcodes {
    static int checks;
    static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception {
        var raw=new LinkedHashMap<String,byte[]>();var hashes=new LinkedHashMap<String,String>();
        try(var jar=new ZipFile(args[0])) { for(String entry:CoreProfiles.CLASSES) {
            byte[] data=HudGateHarness.bytes(jar,entry);raw.put(entry,data);hashes.put(entry,CoreProfiles.sha256(data));
        } }
        var baseline=CoreProfiles.select(hashes);
        var parsed=CoreProfiles.fromNative(raw);
        check(parsed.tables().equals(baseline.tables()),"all four native sequences match previously validated baseline");
        System.out.println("Native baseline "+parsed.id()+" counts="+parsed.tables().entrySet().stream().map(e->e.getKey()+":"+e.getValue().size()).toList());
        // Every class hash can change without changing a single registration identity.
        var rebuilt=new LinkedHashMap<>(raw);
        for(var entry:raw.entrySet()) {
            var node=HudGateHarness.read(entry.getValue());node.sourceFile="CoreMaintenancePatch.java";
            for(var m:node.methods)if(m.instructions.size()>0)m.instructions.insert(new InsnNode(NOP));
            rebuilt.put(entry.getKey(),HudGateHarness.write(node));
        }
        check(CoreProfiles.fromNative(rebuilt).tables().equals(parsed.tables()),"rebuilt implementation hashes do not gate sorting");
        String talent=CoreProfiles.CLASSES.get(1);var t=HudGateHarness.read(raw.get(talent));
        for(var m:t.methods)for(var ins:m.instructions)if(ins instanceof LdcInsnNode ldc&&"overload".equals(ldc.cst))ldc.cst="overload_v2";
        var changed=new LinkedHashMap<>(raw);changed.put(talent,HudGateHarness.write(t));
        var extended=CoreProfiles.fromNative(changed);
        check(extended.id().equals("native-registration"),"new native identity uses actual core registration");
        check(extended.of("talent").get(0).equals("overload_v2"),"new native identity stays in native slot");
        for(var table:extended.tables().entrySet()) {
            var entries=new ArrayList<Entry>();int i=0;
            for(String id:table.getValue())entries.add(new Entry(id,id,new Object(),i,i++));
            entries.add(new Entry("dlc:z","z",new Object(),i,i++));entries.add(new Entry("dlc:a","a",new Object(),i,i));
            var snapshot=new Snapshot(entries,entries.size(),List.of(),List.of());
            var plan=LayoutPlanner.plan(snapshot,table.getValue(),List.of(),true);
            check(plan.ordered.stream().limit(table.getValue().size()).map(e->e.key).toList().equals(table.getValue()),"native slots preserved "+table.getKey());
            check(plan.ordered.get(plan.ordered.size()-2).key.equals("dlc:a"),"DLC sorting remains effective "+table.getKey());
        }
        String tags=CoreProfiles.CLASSES.get(2);var roller=HudGateHarness.read(raw.get(tags));
        for(var m:roller.methods)if(m.name.equals("<clinit>"))for(var ins:m.instructions)if(ins instanceof LdcInsnNode ldc&&"伤害".equals(ldc.cst))ldc.cst="伤害新版";
        changed=new LinkedHashMap<>(raw);changed.put(tags,HudGateHarness.write(roller));
        check(CoreProfiles.fromNative(changed).of("tags").get(0).equals("伤害新版"),"native tags follow actual initializer");
        System.out.println("CORE_NATIVE_ORDER_PASS checks="+checks);
    }
}
