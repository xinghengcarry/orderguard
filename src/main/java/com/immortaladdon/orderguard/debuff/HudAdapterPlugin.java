package com.immortaladdon.orderguard.debuff;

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
        try {
            var classes=new LinkedHashMap<String,byte[]>();
            boolean client=org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().getSide()!=org.spongepowered.asm.mixin.MixinEnvironment.Side.SERVER;
            for(String entry:HudCapabilities.classes(client))classes.put(entry,resource("immortal",entry).bytes());
            HudCapabilities.check(classes,client);
            LOG.info("[OGHUD-COMPAT] CAPABILITIES_PASS: HUD fields and callable interfaces available; no core hash gate");
        } catch(Exception failure) {
            LOG.error("[OGHUD-COMPAT] UNSUPPORTED_API: {}",failure.toString());
            throw new org.spongepowered.asm.mixin.throwables.MixinError("序衡 HUD 所需接口不可用："+failure.getMessage(),failure);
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
        List<MethodNode> producers=node.methods.stream().filter(m->m.name.endsWith("immortal$syncDebuffHudData")
                &&m.desc.equals("(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V")).toList();
        if(producers.isEmpty())throw new IllegalStateException("No merged HUD producer entry");
        MethodNode sync=producers.get(0);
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
        String selectedField=field;
        if(node.fields.stream().noneMatch(f->f.name.equals(selectedField)&&f.desc.equals("Lnet/minecraft/network/syncher/EntityDataAccessor;")&&(f.access&ACC_STATIC)!=0))
            throw new IllegalStateException("HUD accessor field not present on merged Mob");
        int callers=0;
        var producerNames=new HashSet<String>();for(var p:producers)producerNames.add(p.name+p.desc);
        for(var m:node.methods)for(var ins:m.instructions)if(ins instanceof MethodInsnNode c && c.owner.equals(node.name)&&producerNames.contains(c.name+c.desc))callers++;
        if(callers<1)throw new IllegalStateException("HUD producer has no actual call site");
        // Multiple calls are valid: DebuffHud.sync publishes only if the sampled tag changes.
        for(MethodNode producer:producers) {
            if((producer.access&ACC_STATIC)!=0)throw new IllegalStateException("Static HUD producer "+producer.name);
            var fields=new HashSet<String>();
            for(var ins:producer.instructions)if(ins instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC
                    &&f.desc.equals("Lnet/minecraft/network/syncher/EntityDataAccessor;")&&f.name.contains("IMMORTAL_DEBUFF_HUD"))fields.add(f.name);
            if(!fields.equals(Set.of(field)))throw new IllegalStateException("HUD producers use different data fields: "+fields);
        }
        String accessorDesc="Lnet/minecraft/network/syncher/EntityDataAccessor;";
        for(MethodNode producer:producers) {
        sync=producer;
        reset(sync);sync.instructions.add(new VarInsnNode(ALOAD,0));
        sync.instructions.add(new FieldInsnNode(GETSTATIC,node.name,field,accessorDesc));
        sync.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,"sync","(Lnet/minecraft/world/entity/Mob;"+accessorDesc+")V",false));
        sync.instructions.add(new InsnNode(RETURN));sync.maxStack=2;sync.maxLocals=2;
        }
        for(String name:List.of("immortal$hasSyncedDebuff","immortal$getSyncedDebuffLevel","immortal$getSyncedDebuffMask")) {
            boolean mask=name.endsWith("Mask"), has=name.contains("hasSynced");
            String args=mask?"":"Lcom/tearhpi/immortal/effect/DebuffType;";
            MethodNode m=one(node,name,"("+args+")"+(has?"Z":"I"),false);reset(m);
            m.instructions.add(new VarInsnNode(ALOAD,0));
            if(!mask)m.instructions.add(new VarInsnNode(ALOAD,1));
            m.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,mask?"mask":has?"has":"level","(Lnet/minecraft/world/entity/Mob;"+args+")"+(has?"Z":"I"),false));
            m.instructions.add(new InsnNode(IRETURN));m.maxStack=2;m.maxLocals=mask?1:2;
        }
        if(!node.interfaces.contains("com/immortaladdon/orderguard/debuff/HudAccess"))node.interfaces.add("com/immortaladdon/orderguard/debuff/HudAccess");
        MethodNode read=new MethodNode(ACC_PUBLIC,"orderguard$hudData","()Lnet/minecraft/nbt/CompoundTag;",null,null);
        read.instructions.add(new VarInsnNode(ALOAD,0));
        read.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,dataOwner,getter,dataDesc,false));
        read.instructions.add(new FieldInsnNode(GETSTATIC,node.name,field,accessorDesc));
        read.instructions.add(new MethodInsnNode(INVOKESTATIC,HELPER,"read","(Lnet/minecraft/network/syncher/SynchedEntityData;"+accessorDesc+")Lnet/minecraft/nbt/CompoundTag;",false));
        read.instructions.add(new InsnNode(ARETURN));read.maxStack=2;read.maxLocals=1;node.methods.add(read);
        for(var producer:producers) {
            long delegated=java.util.stream.StreamSupport.stream(producer.instructions.spliterator(),false)
                    .filter(i->i instanceof MethodInsnNode c&&c.owner.equals(HELPER)&&c.name.equals("sync")).count();
            if(delegated!=1||producer.instructions.size()!=4)throw new IllegalStateException("HUD producer replacement incomplete: "+producer.name);
        }
        LOG.info("[OGHUD-COMPAT] REPLACED: {} producer entries, {} call sites; owner metadata is diagnostic only",producers.size(),callers);
    }
    private static MethodNode one(ClassNode node,String name,String desc,boolean renamed) {
        var matches=node.methods.stream().filter(m->(renamed?m.name.endsWith(name):m.name.equals(name))&&m.desc.equals(desc)).toList();
        if(matches.size()!=1)throw new IllegalStateException("Missing/ambiguous merged HUD method: "+name);
        MethodNode m=matches.get(0);
        if((m.access&ACC_STATIC)!=0)throw new IllegalStateException("Static HUD getter: "+name);
        return m;
    }
    private static void reset(MethodNode m) { m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();m.visibleLocalVariableAnnotations=null;m.invisibleLocalVariableAnnotations=null; }
}
