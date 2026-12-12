package com.immortaladdon.orderguard.debuff;

import com.tearhpi.immortal.effect.DebuffType;
import java.util.List;
import net.minecraftforge.registries.ForgeRegistries;

public final class BindingHarness {
    static final String REQUIRED="penitent:sin";
    static final DebuffContract contract=new DebuffContract(List.of(
            new DebuffContract.Entry(REQUIRED,true,false,7),new DebuffContract.Entry("fixture:a",true,true,3)));
    static void attempt(String label,boolean valid,DebuffType... types){
        DebuffType.current=types;
        try {
            var snapshot=DebuffSnapshot.bind(contract,List.of());
            if(!valid || !snapshot.type(1).effect().id.equals(REQUIRED) || !snapshot.type(0).effect().id.equals("fixture:a"))throw new AssertionError(label);
            System.out.println("PASS "+label+" "+snapshot.contract.digest());
        }catch(IllegalStateException expected){
            if(valid)throw expected;
            System.out.println("PASS "+label+" "+expected);
        }
    }
    static DebuffType sin(int slot){return new DebuffType("SIN",REQUIRED,slot);}
    public static void main(String[] args){
        var base=new DebuffType("A","fixture:a",0);
        attempt("not registered",false,base);
        ForgeRegistries.add(REQUIRED);
        attempt("registered only",false,base);
        attempt("wrong ID",false,base,new DebuffType("SIN","fixture:sin",1));
        attempt("complete",true,base,sin(1));
        attempt("reversed",true,sin(0),new DebuffType("A","fixture:a",1));
        attempt("extra local",true,base,sin(1),new DebuffType("EXTRA","fixture:extra",2));
        attempt("duplicate",false,base,sin(1),new DebuffType("ALIAS",REQUIRED,2));
        attempt("bad ordinal",false,base,sin(7));
        DebuffType.current=new DebuffType[]{base,sin(1)};
        for(int iteration=0;iteration<500;iteration++)DebuffSnapshot.bind(contract,List.of());
        ForgeRegistries.lookups=ForgeRegistries.keyReads=0;
        long start=System.nanoTime();
        for(int iteration=0;iteration<5000;iteration++)DebuffSnapshot.bind(contract,List.of());
        System.out.println("bind5000 ns="+(System.nanoTime()-start)+" reads="+ForgeRegistries.keyReads+" lookups="+ForgeRegistries.lookups);
        if(ForgeRegistries.keyReads!=10000||ForgeRegistries.lookups!=0)throw new AssertionError("healthy registry scans");
    }
}
