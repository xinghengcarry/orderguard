package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import com.immortaladdon.inventor2.InvDebuff;
import com.tearhpi.immortal.effect.DebuffType;
import com.tearhpi.immortal.event.mob_name.ExtraMobNameTag;
import java.util.*;

/** Runs the user-supplied InvDebuff.class unchanged. The optional values tail is a
 * synthetic hypothesis, NOT the unavailable cataclysm Mixin implementation. */
public final class InventorDebuffHarness {
    static DebuffType virtualTail;
    public static DebuffType[] expose(DebuffType[] raw) {
        if(virtualTail==null)return raw;
        DebuffType[] out=Arrays.copyOf(raw,raw.length+1);out[raw.length]=virtualTail;return out;
    }
    static void check(boolean ok,String message){DebuffRepairIntegration.check(ok,message);}
    static DebuffType[] raw(){return (DebuffType[])Reflect.getStatic(DebuffType.class,"$VALUES");}
    static void appendRaw(String name)throws Exception {
        var before=raw();var after=Arrays.copyOf(before,before.length+1);
        after[before.length]=DebuffRepairIntegration.extension(name,before.length,"fixture:"+name.toLowerCase(Locale.ROOT));
        check(Reflect.putStatic(DebuffType.class,"$VALUES",after),"publish career-style raw append");
    }
    static void run(String mode)throws Exception {
        boolean actual=mode.equals("inventor-actual-cataclysm");
        boolean shadow=mode.equals("inventor-values-tail")||actual;
        check(raw().length==20,"actual raw native count");
        if(shadow&&!actual)virtualTail=DebuffRepairIntegration.extension("VIRTUAL_TAIL",20,"fixture:virtual_tail");
        check(DebuffType.values().length==(shadow?21:20),"public view before inventor");
        if(actual)check(DebuffType.values()[20].name().equals("BLAZING_BRAND"),"actual cataclysm creates brand");
        InvDebuff.inject(); // actual provided bytecode, no modifications
        DebuffType parse=InvDebuff.PARSE;
        check(parse!=null&&raw()[20]==parse,"real inventor writes raw position 20");
        check(parse.ordinal()==(shadow?21:20),"real inventor takes public count for ordinal");
        check(parse.effect().id().equals("inventor2:parse")&&parse.maxLevel()==7&&parse.isLeveled(),"real inventor semantics");
        check(!Arrays.asList(ExtraMobNameTag.DEBUFFS).contains(parse),"real inventor removes own core icon for custom renderer");
        Object texturePair=ExtraMobNameTag.DEBUFF_TEXTURES;
        Object iconTypes=ExtraMobNameTag.DEBUFFS;
        for(String name:new String[]{"THUNDER","DISSOLUTION","BONE_EROSION","DATA_DECONSTRUCTION","COMPUTE_EROSION","LOGIC_BREAK"})appendRaw(name);
        check(raw().length==27&&DebuffType.values().length==(shadow?28:27),"raw/public counts reproduce hypothesis");
        if(shadow)check(parse.ordinal()==21&&raw()[21].ordinal()==21,"21/21 collision from real injector without concurrency");
        var patch=InvDebuff.class.getDeclaredMethod("patchMobSyncSnapshot");patch.setAccessible(true);patch.invoke(null);
        System.out.println("BEFORE raw="+raw().length+" values="+DebuffType.values().length+" PARSE="+parse.ordinal()+" THUNDER="+raw()[21].ordinal());
        if(Boolean.getBoolean("ordinal.expectOldRejection")) {
            try{DebuffSafety.validateLocal();throw new AssertionError("Expected original ordinal error");}
            catch(IllegalStateException expected){check(expected.toString().contains("Debuff ordinal/index damaged at 20"),"same original failure: "+expected);}
            System.out.println("BASELINE REPRODUCED: Debuff ordinal/index damaged at 20; actual inventor + actual cataclysm Mixin");return;
        }
        DebuffType[] before=DebuffType.values();
        DebuffSafety.validateLocal();
        for(int i=0;i<before.length;i++)check(DebuffType.values()[i]==before[i]&&before[i].ordinal()==i,"all identities and positions preserved, unique ordinal");
        check(parse==InvDebuff.PARSE&&parse.ordinal()==20,"real injector reference sees repaired ordinal");
        check(ExtraMobNameTag.DEBUFFS==iconTypes&&ExtraMobNameTag.DEBUFF_TEXTURES==texturePair,"repair preserves inventor paired HUD arrays");
        check(DebuffSnapshot.capture().index(parse)!=DebuffSnapshot.capture().index(raw()[21]),"distinct wire IDs after real injection");
        InvDebuff.inject();check(InvDebuff.PARSE==parse&&parse.ordinal()==20,"repeat real injector keeps existing identity");
        if(actual)for(int i=0;i<10;i++)check(DebuffType.values()[27].ordinal()==27&&DebuffType.values()[27]==before[27],"actual cataclysm keeps repaired brand identity and ordinal");
        DebuffSafety.validateLocal();
        System.out.println("INVENTOR INTEGRATION PASS "+mode+": "+DebuffRepairIntegration.checks+" assertions; actual InvDebuff bytecode; synthetic lifecycle"+(actual?"; actual cataclysm Mixin":shadow?" and synthetic values tail, not actual cataclysm":""));
    }
}
