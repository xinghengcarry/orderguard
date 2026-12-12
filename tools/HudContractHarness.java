package com.immortaladdon.orderguard.debuff;
import java.util.*;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;

/** Release-class tests of bounded descriptors and dynamic bitsets, independent of the Minecraft lifecycle. */
public final class HudContractHarness {
    static int checks;
    public static void main(String[] args) {
        for(int count:new int[]{26,31,32,33,63,64,65,128,256,1024}) {
            List<DebuffContract.Entry> entries=new ArrayList<>();
            for(int i=0;i<count;i++)entries.add(new DebuffContract.Entry("fixture:type_"+String.format(Locale.ROOT,"%04d",i),true,false,256));
            var contract=new DebuffContract(entries);
            for(int active:new int[]{0,1,31,32,63,64,127,128,255,1023}) {
                if(active>=count)continue;
                long[] bits=new long[contract.words()];int[] levels=new int[count];bits[active>>>6]|=1L<<(active&63);levels[active]=active+1;
                contract.validate(bits,levels);check(true,"single independent slot");
                int alias=(active+32)%count;
                if(alias!=active)check(levels[alias]==0,"no alias level");
                levels[active]=0;reject(()->contract.validate(bits,levels));
            }
            List<DebuffContract.Entry> reversed=new ArrayList<>(entries);Collections.reverse(reversed);
            check(contract.equals(new DebuffContract(reversed)),"ordinal independent contract");
            var d=new DebuffNetwork.Descriptor(UUID.randomUUID(),UUID.randomUUID(),contract,List.of("fixture:mark"));
            FriendlyByteBuf buf=new FriendlyByteBuf(Unpooled.buffer());
            try {
                DebuffNetwork.Descriptor.encode(d,buf);
                var decoded=DebuffNetwork.Descriptor.decode(new FriendlyByteBuf(buf.duplicate()));
                check(decoded.identity().equals(d.identity()),"complete descriptor roundtrip");
                buf.writeByte(1);reject(()->DebuffNetwork.Descriptor.decode(new FriendlyByteBuf(buf.duplicate())));
            }finally{buf.release();}
            reject(()->new DebuffContract(entries,"0".repeat(64)));
            var duplicate=new ArrayList<>(entries);duplicate.set(count-1,entries.get(0));reject(()->new DebuffContract(duplicate));
            var changed=new ArrayList<>(entries);changed.set(0,new DebuffContract.Entry(entries.get(0).id(),false,false,256));
            check(!contract.digest().equals(new DebuffContract(changed).digest()),"semantic change invalidates digest");
            reject(()->contract.validate(new long[contract.words()+1],new int[count]));
            reject(()->contract.validate(new long[contract.words()],new int[count+1]));
            if((count&63)!=0){long[] tail=new long[contract.words()];tail[tail.length-1]=Long.MIN_VALUE;reject(()->contract.validate(tail,new int[count]));}
        }
        reject(()->new DebuffContract(List.of()));
        reject(()->new DebuffContract.Entry("bad id",true,false,2));
        reject(()->new DebuffContract.Entry("fixture:"+"a".repeat(256),true,false,2));
        reject(()->new DebuffContract.Entry("fixture:a",true,false,0));
        System.out.println("HUD CONTRACT PASS: "+checks+" assertions");
    }
    static void reject(Runnable run){checks++;try{run.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Expected bounded rejection");}
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
}
