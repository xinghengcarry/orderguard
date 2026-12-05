package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import org.apache.commons.lang3.tuple.Pair;
import io.netty.util.AttributeKey;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Mandatory independent login capability: display/reorder/adoption switches cannot disable it. */
public final class DebuffNetwork {
    public static final ResourceLocation ID=new ResourceLocation("orderguard","debuff");
    private static final AttributeKey<Pending> PENDING=AttributeKey.valueOf("orderguard:debuff-pending");
    private static final AttributeKey<Descriptor> RECEIVED=AttributeKey.valueOf("orderguard:debuff-received");
    private static SimpleChannel channel;
    private static Connection activeClient;
    private static volatile Client client;
    public record Client(Connection connection,UUID token,UUID generation,DebuffSnapshot snapshot){}
    private static final class Pending {
        final Descriptor descriptor;final int index;final CompletableFuture<Void> done=new CompletableFuture<>();
        Pending(Descriptor descriptor,int index){this.descriptor=descriptor;this.index=index;}
    }
    public static class Indexed implements IntSupplier {
        private int index;
        public int getAsInt(){return index;}
        public void index(int index){this.index=index;}
    }
    public static final class Descriptor extends Indexed {
        final UUID token,generation;final DebuffContract contract;final List<String> marks;
        Descriptor(UUID token,UUID generation,DebuffContract contract,List<String> marks){this.token=token;this.generation=generation;this.contract=contract;this.marks=List.copyOf(marks);}
        static Descriptor create(){var s=DebuffSafety.server();return new Descriptor(UUID.randomUUID(),s.generation(),s.snapshot().contract,s.snapshot().marks());}
        static void encode(Descriptor d,FriendlyByteBuf b){
            b.writeUUID(d.token);b.writeUUID(d.generation);b.writeUtf(d.contract.digest(),64);b.writeVarInt(d.contract.entries().size());
            for(var e:d.contract.entries()){b.writeUtf(e.id(),DebuffContract.MAX_ID);b.writeBoolean(e.leveled());b.writeBoolean(e.powerful());b.writeVarInt(e.maxLevel());}
            b.writeVarInt(d.marks.size());for(String mark:d.marks)b.writeUtf(mark,DebuffContract.MAX_ID);
        }
        static Descriptor decode(FriendlyByteBuf b){
            if(b.readableBytes()>DebuffContract.MAX_BYTES)throw new IllegalArgumentException("HUD descriptor packet budget exceeded");
            UUID token=b.readUUID(),generation=b.readUUID();String digest=b.readUtf(64);
            int count=b.readVarInt();if(count<1||count>DebuffContract.MAX_TYPES)throw new IllegalArgumentException("HUD dictionary size");
            List<DebuffContract.Entry> entries=new ArrayList<>(count);
            for(int i=0;i<count;i++)entries.add(new DebuffContract.Entry(b.readUtf(DebuffContract.MAX_ID),b.readBoolean(),b.readBoolean(),b.readVarInt()));
            // Wire order must already be canonical: rejecting malformed order avoids interpreting arbitrary bit positions.
            var contract=new DebuffContract(entries,digest);
            if(!entries.equals(contract.entries()))throw new IllegalArgumentException("Noncanonical HUD dictionary");
            int size=b.readVarInt();if(size<0||size>32)throw new IllegalArgumentException("HUD marks budget");
            List<String> marks=new ArrayList<>();for(int i=0;i<size;i++)marks.add(b.readUtf(DebuffContract.MAX_ID));
            if(b.isReadable())throw new IllegalArgumentException("Trailing HUD descriptor bytes");
            return new Descriptor(token,generation,contract,marks);
        }
        String identity(){return token+"/"+generation+"/"+contract.digest()+"/"+String.join(",",marks);}
        String ackDigest(){return com.immortaladdon.orderguard.core.CoreProfiles.sha256(identity().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    }
    public static final class Ack extends Indexed {
        final UUID token,generation;final String digest;
        Ack(UUID token,UUID generation,String digest){this.token=token;this.generation=generation;this.digest=digest;}
        static void encode(Ack a,FriendlyByteBuf b){b.writeUUID(a.token);b.writeUUID(a.generation);b.writeUtf(a.digest,64);}
        static Ack decode(FriendlyByteBuf b){if(b.readableBytes()>128)throw new IllegalArgumentException("ACK budget");var a=new Ack(b.readUUID(),b.readUUID(),b.readUtf(64));if(b.isReadable())throw new IllegalArgumentException("Trailing ACK");return a;}
    }
    private DebuffNetwork(){}
    public static synchronized void register(){
        if(channel!=null)return;
        channel=NetworkRegistry.newSimpleChannel(ID,()->DebuffContract.PROTOCOL,DebuffContract.PROTOCOL::equals,DebuffContract.PROTOCOL::equals);
        channel.messageBuilder(Descriptor.class,0,NetworkDirection.LOGIN_TO_CLIENT)
                .encoder(Descriptor::encode).decoder(Descriptor::decode).loginIndex(Descriptor::getAsInt,Descriptor::index)
                .buildLoginPacketList(local->List.of(Pair.of("orderguard-debuff",Descriptor.create())))
                .consumerNetworkThread(DebuffNetwork::receive).add();
        channel.messageBuilder(Ack.class,1,NetworkDirection.LOGIN_TO_SERVER).encoder(Ack::encode).decoder(Ack::decode)
                .loginIndex(Ack::getAsInt,Ack::index).consumerNetworkThread(DebuffNetwork::acknowledge).add();
    }
    public static boolean registered(){return channel!=null;}
    public static Client client(){return client;}
    public static void failClient(RuntimeException error){
        Client failed=client;
        if(failed!=null&&failed.connection().isConnected()){
            OrderGuardMod.LOG.error("[序衡] HUD 会话失效，断开不兼容连接",error);
            reject(failed.connection(),"HUD 字典或同步数据已失效，请检查双端 DLC");
        }
    }
    public static void negotiate(PlayerNegotiationEvent event){
        Connection connection=event.getConnection();
        try {
            // Bind the descriptor gathered for THIS connection, before Forge sends packetPosition 0.
            var constants=Class.forName("net.minecraftforge.network.NetworkConstants");
            Field field=constants.getDeclaredField("FML_HANDSHAKE_HANDLER");field.setAccessible(true);
            @SuppressWarnings("unchecked") var key=(AttributeKey<Object>)field.get(null);
            Object handler=connection.channel().attr(key).get();
            Field messages=handler.getClass().getDeclaredField("messageList");messages.setAccessible(true);
            List<?> list=(List<?>)messages.get(handler);Pending pending=null;
            for(int i=0;i<list.size();i++)if(list.get(i) instanceof NetworkRegistry.LoginPayload p&&ID.equals(p.getChannelName())){
                if(pending!=null||!p.needsResponse())throw new IllegalStateException("Duplicate/nonblocking HUD descriptor");
                FriendlyByteBuf copy=new FriendlyByteBuf(p.getData().duplicate());
                if(copy.readVarInt()!=0)throw new IllegalStateException("HUD descriptor discriminator");
                pending=new Pending(Descriptor.decode(copy),i);
            }
            if(pending==null)throw new IllegalStateException("HUD descriptor was not gathered");
            if(connection.channel().attr(PENDING).setIfAbsent(pending)!=null)throw new IllegalStateException("Duplicate negotiation");
            Pending owned=pending;event.enqueueWork(owned.done);
            connection.channel().closeFuture().addListener(f->{owned.done.complete(null);connection.channel().attr(PENDING).compareAndSet(owned,null);});
            // Vanilla also times out login after 600 ticks (~30 s). Leave enough headroom
            // to send our actionable reason before its generic timeout closes the socket.
            CompletableFuture.delayedExecutor(15,TimeUnit.SECONDS).execute(()->{
                synchronized(owned){if(!owned.done.isDone()){reject(connection,"HUD 字典确认超时");owned.done.complete(null);}}
            });
        }catch(Exception error){OrderGuardMod.LOG.error("[序衡] HUD 协商准备失败",error);reject(connection,"HUD 协商准备失败");}
    }
    private static void receive(Descriptor d,Supplier<NetworkEvent.Context> supplier){
        var context=supplier.get();var connection=context.getNetworkManager();context.setPacketHandled(true);
        boolean conflict=false;
        synchronized(DebuffNetwork.class){
            Descriptor old=connection.channel().attr(RECEIVED).get();
            if(old!=null){if(old.identity().equals(d.identity()))return;conflict=true;}
            if(!conflict){
            connection.channel().attr(RECEIVED).set(d);activeClient=connection;client=null;
            connection.channel().closeFuture().addListener(f->{synchronized(DebuffNetwork.class){if(activeClient==connection){activeClient=null;client=null;}}});
            }
        }
        if(conflict){reject(connection,"同连接 HUD 字典冲突");return;}
        context.enqueueWork(()->{
            try {
                synchronized(DebuffNetwork.class){
                    if(activeClient!=connection||!connection.isConnected())return;
                    DebuffSnapshot snapshot=DebuffSnapshot.capture();
                    if(!snapshot.contract.equals(d.contract)||!snapshot.marks().equals(d.marks))throw new IllegalStateException("HUD effect identity/semantics differ");
                    client=new Client(connection,d.token,d.generation,snapshot);
                    channel.reply(new Ack(d.token,d.generation,d.ackDigest()),context);
                }
            }catch(RuntimeException error){OrderGuardMod.LOG.error("[序衡] HUD 字典安装失败",error);reject(connection,"HUD 效果或语义不一致，请同步双端 DLC");}
        });
    }
    private static void acknowledge(Ack a,Supplier<NetworkEvent.Context> supplier){
        var context=supplier.get();var connection=context.getNetworkManager();context.setPacketHandled(true);
        Pending pending=connection.channel().attr(PENDING).get();
        if(pending==null){reject(connection,"过期 HUD ACK");return;}
        synchronized(pending){
            var expected=pending.descriptor;
            if(!connection.isConnected()||pending.done.isDone())return;
            if(a.getAsInt()!=pending.index||!a.token.equals(expected.token)||!a.generation.equals(expected.generation)||!a.digest.equals(expected.ackDigest())){
                reject(connection,"HUD ACK 会话或摘要不匹配");pending.done.complete(null);return;
            }
            try {var state=DebuffSafety.server();if(!state.generation().equals(a.generation))throw new IllegalStateException("Server restarted during HUD handshake");}
            catch(RuntimeException failure){reject(connection,"HUD 字典已失效");pending.done.complete(null);return;}
            // Only after semantic validation remove Forge's indexed response barrier, then release the business future.
            HandshakeHandler.<Ack>indexFirst((handler,msg,ctx)->{}).accept(a,supplier);
            pending.done.complete(null);
            OrderGuardMod.LOG.info("[序衡] HUD 字典 ACK 已验证：{}",a.digest);
        }
    }
    private static void reject(Connection connection,String reason){
        Component message=Component.literal("序衡："+reason);
        if(connection.getPacketListener() instanceof ServerLoginPacketListenerImpl login)login.disconnect(message);else connection.disconnect(message);
    }
}
