"""Release ordinal repair tests. Core enum bytecode is unchanged; game lifecycle is mocked."""
from pathlib import Path
import argparse, json, os, re, subprocess, zipfile
from core_input import GAME, PROJECT, DEFAULT_CORE, sha256_file, describe_core

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--core',type=Path,default=DEFAULT_CORE)
parser.add_argument('--candidate',type=Path)
parser.add_argument('--out',type=Path,default=PROJECT/'build/debuff-ordinal-integration')
parser.add_argument('--cases',nargs='+',default=['repair','fresh-mob','occupied-switch','live-enummap','live-enumset','duplicate-effect','native-damage','verify-rollback'])
parser.add_argument('--skip-planner',action='store_true')
parser.add_argument('--inventor',type=Path,help='Use actual InvDebuff bytecode; mocks only other inventor classes needed by injector')
parser.add_argument('--cataclysm',type=Path,help='Actual cataclysm archive; transform core with its actual DebuffTypeMixin')
parser.add_argument('--baseline-release',type=Path,help='Old candidate expected to reject the actual combined injector result')
parser.add_argument('--file-layout',choices=['zip','forge','forge-jij','forge-jij-deep'],default='zip',help='Use real Forge ModFile and mounted nested archives')
parser.add_argument('--archive-baseline',type=Path,help='0.4.2 candidate expected to reproduce empty-path FileNotFoundException')
parser.add_argument('--malformed-holder',choices=['unrelated','related','absent'],help='Unreadable class bytes recovered using a non-initializing real-holder probe')
args=parser.parse_args()
if any(',' in case for case in args.cases):
    parser.error('--cases expects space-separated scenario names, not a comma-separated list')
core=args.core.resolve(strict=True)
version=re.search(r'^mod_version=(.+)$',(PROJECT/'gradle.properties').read_text('utf-8'),re.M).group(1)
release=(args.candidate or PROJECT/f'build/libs/immortal-序衡.{version}.jar').resolve(strict=True)
out=args.out.resolve();out.mkdir(parents=True,exist_ok=True)
src=out/'fixture-src';classes=out/'fixture-classes';classes.mkdir(exist_ok=True)
profile=json.loads((GAME/(GAME.name+'.json')).read_text('utf-8'))
libraries=GAME.parents[1]/'libraries'
jars=[libraries/e['downloads']['artifact']['path'] for e in profile['libraries'] if e.get('downloads',{}).get('artifact',{}).get('path') and (libraries/e['downloads']['artifact']['path']).exists()]
forge=libraries/'net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar'
jars.insert(0,libraries/'net/minecraftforge/fmlcore/1.20.1-47.4.23/fmlcore-1.20.1-47.4.23.jar')
with zipfile.ZipFile(core) as jar:
    for name in ['com/tearhpi/immortal/effect/DebuffType.class','com/tearhpi/immortal/effect/HudMarks.class']:
        target=classes/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(jar.read(name))
names='BURNING SLOW IMPRISONED ANNIHILATION EROSION GRIEVOUS_WOUND SILENCE LEVITATION NIGHTMARE WEAKNESS EXPOSED PLUNDER MOMENTUM YIN_YANG FRAGILITY BLEEDING CHILL FROZEN CURSE DISINTEGRATION TEAR_MARK HUNT_MARK'.split()
stubs={
 'com.immortaladdon.orderguard.OrderGuardMod':'public class OrderGuardMod {public static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger("fixture");}',
 'net.minecraft.resources.ResourceLocation':'''public record ResourceLocation(String id) {
 public ResourceLocation(String ns,String path){this(ns+":"+path);}public String toString(){return id;}
 public String m_135827_(){return id.split(":",2)[0];} public String m_135815_(){return id.split(":",2)[1];}
 public static ResourceLocation fromNamespaceAndPath(String ns,String path){return new ResourceLocation(ns,path);}}''',
 'net.minecraft.world.effect.MobEffect':'public record MobEffect(String id) {}',
 'net.minecraft.world.level.Level':'public class Level {public boolean f_46443_;}',
 'net.minecraft.world.entity.LivingEntity':'public class LivingEntity {public net.minecraft.world.level.Level m_9236_(){return null;}}',
 'net.minecraft.world.entity.Mob':'''public class Mob extends LivingEntity implements com.immortaladdon.orderguard.debuff.HudAccess {
 public static final com.tearhpi.immortal.effect.DebuffType[] IMMORTAL_DEBUFF_TYPES=com.tearhpi.immortal.effect.DebuffType.values();
 public static final String[] IMMORTAL_DEBUFF_LEVEL_KEYS=java.util.stream.IntStream.range(0,IMMORTAL_DEBUFF_TYPES.length).mapToObj(i->"L"+i).toArray(String[]::new);
 public net.minecraft.nbt.CompoundTag orderguard$hudData(){return null;} }''',
 'net.minecraft.nbt.CompoundTag':'public class CompoundTag {}',
 'net.minecraft.server.MinecraftServer':'public class MinecraftServer {public void halt(boolean wait){}}',
 'net.minecraftforge.registries.RegistryObject':'''public class RegistryObject<T> {private final T value; public RegistryObject(T v){value=v;} public T get(){return value;}
 public net.minecraft.resources.ResourceLocation getId(){return new net.minecraft.resources.ResourceLocation(((net.minecraft.world.effect.MobEffect)value).id());}}''',
 'net.minecraftforge.registries.IForgeRegistry':'public interface IForgeRegistry<T> {net.minecraft.resources.ResourceLocation getKey(T value);}',
 'net.minecraftforge.registries.ForgeRegistries':'''public class ForgeRegistries {public static boolean failAfterRepair;
 public static final IForgeRegistry<net.minecraft.world.effect.MobEffect> MOB_EFFECTS=e->{
 if(failAfterRepair && e.id().equals("fixture:parse") && com.tearhpi.immortal.effect.DebuffType.values()[20].ordinal()==20)throw new IllegalStateException("injected final validation failure");
 return new net.minecraft.resources.ResourceLocation(e.id());};}''',
 'com.tearhpi.immortal.effect.ModMobEffects':'public class ModMobEffects {\n'+''.join(f'public static final net.minecraftforge.registries.RegistryObject<net.minecraft.world.effect.MobEffect> {n}=new net.minecraftforge.registries.RegistryObject<>(new net.minecraft.world.effect.MobEffect("immortal:{n.lower()}"));\n' for n in names)+'}',
 'com.tearhpi.immortal.event.mob_name.ExtraMobNameTag':'''public class ExtraMobNameTag {
 public static com.tearhpi.immortal.effect.DebuffType[] DEBUFFS=com.tearhpi.immortal.effect.DebuffType.values();
 public static int ICONS=DEBUFFS.length+2;public static net.minecraft.resources.ResourceLocation[] DEBUFF_TEXTURES=new net.minecraft.resources.ResourceLocation[ICONS];}''',
 'com.immortaladdon.inventor2.Inventor2':'public class Inventor2 {public static final org.slf4j.Logger LOGGER=org.slf4j.LoggerFactory.getLogger("inventor-fixture");}',
 'com.immortaladdon.inventor2.InvParse':'public class InvParse {public static final net.minecraftforge.registries.RegistryObject<net.minecraft.world.effect.MobEffect> PARSE=new net.minecraftforge.registries.RegistryObject<>(new net.minecraft.world.effect.MobEffect("inventor2:parse"));}',
 'com.immortaldlc.cataclysm.DlcCataclysm':'public class DlcCataclysm {public static final org.slf4j.Logger LOGGER=org.slf4j.LoggerFactory.getLogger("cataclysm-fixture");}',
 'com.immortaldlc.cataclysm.effect.CataclysmEffects':'public class CataclysmEffects {public static final net.minecraftforge.registries.RegistryObject<net.minecraft.world.effect.MobEffect> BLAZING_BRAND=new net.minecraftforge.registries.RegistryObject<>(new net.minecraft.world.effect.MobEffect("immortal_dlc_cataclysm:blazing_brand"));}',
}
if args.inventor:
    with zipfile.ZipFile(args.inventor) as jar:
        name='com/immortaladdon/inventor2/InvDebuff.class';target=classes/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(jar.read(name))
else:stubs['com.immortaladdon.inventor2.InvDebuff']='public class InvDebuff {public static com.tearhpi.immortal.effect.DebuffType PARSE;public static void inject(){throw new AssertionError("missing actual inventor input");}}'
sources=[]
for full,body in stubs.items():
    target=src/(full.replace('.','/')+'.java');target.parent.mkdir(parents=True,exist_ok=True)
    target.write_text('package '+full.rsplit('.',1)[0]+';\n'+body,encoding='utf-8');sources.append(target)
cp=os.pathsep.join(map(str,dict.fromkeys([classes,release,forge,*jars])))
if args.cataclysm:cp+=os.pathsep+str(args.cataclysm.resolve())
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8',PYTHONIOENCODING='utf-8')
report={'status':'FAIL','candidate':str(release),'candidateSha256':sha256_file(release),'core':describe_core(core,require_supported=True),'scope':'offline release entry + unchanged core enum; mock game lifecycle, no native Forge startup','steps':[]}
report['fileLayout']=args.file_layout
if args.archive_baseline:report.update(archiveBaseline=str(args.archive_baseline.resolve()),archiveBaselineSha256=sha256_file(args.archive_baseline))
if args.inventor:report.update(inventor=str(args.inventor.resolve()),inventorSha256=sha256_file(args.inventor),valuesTailScope='synthetic hypothesis; actual cataclysm Mixin unavailable')
if args.cataclysm:report.update(cataclysm=str(args.cataclysm.resolve()),cataclysmSha256=sha256_file(args.cataclysm),scope='offline release entry + actual core transformed by actual cataclysm Mixin; actual inventor injector; mock game lifecycle, no native Forge startup',valuesTailScope='actual cataclysm DebuffTypeMixin, actual Mixin transformer; game lifecycle and six career raw appends remain fixtures')
if args.baseline_release:report.update(baselineRelease=str(args.baseline_release.resolve()),baselineReleaseSha256=sha256_file(args.baseline_release))
def run(label,cmd):
    r=subprocess.run(cmd,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,encoding='utf-8',errors='replace')
    (out/(label+'.log')).write_text(r.stdout,encoding='utf-8');print(label, 'PASS' if r.returncode==0 else 'FAIL',flush=True)
    report['steps'].append({'step':label,'status':'PASS' if r.returncode==0 else 'FAIL','returncode':r.returncode})
    if r.returncode:print(r.stdout,flush=True);r.check_returncode()
try:
    params=['-encoding','UTF-8','-proc:none','-cp',cp,'-d',str(classes),*map(str,sources),*[str(PROJECT/'tools'/name) for name in ['DebuffOrdinalHarness.java','DebuffRepairIntegration.java','InventorDebuffHarness.java','PrepareDebuffValuesFixture.java','CataclysmDebuffTransformer.java','SelfMixinHarness.java']]]
    arg=out/'javac.args';arg.write_text('\n'.join('"'+p.replace('\\','/')+'"' for p in params),encoding='utf-8')
    run('compile',['D:/java17/bin/javac.exe','@'+str(arg)])
    fixture=out/'cache-fixtures.jar'
    nested=args.file_layout.startswith('forge-jij')
    def metadata(modid):
        return f'modLoader="javafml"\nloaderVersion="[47,)"\nlicense="MIT"\n[[mods]]\nmodId="{modid}"\nversion="1.0"\ndisplayName="Cache test"\n'
    with zipfile.ZipFile(fixture,'w',zipfile.ZIP_DEFLATED) as jar:
        jar.writestr('META-INF/mods.toml',metadata('cachefixture'))
        for path in classes.rglob('DebuffRepairIntegration*.class'):
            if path.name=='DebuffRepairIntegration$UnmarkedCollections.class' and b'com/tearhpi/immortal/effect/DebuffType' in path.read_bytes():raise RuntimeError('Unmarked raw-cache fixture unexpectedly refers to DebuffType')
            if not nested or not any(s in path.name for s in ['$OccupiedSwitch','$CollectionsCache']):
                if args.malformed_holder=='unrelated' and path.name=='DebuffRepairIntegration$UnrelatedCache.class':
                    jar.writestr(path.relative_to(classes).as_posix(),b'invalid com/tearhpi/immortal/effect/DebuffType java/util/EnumMap')
                else:jar.write(path,path.relative_to(classes).as_posix())
        if args.malformed_holder=='absent':jar.writestr('absent/Unused.class',b'invalid com/tearhpi/immortal/effect/DebuffType java/util/EnumMap')
    if nested:
        with zipfile.ZipFile(out/'cache-fixtures-second.jar','w',zipfile.ZIP_DEFLATED) as jar:
            jar.writestr('META-INF/mods.toml',metadata('cachefixturesecond'))
            for path in classes.rglob('DebuffRepairIntegration*.class'):
                if any(s in path.name for s in ['$OccupiedSwitch','$CollectionsCache']):
                    if args.malformed_holder=='related' and path.name=='DebuffRepairIntegration$CollectionsCache.class':jar.writestr(path.relative_to(classes).as_posix(),b'invalid com/tearhpi/immortal/effect/DebuffType java/util/EnumMap')
                    else:jar.write(path,path.relative_to(classes).as_posix())
    tail=out/'values-tail';enum='com/tearhpi/immortal/effect/DebuffType.class'
    if 'inventor-values-tail' in args.cases:run('prepare-values-tail',['D:/java17/bin/java.exe','-cp',cp,'PrepareDebuffValuesFixture',str(classes/enum),str(tail/enum)])
    transformed=out/'actual-cataclysm'
    if args.cataclysm:
        config={'required':True,'minVersion':'0.8','package':'com.immortaldlc.cataclysm.mixin','compatibilityLevel':'JAVA_17','refmap':'immortal_dlc_cataclysm.refmap.json','mixins':['DebuffTypeMixin'],'injectors':{'defaultRequire':1}}
        (classes/'audit-cataclysm-debuff.json').write_text(json.dumps(config))
        run('actual-cataclysm-mixin',['D:/java17/bin/java.exe','-cp',cp,'CataclysmDebuffTransformer',str(transformed)])
    for java in [17,21]:
        base=[f'D:/java{java}/bin/java.exe',f'-Dordinal.fileLayout={args.file_layout}','--add-opens','java.base/java.lang.invoke=ALL-UNNAMED','--add-exports','java.base/sun.security.util=ALL-UNNAMED','-cp',cp]
        if not args.skip_planner:run(f'planner-java{java}',base+['com.immortaladdon.orderguard.debuff.DebuffOrdinalHarness'])
        for case in args.cases:
            command=base.copy()
            if case=='inventor-values-tail':command[-1]=str(tail)+os.pathsep+cp
            if case=='inventor-actual-cataclysm':
                if not args.cataclysm:raise ValueError('actual cataclysm case requires --cataclysm')
                command[-1]=str(transformed)+os.pathsep+cp
            harness=['com.immortaladdon.orderguard.debuff.DebuffRepairIntegration',case,str(core),str(fixture),*([str(args.inventor.resolve())] if args.inventor else []),*([str(args.cataclysm.resolve())] if args.cataclysm else [])]
            if args.baseline_release and case=='inventor-actual-cataclysm':
                old=command.copy();old[-1]=old[-1].replace(str(release),str(args.baseline_release.resolve()));old.insert(1,'-Dordinal.expectOldRejection=true')
                run(f'baseline-actual-cataclysm-java{java}',old+harness)
            if args.archive_baseline and case in ['repair','inventor-actual-cataclysm']:
                if not nested:raise ValueError('archive baseline requires nested file layout')
                old=command.copy();old[-1]=old[-1].replace(str(release),str(args.archive_baseline.resolve()));old.insert(1,'-Dordinal.expectArchiveFailure=true')
                run(f'archive-baseline-{case}-java{java}',old+harness)
            run(f'{case}-java{java}',command+harness)
    if sha256_file(release)!=report['candidateSha256'] or sha256_file(core)!=report['core']['sha256']:raise RuntimeError('Inputs changed during tests')
    report['status']='PASS'
finally:(out/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
