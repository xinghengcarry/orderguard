import com.immortaladdon.orderguard.core.*;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.layout.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Real core bytes, in-memory equivalent constructions and adversarial data-flow cases. */
public final class NativeCompatibilityHarness implements Opcodes {
 static int checks;
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;System.out.println("PASS "+message);}
 static ClassNode node(byte[] b){var n=new ClassNode();new ClassReader(b).accept(n,0);return n;}
 static byte[] bytes(ClassNode n){var w=new ClassWriter(ClassWriter.COMPUTE_MAXS);n.accept(w);return w.toByteArray();}
 static MethodNode init(ClassNode n){return n.methods.stream().filter(m->m.name.equals("<clinit>")).findFirst().orElseThrow();}
 static Map<String,byte[]> change(Map<String,byte[]> raw,int table,ClassNode n){var result=new LinkedHashMap<>(raw);result.put(CoreProfiles.CLASSES.get(table),bytes(n));return result;}
 static void same(Map<String,byte[]> input,CoreProfiles.Profile expected,String reason)throws Exception {
  var actual=CoreProfiles.fromNative(input);check(actual.tables().equals(expected.tables()),reason+" identities/order");
  for(var table:actual.tables().entrySet()) {
   var entries=new ArrayList<Entry>();int i=0;for(String id:table.getValue())entries.add(new Entry(id,id,new Object(),i,i++));
   entries.add(new Entry("dlc:z","z",new Object(),i,i++));entries.add(new Entry("dlc:a","a",new Object(),i,i));
   var plan=LayoutPlanner.plan(new Snapshot(entries,entries.size(),List.of(),List.of()),table.getValue(),List.of(),true);
   check(plan.ordered.stream().limit(table.getValue().size()).map(e->e.key).toList().equals(table.getValue()),reason+" native slots "+table.getKey());
   check(plan.ordered.get(plan.ordered.size()-2).key.equals("dlc:a"),reason+" DLC sorting "+table.getKey());
  }
 }
 static void reject(Runnable op,String message){try{op.run();throw new AssertionError("accepted "+message);}catch(IllegalStateException expected){check(true,"reject "+message);}}
 public static void main(String[] args)throws Exception {
  var raw=new LinkedHashMap<String,byte[]>();var hashes=new LinkedHashMap<String,String>();
  try(var z=new ZipFile(args[0])){for(String name:CoreProfiles.CLASSES){var b=z.getInputStream(z.getEntry(name)).readAllBytes();raw.put(name,b);hashes.put(name,CoreProfiles.sha256(b));}}
  var expected=CoreProfiles.select(hashes);same(raw,expected,"actual core");
  for(int index:new int[]{0,3}){
   var n=node(raw.get(CoreProfiles.CLASSES.get(index)));
   for(var m:n.methods){if(m.name.equals("$values"))m.name="buildNativeValues";for(var ins:m.instructions)if(ins instanceof MethodInsnNode c&&c.owner.equals(n.name)&&c.name.equals("$values"))c.name="buildNativeValues";}
   same(change(raw,index,n),expected,"renamed enum helper "+index);
  }
  for(String wrapper:List.of("asList","unmodifiableList","synchronizedList","checkedList","copyOf","arrayList","helper","voidHelper","constant")){
   var n=node(raw.get(CoreProfiles.CLASSES.get(2)));var m=init(n);
   if(wrapper.equals("asList")){for(var ins:m.instructions)if(ins instanceof MethodInsnNode c&&c.owner.equals("java/util/List")&&c.name.equals("of")){c.owner="java/util/Arrays";c.name="asList";c.itf=false;}}
   else if(wrapper.equals("constant")){
    String text=null;for(var ins:m.instructions)if(ins instanceof LdcInsnNode ldc&&ldc.cst instanceof String s){text=s;break;}
    n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC|ACC_FINAL,"FIRST_TAG","Ljava/lang/String;",null,text));
    for(var ins:m.instructions)if(ins instanceof LdcInsnNode ldc&&Objects.equals(ldc.cst,text)){m.instructions.set(ins,new FieldInsnNode(GETSTATIC,n.name,"FIRST_TAG","Ljava/lang/String;"));break;}
   }else if(wrapper.equals("voidHelper")){
    var h=new MethodNode(ACC_PRIVATE|ACC_STATIC,"initializeNativeTags","()V",null,null);h.instructions=m.instructions;h.tryCatchBlocks=m.tryCatchBlocks;n.methods.add(h);
    m.instructions=new InsnList();m.tryCatchBlocks=new ArrayList<>();m.instructions.add(new MethodInsnNode(INVOKESTATIC,n.name,h.name,h.desc,false));m.instructions.add(new InsnNode(RETURN));
   }else if(wrapper.equals("helper")){
    var h=new MethodNode(ACC_PRIVATE|ACC_STATIC,"createNativeTags","()Ljava/util/List;",null,null);
    // Move the entire pure TAGS expression into a private helper.
    FieldInsnNode target=null;for(var ins:m.instructions)if(ins instanceof FieldInsnNode f&&f.getOpcode()==PUTSTATIC&&f.name.equals("TAGS"))target=f;
    var cursor=m.instructions.getFirst();while(cursor instanceof LabelNode||cursor instanceof LineNumberNode)cursor=cursor.getNext();
    while(cursor!=target){var next=cursor.getNext();m.instructions.remove(cursor);h.instructions.add(cursor);cursor=next;}
    h.instructions.add(new InsnNode(ARETURN));n.methods.add(h);m.instructions.insertBefore(target,new MethodInsnNode(INVOKESTATIC,n.name,h.name,h.desc,false));
   }else{
    for(var ins:m.instructions)if(ins instanceof FieldInsnNode f&&f.getOpcode()==PUTSTATIC&&f.name.equals("TAGS")){
     if(wrapper.equals("arrayList")){
      m.instructions.insertBefore(f,new VarInsnNode(ASTORE,4));m.instructions.insertBefore(f,new TypeInsnNode(NEW,"java/util/ArrayList"));m.instructions.insertBefore(f,new InsnNode(DUP));m.instructions.insertBefore(f,new VarInsnNode(ALOAD,4));m.instructions.insertBefore(f,new MethodInsnNode(INVOKESPECIAL,"java/util/ArrayList","<init>","(Ljava/util/Collection;)V",false));
     }else if(wrapper.equals("checkedList")){
      m.instructions.insertBefore(f,new LdcInsnNode(Type.getType(String.class)));m.instructions.insertBefore(f,new MethodInsnNode(INVOKESTATIC,"java/util/Collections","checkedList","(Ljava/util/List;Ljava/lang/Class;)Ljava/util/List;",false));
     }else m.instructions.insertBefore(f,new MethodInsnNode(INVOKESTATIC,wrapper.equals("copyOf")?"java/util/List":"java/util/Collections",wrapper,"(Ljava/util/"+(wrapper.equals("copyOf")?"Collection":"List")+";)Ljava/util/List;",wrapper.equals("copyOf")));
     break;
    }
   }
   same(change(raw,2,n),expected,"TAGS "+wrapper);
  }
  var t=node(raw.get(CoreProfiles.CLASSES.get(1)));
  for(var m:t.methods){if(m.name.equals("add"))m.name="registerNative";for(var ins:m.instructions)if(ins instanceof MethodInsnNode c&&c.owner.equals(t.name)&&c.name.equals("add"))c.name="registerNative";}
  same(change(raw,1,t),expected,"renamed talent registration helper");
  String talent=CoreProfiles.CLASSES.get(1);t=node(raw.get(talent));String first=expected.of("talent").get(0);
  t.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC|ACC_FINAL,"FIRST_ID","Ljava/lang/String;",null,first));
  for(var ins:init(t).instructions)if(ins instanceof LdcInsnNode l&&first.equals(l.cst)){init(t).instructions.set(ins,new FieldInsnNode(GETSTATIC,t.name,"FIRST_ID","Ljava/lang/String;"));break;}
  same(change(raw,1,t),expected,"talent constant ID");
  t=node(raw.get(talent));var original=init(t);var grouped=new MethodNode(ACC_PRIVATE|ACC_STATIC,"registerAllNativeTalents","()V",null,null);
  grouped.instructions=original.instructions;grouped.tryCatchBlocks=original.tryCatchBlocks;
  original.instructions=new InsnList();original.tryCatchBlocks=new ArrayList<>();original.instructions.add(new MethodInsnNode(INVOKESTATIC,t.name,grouped.name,grouped.desc,false));original.instructions.add(new InsnNode(RETURN));t.methods.add(grouped);
  same(change(raw,1,t),expected,"talent registrations in void helper");
  t=node(raw.get(talent));var factory=t.methods.stream().filter(m->m.name.equals("add")).findFirst().orElseThrow();
  for(var ins:factory.instructions)if(ins instanceof MethodInsnNode call&&call.owner.equals("java/util/List")&&call.name.equals("add")){
   var done=new LabelNode();var receiver=ins.getPrevious().getPrevious();var branch=new InsnList();branch.add(new InsnNode(ICONST_0));branch.add(new JumpInsnNode(IFEQ,done));factory.instructions.insertBefore(receiver,branch);factory.instructions.insert(ins.getNext(),done);break;
  }
  var conditional=change(raw,1,t);reject(()->CoreProfiles.nativeTable(conditional,"talent"),"conditional talent registration is not guessed");
  var duplicateTags=node(raw.get(CoreProfiles.CLASSES.get(2)));String firstTag=expected.of("tags").get(0),secondTag=expected.of("tags").get(1);
  for(var ins:init(duplicateTags).instructions)if(ins instanceof LdcInsnNode l&&secondTag.equals(l.cst))l.cst=firstTag;
  var duplicate=change(raw,2,duplicateTags);reject(()->CoreProfiles.nativeTable(duplicate,"tags"),"duplicate native tag identity");
  var unknown=node(raw.get(CoreProfiles.CLASSES.get(2)));for(var ins:init(unknown).instructions)if(ins instanceof MethodInsnNode c&&c.owner.equals("java/util/List")&&c.name.equals("of")){c.owner="external/NativeTagProvider";c.itf=false;}
  var unresolved=change(raw,2,unknown);reject(()->CoreProfiles.nativeTable(unresolved,"tags"),"unknown external identity producer");
  for(String mutation:List.of("set","add","remove","clear","sort","swap")) {
   var n=node(raw.get(CoreProfiles.CLASSES.get(1)));var m=init(n);var effect=new InsnList();effect.add(new FieldInsnNode(GETSTATIC,n.name,"ALL","Ljava/util/List;"));
   switch(mutation) {
    case "set" -> {effect.add(new InsnNode(ICONST_0));effect.add(new InsnNode(ACONST_NULL));effect.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","set","(ILjava/lang/Object;)Ljava/lang/Object;",true));effect.add(new InsnNode(POP));}
    case "add" -> {effect.add(new InsnNode(ACONST_NULL));effect.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","add","(Ljava/lang/Object;)Z",true));effect.add(new InsnNode(POP));}
    case "remove" -> {effect.add(new InsnNode(ICONST_0));effect.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","remove","(I)Ljava/lang/Object;",true));effect.add(new InsnNode(POP));}
    case "clear" -> effect.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","clear","()V",true));
    case "sort" -> {effect.add(new InsnNode(ACONST_NULL));effect.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/List","sort","(Ljava/util/Comparator;)V",true));}
    case "swap" -> {effect.add(new InsnNode(ICONST_0));effect.add(new InsnNode(ICONST_1));effect.add(new MethodInsnNode(INVOKESTATIC,"java/util/Collections","swap","(Ljava/util/List;II)V",false));}
   }
   m.instructions.insertBefore(m.instructions.getLast().getPrevious(),effect);
   var mutated=change(raw,1,n);reject(()->CoreProfiles.nativeTable(mutated,"talent"),"talent final registry "+mutation);
   check(CoreProfiles.nativeTable(mutated,"debuff").equals(expected.of("debuff")),"talent "+mutation+" cannot affect debuff");
  }
  for(int index:new int[]{0,3}) {
   var n=node(raw.get(CoreProfiles.CLASSES.get(index)));String desc="L"+n.name+";";
   String backing=n.fields.stream().filter(f->f.desc.equals("["+desc)).findFirst().orElseThrow().name;
   var m=init(n);var effect=new InsnList();effect.add(new FieldInsnNode(GETSTATIC,n.name,backing,"["+desc));effect.add(new InsnNode(ICONST_0));effect.add(new FieldInsnNode(GETSTATIC,n.name,expected.of(CoreProfiles.TABLES.get(index)).get(1),desc));effect.add(new InsnNode(AASTORE));
   m.instructions.insertBefore(m.instructions.getLast().getPrevious(),effect);var mutated=change(raw,index,n);
   reject(()->CoreProfiles.nativeTable(mutated,CoreProfiles.TABLES.get(index)),"enum final backing array mutation "+index);
  }
  var broken=new LinkedHashMap<>(raw);broken.put(CoreProfiles.CLASSES.get(2),new byte[]{0,1,2});
  check(CoreProfiles.nativeTable(Map.of(CoreProfiles.CLASSES.get(3),raw.get(CoreProfiles.CLASSES.get(3))),"debuff").equals(expected.of("debuff")),"single raw class is sufficient for debuff");
  check(CoreProfiles.nativeTable(broken,"debuff").equals(expected.of("debuff")),"bad unrelated tags cannot block debuff parse");
  Path dir=Path.of(args[1]);for(var entry:broken.entrySet()){Path f=dir.resolve(entry.getKey());Files.createDirectories(f.getParent());Files.write(f,entry.getValue());}
  System.setProperty("fixture.raw",dir.toString());
  reject(()->Baseline.of("tags"),"invalid tags bytecode");
  check(Baseline.of("debuff").equals(expected.of("debuff")),"production Baseline.of debuff succeeds after tags failure");
  check(Baseline.of("profession").equals(expected.of("profession")),"production Baseline.of profession succeeds after tags failure");
  check(Baseline.profileId().equals("native-registration")&&Baseline.error()!=null,"diagnostics preserve partial success and concrete failure");
  System.out.println("NATIVE_COMPATIBILITY_PASS checks="+checks);
 }
}
