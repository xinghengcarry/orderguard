package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import java.lang.reflect.Field;
import java.util.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Identity-preserving migrations. A populated colliding ordinal is never guessed. */
final class DebuffCacheMigration {
    private DebuffCacheMigration() {}
    static OrdinalRepairPlan.Change collection(OrdinalRepairPlan plan,Field field,Object live) {
        String owner=field.toString();
        if(live instanceof EnumMap<?,?>) {
            Object raw=Reflect.getReferenceField(live,"keyUniverse"),storage=Reflect.getReferenceField(live,"vals");
            if(!(raw instanceof Object[] universe)||!(storage instanceof Object[] vals))
                throw new IllegalStateException("Debuff EnumMap storage unavailable: "+owner);
            Object[] saved=vals.clone(),next=new Object[plan.size()];
            for(int i=0;i<saved.length;i++)if(saved[i]!=null)next[plan.cachedIdentity(i,universe,owner)]=saved[i];
            return references(field,live,"keyUniverse",raw,plan.universe(),"vals",vals,next,saved);
        }
        Object raw=Reflect.getReferenceField(live,"universe");
        if(!(raw instanceof Object[] universe))throw new IllegalStateException("Debuff EnumSet universe unavailable: "+owner);
        Long bits=Reflect.getLongField(live,"elements");
        if(bits!=null) {
            if(plan.size()>64)return new RebindSet(plan,field,(EnumSet<?>)live,universe,bits);
            long next=0;
            for(int i=0;i<64;i++)if((bits&(1L<<i))!=0)next|=1L<<plan.cachedIdentity(i,universe,owner);
            final long migrated=next;
            Object[] nextUniverse=plan.universe();
            return new OrdinalRepairPlan.Change() {
                public void check(){if(Reflect.peekStatic(field)!=live||Reflect.getReferenceField(live,"universe")!=raw||!Objects.equals(Reflect.getLongField(live,"elements"),bits))throw new IllegalStateException("Debuff EnumSet changed: "+owner);}
                public void apply(){check();if(!Reflect.putReferenceField(live,"universe",nextUniverse)||!Reflect.putLongField(live,"elements",migrated))throw new IllegalStateException("Debuff EnumSet migration failed: "+owner);}
                public void rollback(){
                    Object current=Reflect.getReferenceField(live,"universe");Long value=Reflect.getLongField(live,"elements");
                    if(Reflect.peekStatic(field)!=live||(current!=raw&&current!=nextUniverse)||value==null||(value!=bits.longValue()&&value!=migrated))throw new IllegalStateException("Debuff EnumSet changed externally: "+owner);
                    if(!Reflect.putLongField(live,"elements",bits)||!Reflect.putReferenceField(live,"universe",raw))throw new IllegalStateException("Debuff EnumSet rollback failed: "+owner);
                }
            };
        }
        long[] elements=Reflect.getLongArrayField(live,"elements");
        if(elements==null)throw new IllegalStateException("Debuff EnumSet storage unavailable: "+owner);
        long[] saved=elements.clone(),next=new long[(plan.size()+63)/64];
        for(int word=0;word<saved.length;word++)for(int bit=0;bit<64;bit++)if((saved[word]&(1L<<bit))!=0) {
            int target=plan.cachedIdentity(word*64+bit,universe,owner);next[target/64]|=1L<<(target%64);
        }
        return references(field,live,"universe",raw,plan.universe(),"elements",elements,next,saved);
    }
    /** A RegularEnumSet cannot represent ordinal 64. Rebind every audited static alias
     * to one JumboEnumSet; nonempty old slots still need unique, proved identities. */
    private static final class RebindSet implements OrdinalRepairPlan.Change {
        private final OrdinalRepairPlan plan;
        private final List<Field> fields=new ArrayList<>();
        private final EnumSet<?> before;
        private final Object[] universe;
        private final long bits;
        private final List<Integer> members=new ArrayList<>();
        private EnumSet<?> after;
        RebindSet(OrdinalRepairPlan p,Field field,EnumSet<?> live,Object[] raw,long elements) {
            plan=p;fields.add(field);before=live;universe=raw;bits=elements;
            for(int i=0;i<64;i++)if((bits&(1L<<i))!=0)members.add(p.cachedIdentity(i,raw,field.toString()));
        }
        public void check(){
            for(Field f:fields)if(Reflect.peekStatic(f)!=before)throw new IllegalStateException("Debuff EnumSet alias changed: "+f);
            if(Reflect.getReferenceField(before,"universe")!=universe||!Objects.equals(Reflect.getLongField(before,"elements"),bits))throw new IllegalStateException("Debuff EnumSet changed: "+fields);
        }
        @SuppressWarnings({"rawtypes","unchecked"})
        public void apply(){
            check();Class type=plan.universe()[0].getDeclaringClass();
            Object constants=Reflect.getReferenceField(type,"enumConstants");
            // Factory chooses Regular/Jumbo by universe length. Restore its Class cache
            // immediately; the enclosing transaction owns the permanent cache refresh.
            try {
                if(!Reflect.putReferenceField(type,"enumConstants",plan.universe()))throw new IllegalStateException("Debuff factory universe unavailable");
                EnumSet fresh=EnumSet.noneOf(type);for(int i:members)fresh.add(plan.universe()[i]);after=fresh;
            } finally {if(!Reflect.putReferenceField(type,"enumConstants",constants))throw new IllegalStateException("Debuff factory universe restore failed");}
            for(Field field:fields)if(!Reflect.putStatic(field.getDeclaringClass(),field,after))throw new IllegalStateException("Debuff EnumSet rebind failed: "+field);
        }
        public void rollback(){
            for(Field field:fields){Object current=Reflect.peekStatic(field);if(current!=before&&current!=after)throw new IllegalStateException("Debuff EnumSet alias changed externally: "+field);}
            for(Field field:fields)if(Reflect.peekStatic(field)==after&&!Reflect.putStatic(field.getDeclaringClass(),field,before))throw new IllegalStateException("Debuff EnumSet alias rollback failed: "+field);
        }
    }
    static void collect(OrdinalRepairPlan plan,Field field,Object live,List<OrdinalRepairPlan.Change> changes,
            Map<Object,OrdinalRepairPlan.Change> migrated) {
        OrdinalRepairPlan.Change existing=migrated.get(live);
        if(existing instanceof RebindSet rebind){rebind.fields.add(field);return;}
        if(existing!=null)return;
        OrdinalRepairPlan.Change change=collection(plan,field,live);migrated.put(live,change);changes.add(change);
    }
    private static boolean content(Object actual,Object saved) {
        if(actual instanceof long[] a&&saved instanceof long[] b)return Arrays.equals(a,b);
        return actual instanceof Object[] a&&saved instanceof Object[] b&&Arrays.equals(a,b);
    }
    private static OrdinalRepairPlan.Change references(Field holder,Object live,String universeField,Object beforeUniverse,Object afterUniverse,
            String storageField,Object beforeStorage,Object afterStorage,Object saved) {
        Object expectedAfter=afterStorage instanceof long[] a?a.clone():((Object[])afterStorage).clone();
        return new OrdinalRepairPlan.Change() {
            public void check(){if(Reflect.peekStatic(holder)!=live||Reflect.getReferenceField(live,universeField)!=beforeUniverse||Reflect.getReferenceField(live,storageField)!=beforeStorage||!content(beforeStorage,saved))throw new IllegalStateException("Debuff collection changed: "+holder);}
            public void apply(){check();if(!Reflect.putReferenceField(live,universeField,afterUniverse)||!Reflect.putReferenceField(live,storageField,afterStorage))throw new IllegalStateException("Debuff collection migration failed: "+holder);}
            public void rollback(){
                Object u=Reflect.getReferenceField(live,universeField),s=Reflect.getReferenceField(live,storageField);
                if(Reflect.peekStatic(holder)!=live||(u!=beforeUniverse&&u!=afterUniverse)||(s!=beforeStorage&&s!=afterStorage)||!content(beforeStorage,saved)||s==afterStorage&&!content(s,expectedAfter))throw new IllegalStateException("Debuff collection changed externally: "+holder);
                if(!Reflect.putReferenceField(live,storageField,beforeStorage)||!Reflect.putReferenceField(live,universeField,beforeUniverse))throw new IllegalStateException("Debuff collection rollback failed: "+holder);
            }
        };
    }
    private static Integer integer(AbstractInsnNode n) {
        if(n==null)return null;
        int op=n.getOpcode();
        if(op>=Opcodes.ICONST_M1&&op<=Opcodes.ICONST_5)return op-Opcodes.ICONST_0;
        if(n instanceof IntInsnNode i&&(op==Opcodes.BIPUSH||op==Opcodes.SIPUSH))return i.operand;
        if(n instanceof LdcInsnNode l&&l.cst instanceof Integer i)return i;
        return null;
    }
    /** javac/ecj switch assignments retain constant names even after colliding slots lost identity. */
    static int[] switchValues(OrdinalRepairPlan plan,int[] old,ClassNode node,String field,String enumName) {
        var assignments=new LinkedHashMap<String,Integer>();boolean unsupported=false;
        for(MethodNode method:node.methods)for(AbstractInsnNode insn:method.instructions) {
            if(insn instanceof FieldInsnNode write&&write.getOpcode()==Opcodes.PUTSTATIC&&write.owner.equals(node.name)&&write.name.equals(field)&&!method.name.equals("<clinit>"))unsupported=true;
            if(!(insn instanceof FieldInsnNode array)||array.getOpcode()!=Opcodes.GETSTATIC||!array.owner.equals(node.name)||!array.name.equals(field))continue;
            AbstractInsnNode constant=array.getNext();while(constant!=null&&constant.getOpcode()<0)constant=constant.getNext();
            if(!(constant instanceof FieldInsnNode e)||e.getOpcode()!=Opcodes.GETSTATIC||!e.owner.equals(enumName)){if(method.name.equals("<clinit>"))unsupported=true;continue;}
            AbstractInsnNode ordinal=e.getNext();while(ordinal!=null&&ordinal.getOpcode()<0)ordinal=ordinal.getNext();
            AbstractInsnNode branch=ordinal==null?null:ordinal.getNext();while(branch!=null&&branch.getOpcode()<0)branch=branch.getNext();
            AbstractInsnNode store=branch==null?null:branch.getNext();while(store!=null&&store.getOpcode()<0)store=store.getNext();
            Integer value=integer(branch);
            if(!method.name.equals("<clinit>")||!(ordinal instanceof MethodInsnNode m)||!m.name.equals("ordinal")||!m.desc.equals("()I")||value==null||value<=0||store==null||store.getOpcode()!=Opcodes.IASTORE){unsupported=true;continue;}
            Integer prior=assignments.putIfAbsent(e.name,value);if(prior!=null&&!prior.equals(value))unsupported=true;
        }
        if(unsupported||assignments.isEmpty())return plan.switchValues(old,node.name+"."+field);
        int[] expected=new int[Math.max(old.length,plan.size())],next=new int[expected.length];
        for(var entry:assignments.entrySet()) {
            int slot=plan.oldOrdinal(entry.getKey());
            if(slot>=expected.length)return plan.switchValues(old,node.name+"."+field);
            expected[slot]=entry.getValue();next[plan.index(entry.getKey())]=entry.getValue();
        }
        // Any writes not proved by the initializer need the conservative ordinal adapter.
        for(int i=0;i<old.length;i++)if(old[i]!=expected[i])return plan.switchValues(old,node.name+"."+field);
        return next;
    }
    static OrdinalRepairPlan.Change switchChange(Field field,int[] old,int[] next) {
        int[] saved=old.clone(),expected=next.clone();
        // Initialized code may retain the array, so same-size maps migrate in place.
        // Growth replaces the field and retains the old array for exact rollback.
        return new OrdinalRepairPlan.Change() {
            boolean inPlace=old.length==next.length,attempted;
            public void check(){if(Reflect.peekStatic(field)!=old||!Arrays.equals(old,saved))throw new IllegalStateException("Debuff switch changed: "+field);}
            public void apply(){check();attempted=true;if(inPlace)System.arraycopy(next,0,old,0,next.length);else if(!Reflect.putStatic(field.getDeclaringClass(),field,next))throw new IllegalStateException("Debuff switch write failed: "+field);}
            public void rollback(){
                Object current=Reflect.peekStatic(field);
                if(!attempted)return;
                if(inPlace){if(current!=old||!Arrays.equals(old,next))throw new IllegalStateException("Debuff switch changed externally: "+field);System.arraycopy(saved,0,old,0,saved.length);}
                else {if(current!=old&&current!=next||!Arrays.equals(old,saved)||current==next&&!Arrays.equals(next,expected))throw new IllegalStateException("Debuff switch changed externally: "+field);if(current==next&&!Reflect.putStatic(field.getDeclaringClass(),field,old))throw new IllegalStateException("Debuff switch rollback failed: "+field);}
            }
        };
    }
}
