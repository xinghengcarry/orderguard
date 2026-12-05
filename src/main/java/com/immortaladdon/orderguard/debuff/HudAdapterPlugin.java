package com.immortaladdon.orderguard.debuff;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.mixin.extensibility.*;

/** Runs after Mixin has merged the core handlers; never targets a Mixin class as a normal class. */
public final class HudAdapterPlugin implements IMixinConfigPlugin, Opcodes {
    private static final String HELPER="com/immortaladdon/orderguard/debuff/DebuffHud";
    public void onLoad(String pkg) {
        try (var in=getClass().getResourceAsStream("/data/orderguard/hud-hotfix1.json")) {
            var hashes=JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(in),StandardCharsets.UTF_8)).getAsJsonObject();
            for(var e:hashes.entrySet()) {
                byte[] bytes=raw(e.getKey());
                String actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                if(!actual.equals(e.getValue().getAsString())) throw new IllegalStateException("Unsupported HUD adapter class: "+e.getKey());
            }
        } catch(Exception failure) { throw new org.spongepowered.asm.mixin.throwables.MixinError("序衡 HUD 适配指纹不匹配，拒绝启用扩容",failure); }
    }
    private byte[] raw(String name)throws Exception {
        var loaded=net.minecraftforge.fml.loading.LoadingModList.get();
        if(loaded!=null) {
            var info=loaded.getModFileById("immortal");
            if(info==null)throw new IllegalStateException("Forge did not provide the actual immortal file");
            return java.nio.file.Files.readAllBytes(info.getFile().findResource(name.split("/")));
        }
        // Offline transformer fixture has no Forge loading list. Production never uses this branch.
        try(var input=getClass().getResourceAsStream("/"+name)){return Objects.requireNonNull(input,"Missing raw class "+name).readAllBytes();}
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
