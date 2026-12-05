package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.DebuffType;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.registries.RegistryObject;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Mob;
import sun.misc.Unsafe;

/** Real release entry point + unchanged core enum/HudMarks bytecode.
 * Registry/effect/Mob lifecycle is a fixture, not native Forge startup. */
public final class DebuffRepairIntegration {
    static Unsafe unsafe;
    static int checks;
    static void check(boolean ok,String msg){checks++;if(!ok)throw new AssertionError(msg);}
    static void put(Object owner,String name,Object value)throws Exception {
        Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);field.set(owner,value);
    }
    public static final class NativeSwitch {
        public static final int[] $SwitchMap$com$tearhpi$immortal$effect$DebuffType=new int[20];
        static {$SwitchMap$com$tearhpi$immortal$effect$DebuffType[0]=4;}
        static DebuffType marker;
    }
    public static final class OccupiedSwitch {
        public static int[] $SwitchMap$com$tearhpi$immortal$effect$DebuffType;
        static DebuffType marker;
    }
    public static final class CollectionsCache {
        public static EnumMap<DebuffType,String> map;
        public static EnumSet<DebuffType> set;
    }
    public static final class Dormant {
        public static EnumMap<DebuffType,String> map;
        static {System.setProperty("ordinal.fixture.initialized","yes");if(true)throw new AssertionError("scanner initialized dormant holder");}
    }
    static DebuffType extension(String name,int ordinal,String id)throws Exception {
        DebuffType value=(DebuffType)unsafe.allocateInstance(DebuffType.class);
        check(Reflect.putReferenceField(value,"name",name),"enum name");
        check(Reflect.setOrdinal(value,ordinal),"enum ordinal");
        check(Reflect.putReferenceField(value,"effect",new RegistryObject<MobEffect>(new MobEffect(id))),"effect reference");
        Field max=DebuffType.class.getDeclaredField("maxLevel");unsafe.putInt(value,unsafe.objectFieldOffset(max),10);
        return value;
    }
    public static void main(String[] args)throws Exception {
        Field u=Unsafe.class.getDeclaredField("theUnsafe");u.setAccessible(true);unsafe=(Unsafe)u.get(null);
        List<FileSystem> opened=new ArrayList<>();
        try {
            List<IModFileInfo> files=new ArrayList<>();Map<String,IModFileInfo> byId=new HashMap<>();
            for(int i=1;i<args.length;i++) {
                Path path=Path.of(args[i]);FileSystem fs=FileSystems.newFileSystem(path);opened.add(fs);
                IModFile file=(IModFile)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFile.class},(p,m,a)->switch(m.getName()) {
                    case "findResource"->fs.getPath("/",(String[])a[0]);case "getFilePath"->path;case "getFileName"->path.getFileName().toString();
                    case "toString"->path.toString();default->throw new UnsupportedOperationException(m.toString());});
                IModFileInfo info=(IModFileInfo)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFileInfo.class},(p,m,a)->switch(m.getName()) {
                    case "getFile"->file;case "getMods"->List.of();case "toString"->path.toString();default->throw new UnsupportedOperationException(m.toString());});
                files.add(info);if(i==1)byId.put("immortal",info);
            }
            ModList mods=(ModList)unsafe.allocateInstance(ModList.class);
            put(mods,"fileById",byId);put(mods,"modFiles",files);put(mods,"sortedList",List.of());put(mods,"indexedMods",Map.of());put(mods,"mods",List.of());
            Field singleton=ModList.class.getDeclaredField("INSTANCE");singleton.setAccessible(true);singleton.set(null,mods);
            if(args[0].startsWith("inventor-"))InventorDebuffHarness.run(args[0]);else run(args[0]);
        }finally{for(var fs:opened)fs.close();}
    }
    static void run(String mode)throws Exception {
        DebuffType[] nativeValues=DebuffType.values();check(nativeValues.length==20,"actual core native count");
        // Warm stale Class enum caches and a native-only switch before DLC registration.
        check(DebuffType.class.getEnumConstants().length==20,"native enum constants cached");
        check(Enum.valueOf(DebuffType.class,"BURNING")==DebuffType.BURNING,"native enum directory cached");
        int[] nativeSwitch=NativeSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType;
        if(!mode.equals("fresh-mob"))check(Mob.IMMORTAL_DEBUFF_TYPES.length==20,"old Mob cache initialized");
        var parse=extension("PARSE",21,"fixture:parse");var thunder=extension("THUNDER",21,mode.equals("duplicate-effect")?"fixture:parse":"fixture:thunder");
        DebuffType[] values=Arrays.copyOf(nativeValues,22);values[20]=parse;values[21]=thunder;
        check(Reflect.putStatic(DebuffType.class,"$VALUES",values),"publish extended array");
        Object oldConstants=Reflect.getReferenceField(DebuffType.class,"enumConstants");
        Object oldDirectory=Reflect.getReferenceField(DebuffType.class,"enumConstantDirectory");
        Object oldMobTypes=Reflect.peekStatic(Reflect.field(Mob.class,"IMMORTAL_DEBUFF_TYPES"));
        Object oldMobKeys=Reflect.peekStatic(Reflect.field(Mob.class,"IMMORTAL_DEBUFF_LEVEL_KEYS"));
        String rejection=null;
        switch(mode) {
            case "occupied-switch" -> {OccupiedSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType=new int[22];OccupiedSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType[21]=7;rejection="occupied switch slot";}
            case "live-enummap" -> {Reflect.clearEnumCaches(DebuffType.class);CollectionsCache.map=new EnumMap<>(DebuffType.class);CollectionsCache.map.put(thunder,"kept");rejection="existing EnumMap/EnumSet";}
            case "live-enumset" -> {Reflect.clearEnumCaches(DebuffType.class);CollectionsCache.set=EnumSet.of(thunder);rejection="existing EnumMap/EnumSet";}
            case "duplicate-effect" -> rejection="Undeclared debuff alias";
            case "native-damage" -> {Reflect.setOrdinal(nativeValues[0],1);rejection="native segment changed";}
            case "verify-rollback" -> {net.minecraftforge.registries.ForgeRegistries.failAfterRepair=true;rejection="injected final validation failure";}
        }
        if(rejection!=null) {
            try{DebuffSafety.validateLocal();throw new AssertionError("Expected rejection "+mode);}
            catch(IllegalArgumentException|IllegalStateException expected){check(expected.toString().contains(rejection),"specific rejection: "+expected);}
            check(parse.ordinal()==21&&thunder.ordinal()==21,"rejected without ordinal writes");
            check(Reflect.getStatic(DebuffType.class,"$VALUES")==values,"array retained on reject");
            check(NativeSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType==nativeSwitch,"switch retained on reject");
            if(mode.equals("verify-rollback")) {
                check(Reflect.getReferenceField(DebuffType.class,"enumConstants")==oldConstants,"enum constants rollback");
                check(Reflect.getReferenceField(DebuffType.class,"enumConstantDirectory")==oldDirectory,"enum directory rollback");
                check(Reflect.peekStatic(Reflect.field(Mob.class,"IMMORTAL_DEBUFF_TYPES"))==oldMobTypes,"Mob types rollback");
                check(Reflect.peekStatic(Reflect.field(Mob.class,"IMMORTAL_DEBUFF_LEVEL_KEYS"))==oldMobKeys,"Mob keys rollback");
            }
        } else {
            DebuffSafety.validateLocal();
            check(parse.ordinal()==20&&thunder.ordinal()==21,"actual core enum repaired");
            check(Reflect.getStatic(DebuffType.class,"$VALUES")==values,"array reference unchanged");
            for(int i=0;i<values.length;i++){check(values[i].ordinal()==i,"unique ordinal");check(DebuffType.class.getEnumConstants()[i]==values[i],"enum constants refreshed");check(Enum.valueOf(DebuffType.class,values[i].name())==values[i],"valueOf refreshed");}
            check(Mob.IMMORTAL_DEBUFF_TYPES.length==22&&Mob.IMMORTAL_DEBUFF_TYPES[20]==parse,"Mob cache refreshed or initialized after repair");
            check(Mob.IMMORTAL_DEBUFF_LEVEL_KEYS[20].equals("L20")&&Mob.IMMORTAL_DEBUFF_LEVEL_KEYS[21].equals("L21"),"Mob level slots refreshed");
            check(NativeSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType.length==22&&NativeSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType[0]==4,"native switch grown with branch intact");
            var sealed=DebuffSnapshot.capture();check(sealed.index(parse)!=sealed.index(thunder),"distinct HUD wire positions");sealed.assertCurrent();
            DebuffSafety.validateLocal();check(parse.ordinal()==20,"idempotent entry");
            Reflect.setOrdinal(parse,21);
            try{DebuffSafety.validateLocal();throw new AssertionError("Late damage silently repaired");}catch(IllegalStateException expected){check(expected.toString().contains("actualOrdinal=21 expectedOrdinal=20"),"late damage detailed, not repaired");}
        }
        check(System.getProperty("ordinal.fixture.initialized")==null,"scanner did not run dormant initializer");
        System.out.println("REPAIR INTEGRATION PASS "+mode+": "+checks+" assertions; actual enum, release entry, fixture game lifecycle");
    }
}
