package com.immortaladdon.orderguard.debuff;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.mixin.extensibility.*;

/** Runs after Mixin has merged the core handlers; never targets a Mixin class as a normal class. */
public final class HudAdapterPlugin implements IMixinConfigPlugin, Opcodes {
    private static final String HELPER="com/immortaladdon/orderguard/debuff/DebuffHud";
    private static final org.apache.logging.log4j.Logger LOG=org.apache.logging.log4j.LogManager.getLogger("OrderGuard/HUD");
    private record Resource(byte[] bytes,String source) {}
    public void onLoad(String pkg) {
        String context="plugin="+getClass().getProtectionDomain().getCodeSource();
        try {
            var rawManifest=resource("orderguard","data/orderguard/hud-hotfix1.json");
            var contractManifest=resource("orderguard","data/orderguard/hud-public13-contract.json");
            context+=" rawManifest="+rawManifest.source()+" contractManifest="+contractManifest.source();
            var hashes=JsonParser.parseString(new String(rawManifest.bytes(),StandardCharsets.UTF_8)).getAsJsonObject();
            var document=JsonParser.parseString(new String(contractManifest.bytes(),StandardCharsets.UTF_8)).getAsJsonObject();
            if(document.get("schema").getAsInt()!=1)throw new IllegalStateException("Unsupported HUD contract schema");
            var contracts=document.getAsJsonObject("classes");
            var required=new HashSet<>(HudBytecodeContract.CLASSES);
            if(!hashes.keySet().equals(required)||!contracts.keySet().equals(required))
                throw new IllegalStateException("Incomplete HUD compatibility manifest");
            int relaxed=0;
            for(String entry:HudBytecodeContract.CLASSES) {
                Resource raw=resource("immortal",entry);
                String actual=HudBytecodeContract.sha256(raw.bytes()),expected=hashes.get(entry).getAsString();
                String detail="entry="+entry+" source="+raw.source()+" actual="+actual+" expected="+expected;
                context+="\n"+detail;
                if(actual.equals(expected))continue;
                var wanted=new TreeMap<String,String>();
                contracts.getAsJsonObject(entry).entrySet().forEach(e->wanted.put(e.getKey(),e.getValue().getAsString()));
                if(!wanted.containsKey("class")||wanted.size()<2||wanted.values().stream().anyMatch(v->!v.matches("[0-9a-f]{64}")))
                    throw new IllegalStateException("Invalid HUD bytecode contract: "+entry);
                var differences=HudBytecodeContract.differences(wanted,HudBytecodeContract.fingerprint(entry,raw.bytes()));
                if(!differences.isEmpty())throw new IllegalStateException("HUD contract incompatible: "+detail+" differences="+differences);
                relaxed++;
                LOG.warn("[OGHUD-COMPAT] BYTECODE_EQUIVALENT: {}",detail);
            }
            LOG.info("[OGHUD-COMPAT] PASS: {} exact, {} bytecode-equivalent; {}",required.size()-relaxed,relaxed,context);
        } catch(Exception failure) {
            LOG.error("[OGHUD-COMPAT] REJECT: {}",context,failure);
            throw new org.spongepowered.asm.mixin.throwables.MixinError("序衡 HUD 适配校验未通过；详见 [OGHUD-COMPAT] 的具体原因、资源路径、哈希及差异成员",failure);
        }
    }
    private Resource resource(String modId,String name)throws Exception {
        var loaded=net.minecraftforge.fml.loading.LoadingModList.get();
        if(loaded!=null) {
            var info=loaded.getModFileById(modId);
            if(info==null)throw new IllegalStateException("Forge did not provide the actual "+modId+" file");
            var path=info.getFile().findResource(name.split("/"));
            return new Resource(java.nio.file.Files.readAllBytes(path),path.toUri().toString());
        }
        // Offline transformer fixture has no Forge loading list. Production never uses this branch.
        var url=Objects.requireNonNull(getClass().getResource("/"+name),"Missing raw resource "+name);
        try(var input=url.openStream()){return new Resource(input.readAllBytes(),url.toString());}
    }
    public String getRefMapperConfig(){return null;}
    public boolean shouldApplyMixin(String target,String mixin){return true;}
    public void acceptTargets(Set<String> own,Set<String> others){}
    public List<String> getMixins(){return null;}
    public void preApply(String target,ClassNode node,String mixin,IMixinInfo info){}
    public void postApply(String target,ClassNode node,String mixin,IMixinInfo info) {
        if(!mixin.endsWith("HudMobAdapterMixin"))return;
        MethodNode sync=one(node,"immortal$syncDebuffHudData","(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",true);
        String field=null, getter=null, dataOwner=null, dataDesc=null;
        for(var ins:sync.instructions) {
            if(ins instanceof FieldInsnNode f && f.getOpcode()==GETSTATIC && f.name.contains("IMMORTAL_DEBUFF_HUD")) {
                if(field!=null&&!field.equals(f.name))throw new IllegalStateException("Ambiguous HUD field"); field=f.name;
            }
            if(ins instanceof MethodInsnNode c && c.desc.equals("()Lnet/minecraft/network/syncher/SynchedEntityData;")) {
                getter=c.name; dataOwner=c.owner; dataDesc=c.desc;
            }
        }
        if(field==null||getter==null)throw new IllegalStateException("Core HUD merged handler shape changed");
        int callers=0;
        for(var m:node.methods)for(var ins:m.instructions)if(ins instanceof MethodInsnNode c && c.owner.equals(node.name)&&c.name.equals(sync.name))callers++;
        if(callers!=1)throw new IllegalStateException("Expected exactly one core HUD producer call, got "+callers);
        String accessorDesc="Lnet/minecraft/network/syncher/EntityDataAccessor;";
        reset(sync);sync.instructions.add(new VarInsnNode(ALOAD,0));
        sync.instructions.add(new FieldInsnNode(GETSTATIC,node.name,field,accessorDesc));
        sync.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,"sync","(Lnet/minecraft/world/entity/Mob;"+accessorDesc+")V",false));
        sync.instructions.add(new InsnNode(RETURN));sync.maxStack=2;sync.maxLocals=2;
        for(String name:List.of("immortal$hasSyncedDebuff","immortal$getSyncedDebuffLevel","immortal$getSyncedDebuffMask")) {
            boolean mask=name.endsWith("Mask"), has=name.contains("hasSynced");
            String args=mask?"":"Lcom/tearhpi/immortal/effect/DebuffType;";
            MethodNode m=one(node,name,"("+args+")"+(has?"Z":"I"),false);reset(m);
            m.instructions.add(new VarInsnNode(ALOAD,0));
            if(!mask)m.instructions.add(new VarInsnNode(ALOAD,1));
            m.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,mask?"mask":has?"has":"level","(Lnet/minecraft/world/entity/Mob;"+args+")"+(has?"Z":"I"),false));
            m.instructions.add(new InsnNode(IRETURN));m.maxStack=2;m.maxLocals=mask?1:2;
        }
        node.interfaces.add("com/immortaladdon/orderguard/debuff/HudAccess");
        MethodNode read=new MethodNode(ACC_PUBLIC,"orderguard$hudData","()Lnet/minecraft/nbt/CompoundTag;",null,null);
        read.instructions.add(new VarInsnNode(ALOAD,0));
        read.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,dataOwner,getter,dataDesc,false));
        read.instructions.add(new FieldInsnNode(GETSTATIC,node.name,field,accessorDesc));
        read.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,"read","(Lnet/minecraft/network/syncher/SynchedEntityData;"+accessorDesc+")Lnet/minecraft/nbt/CompoundTag;",false));
        read.instructions.add(new InsnNode(ARETURN));read.maxStack=2;read.maxLocals=1;node.methods.add(read);
    }
    private static MethodNode one(ClassNode node,String name,String desc,boolean renamed) {
        var matches=node.methods.stream().filter(m->(renamed?m.name.endsWith(name):m.name.equals(name))&&m.desc.equals(desc)).toList();
        if(matches.size()!=1)throw new IllegalStateException("Missing/ambiguous merged HUD method: "+name);
        MethodNode m=matches.get(0);
        if(m.visibleAnnotations==null||m.visibleAnnotations.stream().noneMatch(a->a.desc.equals("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;")&&a.values.contains("com.tearhpi.immortal.mixin.MobMixin")))
            throw new IllegalStateException("HUD method has unexpected owner: "+name);
        return m;
    }
    private static void reset(MethodNode m) { m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();m.visibleLocalVariableAnnotations=null;m.invisibleLocalVariableAnnotations=null; }
}
