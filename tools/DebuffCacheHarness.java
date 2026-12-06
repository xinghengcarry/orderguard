package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** JVM collection identities, branch migration, exact rollback; no Minecraft lifecycle. */
public final class DebuffCacheHarness {
    enum E { N,A,B,C }
    enum Wide {N,A1,A2,A3,A4,A5,A6,A7,A8,A9,A10,A11,A12,A13,A14,A15,A16,A17,A18,A19,A20,A21,A22,A23,A24,A25,A26,A27,A28,A29,A30,A31,A32,A33,A34,A35,A36,A37,A38,A39,A40,A41,A42,A43,A44,A45,A46,A47,A48,A49,A50,A51,A52,A53,A54,A55,A56,A57,A58,A59,A60,A61,A62,A63,A64,A65}
    public static EnumMap<E,String> map;
    public static EnumSet<E> set;
    public static int[] switchMap;
    public static EnumSet<Wide> wide,wideAlias;
    static int checks;
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static OrdinalRepairPlan plan(){return new OrdinalRepairPlan(Arrays.stream(E.values()).map(e->new OrdinalRepairPlan.Row(e,"test:"+e.name().toLowerCase())).toList(),List.of("N"));}
    static void reset(){for(int i=0;i<E.values().length;i++)Reflect.setOrdinal(E.values()[i],i);Reflect.clearEnumCaches(E.class);}
    static void displaced(){reset();Reflect.setOrdinal(E.A,2);Reflect.setOrdinal(E.B,1);}
    static void reject(Runnable action,String expected){try{action.run();throw new AssertionError("accepted "+expected);}catch(IllegalStateException e){check(e.toString().contains(expected),e.toString());}}
    static ClassNode switchCode() {
        ClassNode node=new ClassNode();node.name="test/SwitchHolder";
        MethodNode init=new MethodNode(Opcodes.ACC_STATIC,"<clinit>","()V",null,null);node.methods.add(init);
        for(int i=1;i<=2;i++) {
            init.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC,node.name,"switchMap","[I"));
            init.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC,"test/E",i==1?"A":"B","Ltest/E;"));
            init.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"test/E","ordinal","()I",false));
            init.instructions.add(new InsnNode(Opcodes.ICONST_0+i));init.instructions.add(new InsnNode(Opcodes.IASTORE));
        }
        return node;
    }
    public static void main(String[] ignored) {
        reset();map=new EnumMap<>(E.class);set=EnumSet.noneOf(E.class);
        displaced(); // simulate valid caches built under displaced but unique enum order
        Object[] universe=E.values().clone();Object t=universe[1];universe[1]=universe[2];universe[2]=t;
        Reflect.putReferenceField(map,"keyUniverse",universe);Reflect.putReferenceField(set,"universe",universe);
        map.put(E.A,"A-value");map.put(E.B,null);set.add(E.A);set.add(E.C);
        var mapIdentity=map;var setIdentity=set;
        var p=plan();var changes=List.of(DebuffCacheMigration.collection(p,Reflect.field(DebuffCacheHarness.class,"map"),map),DebuffCacheMigration.collection(p,Reflect.field(DebuffCacheHarness.class,"set"),set));
        p.commit(changes,()->{},()->{check(map==mapIdentity&&set==setIdentity,"collection objects unchanged");check(map.get(E.A).equals("A-value")&&map.containsKey(E.B)&&map.get(E.B)==null,"map values/null identity migrated");check(set.contains(E.A)&&set.contains(E.C)&&!set.contains(E.B),"set identities migrated");});
        check(map.size()==2&&set.size()==2,"sizes preserved");

        displaced();map=new EnumMap<>(E.class);set=EnumSet.noneOf(E.class);Reflect.putReferenceField(map,"keyUniverse",universe);Reflect.putReferenceField(set,"universe",universe);map.put(E.A,"rollback");set.add(E.A);
        Object oldMapUniverse=Reflect.getReferenceField(map,"keyUniverse"),oldMapVals=Reflect.getReferenceField(map,"vals"),oldSetUniverse=Reflect.getReferenceField(set,"universe");Long oldBits=Reflect.getLongField(set,"elements");
        p=plan();final var rollbackPlan=p;
        var rollbackChanges=List.of(DebuffCacheMigration.collection(p,Reflect.field(DebuffCacheHarness.class,"map"),map),DebuffCacheMigration.collection(p,Reflect.field(DebuffCacheHarness.class,"set"),set));
        reject(()->rollbackPlan.commit(rollbackChanges,()->{},()->{throw new IllegalStateException("final failure");}),"final failure");
        check(E.A.ordinal()==2&&E.B.ordinal()==1,"rollback ordinal exact");
        check(Reflect.getReferenceField(map,"keyUniverse")==oldMapUniverse&&Reflect.getReferenceField(map,"vals")==oldMapVals,"map exact references rolled back");
        check(Reflect.getReferenceField(set,"universe")==oldSetUniverse&&Objects.equals(Reflect.getLongField(set,"elements"),oldBits),"set exact state rolled back");
        check(map.get(E.A).equals("rollback")&&set.contains(E.A),"rollback usable identities");

        reset();Reflect.setOrdinal(E.A,2);map=new EnumMap<>(E.class);map.put(E.A,"lost");set=EnumSet.of(E.A);
        var ambiguous=plan();reject(()->DebuffCacheMigration.collection(ambiguous,Reflect.field(DebuffCacheHarness.class,"map"),map),"ambiguous old ordinal");
        reject(()->DebuffCacheMigration.collection(ambiguous,Reflect.field(DebuffCacheHarness.class,"set"),set),"ambiguous old ordinal");
        check(E.A.ordinal()==2,"ambiguous caches have no writes");

        displaced();switchMap=new int[]{9,6,4,0};int[] switchAlias=switchMap,old=switchMap.clone();p=plan();
        int[] next=p.switchValues(old,"switch");check(next[1]==4&&next[2]==6&&next[0]==9,"unique switch branches moved");
        var switchChange=DebuffCacheMigration.switchChange(Reflect.field(DebuffCacheHarness.class,"switchMap"),switchMap,next);final var switchPlan=p;
        reject(()->switchPlan.commit(List.of(switchChange),()->{},()->{check(switchMap[1]==4,"switch migrated");throw new IllegalStateException("switch final failure");}),"switch final failure");
        check(switchMap==switchAlias&&Arrays.equals(switchAlias,old),"in-place switch alias and exact rollback");
        p=plan();p.commit(List.of(DebuffCacheMigration.switchChange(Reflect.field(DebuffCacheHarness.class,"switchMap"),switchMap,next)),()->{},()->check(switchMap==switchAlias&&switchAlias[1]==4&&switchAlias[2]==6,"successful switch preserves initialized array aliases"));

        reset();Reflect.setOrdinal(E.A,2);p=plan();int[] collision=new int[]{0,0,2,0};
        next=DebuffCacheMigration.switchValues(p,collision,switchCode(),"switchMap","test/E");
        check(next[1]==1&&next[2]==2,"switch constant identity restores colliding slot via complete initializer");
        Object constants=Reflect.getReferenceField(Wide.class,"enumConstants");
        Reflect.putReferenceField(Wide.class,"enumConstants",Arrays.copyOf(Wide.values(),4));
        wide=EnumSet.noneOf(Wide.class);wideAlias=wide;
        Reflect.putReferenceField(Wide.class,"enumConstants",constants);
        var widePlan=new OrdinalRepairPlan(Arrays.stream(Wide.values()).map(e->new OrdinalRepairPlan.Row(e,"test:"+e.name().toLowerCase())).toList(),List.of("N"));
        var collected=new ArrayList<OrdinalRepairPlan.Change>();var migrated=new IdentityHashMap<Object,OrdinalRepairPlan.Change>();
        Object oldWide=wide;
        DebuffCacheMigration.collect(widePlan,Reflect.field(DebuffCacheHarness.class,"wide"),wide,collected,migrated);
        DebuffCacheMigration.collect(widePlan,Reflect.field(DebuffCacheHarness.class,"wideAlias"),wideAlias,collected,migrated);
        widePlan.commit(collected,()->{},()->{check(wide!=oldWide&&wide==wideAlias,"wide empty set rebound with shared aliases");wide.add(Wide.A65);check(wide.contains(Wide.A65),"rebound Jumbo represents ordinal 65");});
        // Existing Jumbo caches retain their object identity on subsequent migration.
        wide.remove(Wide.A65);Object jumbo=wide;
        var jumboChange=DebuffCacheMigration.collection(widePlan,Reflect.field(DebuffCacheHarness.class,"wide"),wide);
        widePlan.commit(List.of(jumboChange),()->{},()->check(wide==jumbo,"existing Jumbo remains same object"));
        constants=Reflect.getReferenceField(Wide.class,"enumConstants");
        Reflect.putReferenceField(Wide.class,"enumConstants",Arrays.copyOf(Wide.values(),4));
        wide=EnumSet.of(Wide.A1);wideAlias=wide;
        Reflect.putReferenceField(Wide.class,"enumConstants",constants);
        Object rollbackWide=wide,rollbackUniverse=Reflect.getReferenceField(wide,"universe"),rollbackConstants=constants;
        collected.clear();migrated.clear();
        DebuffCacheMigration.collect(widePlan,Reflect.field(DebuffCacheHarness.class,"wide"),wide,collected,migrated);
        DebuffCacheMigration.collect(widePlan,Reflect.field(DebuffCacheHarness.class,"wideAlias"),wideAlias,collected,migrated);
        final var wideRollbackChanges=List.copyOf(collected);
        reject(()->widePlan.commit(wideRollbackChanges,()->{},()->{
            check(wide!=rollbackWide&&wide==wideAlias&&wide.contains(Wide.A1)&&wide.size()==1,"nonempty Regular membership migrates to shared Jumbo");
            check(Reflect.getReferenceField(Wide.class,"enumConstants")==rollbackConstants,"temporary factory universe restored");
            throw new IllegalStateException("wide final failure");
        }),"wide final failure");
        check(wide==rollbackWide&&wideAlias==rollbackWide&&wide.contains(Wide.A1)&&wide.size()==1,"wide rollback restores all audited aliases and members");
        check(Reflect.getReferenceField(wide,"universe")==rollbackUniverse,"wide rollback retains original universe identity");
        reset();System.out.println("CACHE MIGRATION PASS: "+checks+" assertions");
    }
}
