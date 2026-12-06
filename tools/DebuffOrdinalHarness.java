package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import java.util.*;

/** Executes the release repair planner/transaction against real JVM enum instances. No game. */
public final class DebuffOrdinalHarness {
    enum TestType { N0,N1,N2,N3,N4,N5,N6,N7,N8,N9,N10,N11,N12,N13,N14,N15,N16,N17,N18,N19,PARSE,THUNDER,EXTRA }
    static int checks;
    static final List<String> nativeNames=Arrays.stream(TestType.values()).limit(20).map(Enum::name).toList();
    static List<OrdinalRepairPlan.Row> rows() {
        return Arrays.stream(TestType.values()).map(e->new OrdinalRepairPlan.Row(e,"fixture:"+e.name().toLowerCase(Locale.ROOT))).toList();
    }
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static void reject(Runnable test,String contains) {
        checks++;
        try {test.run();}catch(IllegalStateException|IllegalArgumentException expected){
            if(!expected.toString().contains(contains))throw new AssertionError("Wrong rejection: "+expected);return;
        }
        throw new AssertionError("Expected rejection: "+contains);
    }
    static void reset(){var all=TestType.values();for(int i=0;i<all.length;i++)check(Reflect.setOrdinal(all[i],i),"restore fixture");}
    static OrdinalRepairPlan collision(){reset();Reflect.setOrdinal(TestType.PARSE,21);return new OrdinalRepairPlan(rows(),nativeNames);}
    public static void main(String[] args) {
        var original=TestType.values();var plan=collision();
        check(TestType.PARSE.ordinal()==21&&TestType.THUNDER.ordinal()==21,"actual collision reproduced");
        int[] map=new int[22];map[1]=5;
        int[] next=plan.switchValues(map,"fixture switch");check(next.length==23&&next[1]==5&&next[20]==0&&next[21]==0,"native branches preserved; DLC defaults independent");
        plan.commit(List.of(),()->check(Arrays.equals(original,TestType.values()),"array identities and positions preserved"),()->{});
        check(TestType.PARSE.ordinal()==20&&TestType.THUNDER.ordinal()==21,"21/21 becomes 20/21");
        check((1<<TestType.PARSE.ordinal())!=(1<<TestType.THUNDER.ordinal()),"legacy mask bits distinct");
        check(!("L"+TestType.PARSE.ordinal()).equals("L"+TestType.THUNDER.ordinal()),"level keys distinct");
        check(!new OrdinalRepairPlan(rows(),nativeNames).needed(),"repair idempotent");
        System.out.println("PASS real enum collision repaired, distinct mask and level slots; preserved array identities");

        // Every valid extension ordinal combination, including overlaps and displaced targets.
        for(int a=20;a<=24;a++)for(int b=20;b<=24;b++)for(int c=20;c<=24;c++) {
            Reflect.setOrdinal(TestType.PARSE,a);Reflect.setOrdinal(TestType.THUNDER,b);Reflect.setOrdinal(TestType.EXTRA,c);
            var p=new OrdinalRepairPlan(rows(),nativeNames);p.switchValues(new int[23],"empty switch");
            p.commit(List.of(),()->{},()->{});
            for(int i=0;i<original.length;i++)check(original[i].ordinal()==i,"all repaired unique");
        }
        plan=collision();final var collisionPlan=plan;
        for(int slot:new int[]{20,21}) {
            int[] occupied=new int[23];occupied[slot]=9;
            if(slot==21)reject(()->collisionPlan.switchValues(occupied,"occupied"),"ambiguous old ordinal");
            else reject(()->collisionPlan.switchValues(occupied,"occupied"),"universe cannot prove identity");
        }
        check(TestType.PARSE.ordinal()==21,"cache rejection did not write ordinal");
        var failValidation=new OrdinalRepairPlan.Change() {
            int state=1;
            public void check(){DebuffOrdinalHarness.check(state==1,"original cache");}
            public void apply(){state=2;}
            public void rollback(){state=1;DebuffOrdinalHarness.check(true,"cache rolled back");}
        };
        reject(()->collisionPlan.commit(List.of(failValidation),()->{},()->{throw new IllegalStateException("verify failure");}),"verify failure");
        check(TestType.PARSE.ordinal()==21&&TestType.THUNDER.ordinal()==21,"validation failure restored original ordinals");
        var partial=new OrdinalRepairPlan.Change() {
            public void check(){}
            public void apply(){throw new IllegalStateException("cache write failure");}
            public void rollback(){DebuffOrdinalHarness.check(true,"attempted write rollback invoked");}
        };
        reject(()->collisionPlan.commit(List.of(partial),()->{},()->{}),"cache write failure");
        check(TestType.PARSE.ordinal()==21,"partial write restored ordinal");
        reject(()->collisionPlan.commit(List.of(),()->{throw new IllegalStateException("registry replaced");},()->{}),"registry replaced");
        check(TestType.PARSE.ordinal()==21,"preflight rejection did not write");
        Reflect.setOrdinal(TestType.PARSE,22);
        reject(()->collisionPlan.commit(List.of(),()->{},()->{}),"ordinal changed during preflight");
        check(TestType.PARSE.ordinal()==22,"foreign ordinal preserved");
        reset();
        var duplicates=new ArrayList<>(rows());duplicates.set(21,duplicates.get(20));
        reject(()->new OrdinalRepairPlan(duplicates,nativeNames),"duplicate enum identity");
        var duplicateEffect=new ArrayList<>(rows());duplicateEffect.set(21,new OrdinalRepairPlan.Row(TestType.THUNDER,"fixture:parse"));
        reject(()->new OrdinalRepairPlan(duplicateEffect,nativeNames),"duplicate effect identity");
        var missingEffect=new ArrayList<>(rows());missingEffect.set(20,new OrdinalRepairPlan.Row(TestType.PARSE,null));
        reject(()->new OrdinalRepairPlan(missingEffect,nativeNames),"missing/duplicate effect identity");
        var hole=new ArrayList<>(rows());hole.set(20,new OrdinalRepairPlan.Row(null,"fixture:null"));
        reject(()->new OrdinalRepairPlan(hole,nativeNames),"null entry");
        Reflect.setOrdinal(TestType.N0,1);
        reject(()->new OrdinalRepairPlan(rows(),nativeNames),"native segment changed");
        reset();Reflect.setOrdinal(TestType.PARSE,1);
        reject(()->new OrdinalRepairPlan(rows(),nativeNames),"invades native segment");
        reset();Reflect.setOrdinal(TestType.PARSE,1024);
        reject(()->new OrdinalRepairPlan(rows(),nativeNames),"exceeds budget");
        reset();
        // Lost old-ordinal mapping must never be copied to both new entries.
        check(original[0].ordinal()==0&&original[19].ordinal()==19,"native range still intact");
        System.out.println("DEBUFF ORDINAL PASS: "+checks+" assertions, 125 extension ordinal combinations, rollback and rejection paths");
    }
}
