package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.DebuffType;
import java.lang.reflect.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import cpw.mods.jarhandling.SecureJar;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.VersionInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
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
    @SuppressWarnings("rawtypes")
    public static final class UnmarkedCollections {
        public static EnumMap map;
        public static EnumSet set;
    }
    public static final class UnrelatedCache {
        enum Other { A }
        public static final EnumMap<Other,String> map=new EnumMap<>(Other.class);
        static DebuffType marker;
    }
    public static final class Dormant {
        public static EnumMap<DebuffType,String> map;
        static {System.setProperty("ordinal.fixture.initialized","yes");if(true)throw new AssertionError("scanner initialized dormant holder");}
    }
    static IModFileInfo forgeFile(Path path,int depth,List<FileSystem> opened)throws Exception {
        Path input=path;
        String entry="META-INF/jarjar/inner.jar";
        for(int n=0;n<depth;n++) {
            Path outer=path.resolveSibling(path.getFileName()+"-外层 "+n+".jar");
            try(var jar=new JarOutputStream(Files.newOutputStream(outer))) {
                jar.putNextEntry(new JarEntry(entry));Files.copy(input,jar);jar.closeEntry();
            }
            input=outer;
        }
        SecureJar jar=SecureJar.from(input);opened.add(jar.getRootPath().getFileSystem());
        for(int n=0;n<depth;n++) {
            Path nested=jar.getPath(entry);
            URI uri=new URI("jij:"+nested.toAbsolutePath().toUri().getRawSchemeSpecificPart()).normalize();
            FileSystem fs=FileSystems.newFileSystem(uri,Map.of("packagePath",nested));opened.add(fs);
            jar=SecureJar.from(fs.getPath("/"));opened.add(jar.getRootPath().getFileSystem());
        }
        ModFile file=new ModFile(jar,null,ModFileParser::modsTomlParser);
        if(depth>0) {
            check(file.getFilePath().toString().isEmpty(),"real nested primary path empty");
            check(Files.isRegularFile(file.getFilePath()),"reproduces old regular-file precheck");
            check(file.getFilePath().getFileSystem().provider().getScheme().equals("jij"),"actual jij provider");
        }
        return file.getModFileInfo();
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
            String layout=System.getProperty("ordinal.fileLayout","zip");
            if(!layout.equals("zip")) {
                Field version=FMLLoader.class.getDeclaredField("versionInfo");version.setAccessible(true);
                version.set(null,new VersionInfo("47.4.23","1.20.1","20230612.114412","net.minecraftforge"));
            }
            List<IModFileInfo> files=new ArrayList<>();Map<String,IModFileInfo> byId=new HashMap<>();
            for(int i=1;i<args.length;i++) {
                if(!layout.equals("zip")) {
                    int depth=i==2&&layout.startsWith("forge-jij")?(layout.endsWith("deep")?2:1):0;
                    var info=forgeFile(Path.of(args[i]),depth,opened);files.add(info);
                    if(i==1)byId.put("immortal",info);
                    if(depth>0) {
                        var second=forgeFile(Path.of(args[i]).resolveSibling("cache-fixtures-second.jar"),depth,opened);
                        check(!info.getFile().findResource("").toUri().equals(second.getFile().findResource("").toUri()),"empty primary strings still have distinct resource URIs");
                        files.add(second);
                    }
                    continue;
                }
                Path path=Path.of(args[i]);FileSystem fs=FileSystems.newFileSystem(path);opened.add(fs);
                IModFile file=(IModFile)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFile.class},(p,m,a)->switch(m.getName()) {
                    case "findResource"->fs.getPath("/",(String[])a[0]);case "getFilePath"->path;case "getFileName"->path.getFileName().toString();
                    case "toString"->path.toString();default->throw new UnsupportedOperationException(m.toString());});
                IModFileInfo info=(IModFileInfo)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFileInfo.class},(p,m,a)->switch(m.getName()) {
                    case "getFile"->file;case "getMods"->List.of();case "toString"->path.toString();default->throw new UnsupportedOperationException(m.toString());});
                files.add(info);if(i==1)byId.put("immortal",info);
            }
            if(args[0].equals("missing-root")) {
                Path missing=Path.of(args[2]).resolveSibling("missing-cache-resource-root");
                check(!Files.exists(missing),"missing-root fixture is absent");
                IModFile file=(IModFile)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFile.class},(p,m,a)->switch(m.getName()) {
                    case "findResource"->missing;case "getFileName"->"unreadable-cache.jar";
                    default->throw new UnsupportedOperationException(m.toString());});
                IModFileInfo info=(IModFileInfo)Proxy.newProxyInstance(DebuffRepairIntegration.class.getClassLoader(),new Class[]{IModFileInfo.class},(p,m,a)->switch(m.getName()) {
                    case "getFile"->file;default->throw new UnsupportedOperationException(m.toString());});
                files.add(info);
            }
            ModList mods=(ModList)unsafe.allocateInstance(ModList.class);
            put(mods,"fileById",byId);put(mods,"modFiles",files);put(mods,"sortedList",List.of());put(mods,"indexedMods",Map.of());put(mods,"mods",List.of());
            Field singleton=ModList.class.getDeclaredField("INSTANCE");singleton.setAccessible(true);singleton.set(null,mods);
            try {
                if(args[0].startsWith("inventor-"))InventorDebuffHarness.run(args[0]);else run(args[0]);
                if(Boolean.getBoolean("ordinal.expectArchiveFailure"))throw new AssertionError("Old archive scan unexpectedly passed");
            } catch(IllegalStateException failure) {
                if(!Boolean.getBoolean("ordinal.expectArchiveFailure"))throw failure;
                check(failure.getMessage().equals("Debuff cache audit failed"),"original audit failure");
                check(failure.getCause() instanceof java.io.FileNotFoundException,"original empty file failure");
                check(DebuffType.values()[20].ordinal()==21,"old scan failed before ordinal write");
                System.out.println("BASELINE ARCHIVE FAILURE REPRODUCED: "+failure+" caused by "+failure.getCause());
            }
            for(var info:files)if(!info.getFile().getFileName().equals("unreadable-cache.jar"))
                check(Files.exists(info.getFile().findResource("")),"scanner retains Forge-owned file system");
            System.out.println("FILE LAYOUT PASS "+layout+": "+checks+" total assertions");
        }finally{Collections.reverse(opened);for(var fs:opened)if(fs.isOpen())fs.close();}
    }
    static void run(String mode)throws Exception {
        DebuffType[] nativeValues=DebuffType.values();check(nativeValues.length==20,"actual core native count");
        UnrelatedCache.map.put(UnrelatedCache.Other.A,"untouched");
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
            case "occupied-switch" -> {OccupiedSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType=new int[22];OccupiedSwitch.$SwitchMap$com$tearhpi$immortal$effect$DebuffType[21]=7;rejection="ambiguous old ordinal";}
            case "live-enummap" -> {Reflect.clearEnumCaches(DebuffType.class);CollectionsCache.map=new EnumMap<>(DebuffType.class);CollectionsCache.map.put(thunder,"kept");rejection="ambiguous old ordinal";}
            case "live-enumset" -> {Reflect.clearEnumCaches(DebuffType.class);CollectionsCache.set=EnumSet.of(thunder);rejection="ambiguous old ordinal";}
            case "empty-collections" -> {CollectionsCache.map=new EnumMap<>(DebuffType.class);CollectionsCache.set=EnumSet.noneOf(DebuffType.class);}
            case "native-collections" -> {CollectionsCache.map=new EnumMap<>(DebuffType.class);CollectionsCache.map.put(nativeValues[0],"kept");CollectionsCache.set=EnumSet.of(nativeValues[1]);}
            case "unmarked-collections" -> {UnmarkedCollections.map=new EnumMap<>(DebuffType.class);UnmarkedCollections.map.put(nativeValues[0],"kept");UnmarkedCollections.set=EnumSet.of(nativeValues[1]);}
            case "unmarked-ambiguous" -> {Reflect.clearEnumCaches(DebuffType.class);UnmarkedCollections.map=new EnumMap<>(DebuffType.class);UnmarkedCollections.map.put(thunder,"kept");rejection="ambiguous old ordinal";}
            case "duplicate-effect" -> rejection="Undeclared debuff alias";
            case "native-damage" -> {Reflect.setOrdinal(nativeValues[0],1);rejection="native segment changed";}
            case "verify-rollback" -> {net.minecraftforge.registries.ForgeRegistries.failAfterRepair=true;rejection="injected final validation failure";}
            case "missing-root" -> rejection="Mod resource root unavailable";
        }
        if(rejection!=null) {
            try{DebuffSafety.validateLocal();throw new AssertionError("Expected rejection "+mode);}
            catch(IllegalArgumentException|IllegalStateException expected){
                check(expected.toString().contains(rejection),"specific rejection: "+expected);
                if(mode.equals("missing-root"))check(expected.toString().contains("mod=unreadable-cache.jar root=file:")
                        &&expected.toString().contains("provider=file entry=<root>"),"file failure includes source URI and resource entry");
            }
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
            if(mode.equals("empty-collections")||mode.equals("native-collections")) {
                check(Reflect.getReferenceField(CollectionsCache.map,"keyUniverse") instanceof Object[] u&&u.length==22,"map universe grown");
                check(Reflect.getReferenceField(CollectionsCache.set,"universe") instanceof Object[] u&&u.length==22,"set universe grown");
                if(mode.equals("native-collections")){check(CollectionsCache.map.get(nativeValues[0]).equals("kept"),"map value kept");check(CollectionsCache.set.contains(nativeValues[1]),"set identity kept");}
                CollectionsCache.map.put(parse,"new");CollectionsCache.set.add(parse);
                check(CollectionsCache.map.get(parse).equals("new")&&CollectionsCache.set.contains(parse),"grown caches accept repaired extension");
            }
            if(mode.equals("unmarked-collections")) {
                check(UnmarkedCollections.map.get(nativeValues[0]).equals("kept")&&UnmarkedCollections.set.contains(nativeValues[1]),"unmarked collection members retained");
                UnmarkedCollections.map.put(parse,"new");UnmarkedCollections.set.add(parse);
                check(UnmarkedCollections.map.get(parse).equals("new")&&UnmarkedCollections.set.contains(parse),"unmarked grown caches accept repaired extension");
            }
        }
        check(System.getProperty("ordinal.fixture.initialized")==null,"scanner did not run dormant initializer");
        check(UnrelatedCache.map.get(UnrelatedCache.Other.A).equals("untouched"),"unrelated cache untouched");
        System.out.println("REPAIR INTEGRATION PASS "+mode+": "+checks+" assertions; actual enum, release entry, fixture game lifecycle");
    }
}
