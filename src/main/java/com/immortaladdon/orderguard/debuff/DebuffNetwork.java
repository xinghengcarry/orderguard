package com.immortaladdon.orderguard.debuff;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.net.LoginQueryOwnership;
import org.apache.commons.lang3.tuple.Pair;
import io.netty.util.AttributeKey;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Indexed login challenge and versioned play renegotiation. No private Forge handshake fields. */
public final class DebuffNetwork {
    public static final ResourceLocation ID=new ResourceLocation("orderguard","debuff");
    private static final UUID OFFER=new UUID(0,0);
    private static final Map<UUID,Long> OFFERS=new LinkedHashMap<>();
    private static final long OFFER_LIFETIME=300_000_000_000L;
    private static final AttributeKey<Integer> CLIENT_INDEX=AttributeKey.valueOf("orderguard:debuff-client-index");
    private static final AttributeKey<Pending> PENDING=AttributeKey.valueOf("orderguard:debuff-pending");
    private static final AttributeKey<Descriptor> RECEIVED=AttributeKey.valueOf("orderguard:debuff-received");
    private static final AttributeKey<Boolean> RETIRED=AttributeKey.valueOf("orderguard:debuff-retired");
    private static final AttributeKey<Descriptor> EXPECTED=AttributeKey.valueOf("orderguard:debuff-expected");
    private static final AttributeKey<Long> LAST_REQUEST=AttributeKey.valueOf("orderguard:debuff-last-request");
    private static SimpleChannel channel;
    private static volatile Connection activeClient;
    private static volatile Client client;
    private static volatile long nextClientBind,nextRequest,nextLog;
    private static volatile String serverIssue,localIssue,descriptorIssue;
    private static volatile Runnable retry;
    public record Client(Connection connection,UUID token,UUID generation,DebuffSnapshot snapshot,long revision){}
    private static final class Pending {
        final UUID token=UUID.randomUUID();final CompletableFuture<Void> done=new CompletableFuture<>();
        Descriptor descriptor;int index=-1;UUID offer;
    }
    public static class Indexed implements IntSupplier {
        private int index;
        public int getAsInt(){return index;}
        public void index(int index){this.index=index;}
    }
    public static final class Descriptor extends Indexed {
        final UUID token,generation;final long revision;final DebuffContract contract;final List<String> marks;
        Descriptor(UUID token,UUID generation,DebuffContract contract,List<String> marks){this(token,generation,0,contract,marks);}
        Descriptor(UUID token,UUID generation,long revision,DebuffContract contract,List<String> marks){this.token=token;this.generation=generation;this.revision=revision;this.contract=contract;this.marks=List.copyOf(marks);}
        static void encode(Descriptor d,FriendlyByteBuf b){
            b.writeUUID(d.token);b.writeUUID(d.generation);b.writeLong(d.revision);b.writeUtf(d.contract.digest(),64);b.writeVarInt(d.contract.entries().size());
            for(var e:d.contract.entries()){b.writeUtf(e.id(),DebuffContract.MAX_ID);b.writeBoolean(e.leveled());b.writeBoolean(e.powerful());b.writeVarInt(e.maxLevel());}
            b.writeVarInt(d.marks.size());for(String mark:d.marks)b.writeUtf(mark,DebuffContract.MAX_ID);
        }
        static Descriptor decode(FriendlyByteBuf b){
            if(b.readableBytes()>DebuffContract.MAX_BYTES)throw new IllegalArgumentException("HUD descriptor packet budget exceeded");
            UUID token=b.readUUID(),generation=b.readUUID();long revision=b.readLong();if(revision<0)throw new IllegalArgumentException("Negative HUD revision");String digest=b.readUtf(64);
            int count=b.readVarInt();if(count<1||count>DebuffContract.MAX_TYPES)throw new IllegalArgumentException("HUD dictionary size");
            List<DebuffContract.Entry> entries=new ArrayList<>(count);
            for(int i=0;i<count;i++)entries.add(new DebuffContract.Entry(b.readUtf(DebuffContract.MAX_ID),b.readBoolean(),b.readBoolean(),b.readVarInt()));
            // Wire order must already be canonical: rejecting malformed order avoids interpreting arbitrary bit positions.
            var contract=new DebuffContract(entries,digest);
            if(!entries.equals(contract.entries()))throw new IllegalArgumentException("Noncanonical HUD dictionary");
            int size=b.readVarInt();if(size<0||size>32)throw new IllegalArgumentException("HUD marks budget");
            List<String> marks=new ArrayList<>();for(int i=0;i<size;i++)marks.add(b.readUtf(DebuffContract.MAX_ID));
            if(b.isReadable())throw new IllegalArgumentException("Trailing HUD descriptor bytes");
            if(new HashSet<>(marks).size()!=marks.size())throw new IllegalArgumentException("Duplicate marks");
            for(String mark:marks)new DebuffContract.Entry(mark,false,false,1);
            return new Descriptor(token,generation,revision,contract,marks);
        }
        String identity(){return token+"/"+generation+"/"+revision+"/"+contract.digest()+"/"+String.join(",",marks);}
        String ackDigest(){return com.immortaladdon.orderguard.core.CoreProfiles.sha256(identity().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    }
    public static final class Ack extends Indexed {
        final UUID token,generation;final String digest;
        Ack(UUID token,UUID generation,String digest){this.token=token;this.generation=generation;this.digest=digest;}
        static void encode(Ack a,FriendlyByteBuf b){b.writeUUID(a.token);b.writeUUID(a.generation);b.writeUtf(a.digest,64);}
        static Ack decode(FriendlyByteBuf b){if(b.readableBytes()>128)throw new IllegalArgumentException("ACK budget");var a=new Ack(b.readUUID(),b.readUUID(),b.readUtf(64));if(b.isReadable())throw new IllegalArgumentException("Trailing ACK");return a;}
    }
    public static final class Offer extends Indexed {
        final UUID nonce;Offer(UUID nonce){this.nonce=nonce;}
        static Offer create(){synchronized(OFFERS){long now=System.nanoTime();OFFERS.entrySet().removeIf(e->now-e.getValue()>OFFER_LIFETIME);
            if(OFFERS.size()>=4096)throw new IllegalStateException("Too many HUD login offers");UUID nonce=UUID.randomUUID();OFFERS.put(nonce,now);return new Offer(nonce);}}
        static void encode(Offer o,FriendlyByteBuf b){b.writeUUID(o.nonce);}
        static Offer decode(FriendlyByteBuf b){Offer offer=new Offer(b.readUUID());if(b.isReadable())throw new IllegalArgumentException("Trailing HUD offer");return offer;}
    }
    public static final class Hello extends Indexed {
        final UUID nonce;Hello(UUID nonce){this.nonce=nonce;}
        static void encode(Hello h,FriendlyByteBuf b){b.writeUUID(h.nonce);}
        static Hello decode(FriendlyByteBuf b){Hello hello=new Hello(b.readUUID());if(b.isReadable())throw new IllegalArgumentException("Trailing HUD hello");return hello;}
    }
    public record Update(Descriptor descriptor) {}
    public record PlayAck(Ack ack) {}
    public record Resync(int entity,UUID identity,String dimension) {}
    public record Status(UUID generation,long revision,boolean ready,String reason) {}
    private DebuffNetwork(){}
    private static Descriptor descriptor(DebuffSafety.Sealed s,UUID token){return new Descriptor(token,s.generation(),s.revision(),s.snapshot().contract,s.snapshot().marks());}
    public static synchronized void register(){
        if(channel!=null)return;
        channel=NetworkRegistry.newSimpleChannel(ID,()->DebuffContract.PROTOCOL,DebuffContract.PROTOCOL::equals,DebuffContract.PROTOCOL::equals);
        channel.messageBuilder(Descriptor.class,0,NetworkDirection.LOGIN_TO_CLIENT)
                .encoder(Descriptor::encode).decoder(Descriptor::decode).loginIndex(Descriptor::getAsInt,Descriptor::index)
                .consumerNetworkThread((d,s)->{receive(d,s,true);}).add();
        channel.messageBuilder(Offer.class,7,NetworkDirection.LOGIN_TO_CLIENT).encoder(Offer::encode).decoder(Offer::decode)
                .loginIndex(Offer::getAsInt,Offer::index).buildLoginPacketList(local->List.of(Pair.of("orderguard-debuff",Offer.create())))
                .consumerNetworkThread(DebuffNetwork::offer).add();
        channel.messageBuilder(Ack.class,1,NetworkDirection.LOGIN_TO_SERVER).encoder(Ack::encode).decoder(Ack::decode)
                .loginIndex(Ack::getAsInt,Ack::index).consumerNetworkThread(DebuffNetwork::acknowledge).add();
        channel.messageBuilder(Hello.class,2,NetworkDirection.LOGIN_TO_SERVER).encoder(Hello::encode).decoder(Hello::decode)
                .loginIndex(Hello::getAsInt,Hello::index).consumerNetworkThread(DebuffNetwork::hello).add();
        channel.messageBuilder(Update.class,3,NetworkDirection.PLAY_TO_CLIENT).encoder((u,b)->Descriptor.encode(u.descriptor,b))
                .decoder(b->new Update(Descriptor.decode(b))).consumerNetworkThread((u,s)->{receive(u.descriptor,s,false);}).add();
        channel.messageBuilder(PlayAck.class,4,NetworkDirection.PLAY_TO_SERVER).encoder((a,b)->Ack.encode(a.ack,b))
                .decoder(b->new PlayAck(Ack.decode(b))).consumerNetworkThread(DebuffNetwork::playAck).add();
        channel.messageBuilder(Resync.class,5,NetworkDirection.PLAY_TO_SERVER)
                .encoder((r,b)->{b.writeInt(r.entity);b.writeUUID(r.identity);b.writeUtf(r.dimension,256);})
                .decoder(b->{if(b.readableBytes()>1100)throw new IllegalArgumentException("Resync budget");var r=new Resync(b.readInt(),b.readUUID(),b.readUtf(256));if(b.isReadable())throw new IllegalArgumentException("Trailing resync");return r;})
                .consumerNetworkThread(DebuffNetwork::resync).add();
        channel.messageBuilder(Status.class,6,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((s,b)->{b.writeUUID(s.generation);b.writeLong(s.revision);b.writeBoolean(s.ready);b.writeUtf(s.reason,512);})
                .decoder(b->{var s=new Status(b.readUUID(),b.readLong(),b.readBoolean(),b.readUtf(512));if(b.isReadable())throw new IllegalArgumentException("Trailing HUD status");return s;})
                .consumerNetworkThread((s,c)->{var ctx=c.get();ctx.setPacketHandled(true);Client current=client;
                    if(current!=null&&current.connection==ctx.getNetworkManager()&&current.generation.equals(s.generation)&&s.revision>=current.revision)serverIssue=s.ready?null:s.reason;}).add();
    }
    public static String clientIssue(){return serverIssue!=null?serverIssue:descriptorIssue!=null?descriptorIssue:localIssue;}
    public static boolean registered(){return channel!=null;}
    public static Client client(){
        Client current=client;
        if(current!=null&&System.nanoTime()>=nextClientBind){
            nextClientBind=System.nanoTime()+50_000_000L;
            try {
                current.snapshot.assertCurrent();
                if(client==current)localIssue=null;
            }catch(RuntimeException error){
                try {DebuffOrdinalRepair.prepare();DebuffSnapshot rebound=DebuffSnapshot.bind(current.snapshot.contract,current.snapshot.marks());
                    if(client==current){client=current=new Client(current.connection,current.token,current.generation,rebound,current.revision);localIssue=null;}
                }catch(RuntimeException unavailable){if(client==current)localIssue=unavailable.toString();report("本地 HUD 字典等待恢复",unavailable);}
            }
        }
        return current;
    }
    public static void failClient(RuntimeException error){report("单实体 HUD 数据等待重传",error);}
    static void report(String reason,RuntimeException error){if(System.nanoTime()>=nextLog){nextLog=System.nanoTime()+10_000_000_000L;OrderGuardMod.LOG.warn("[序衡] {}：{}",reason,error.toString());}}
    public static void negotiate(PlayerNegotiationEvent event){
        Connection connection=event.getConnection();Pending pending=new Pending();
        LoginQueryOwnership.watch(connection,ID,7);
        if(connection.channel().attr(PENDING).setIfAbsent(pending)!=null){reject(connection,"重复 HUD 协商");return;}
        event.enqueueWork(pending.done);
        connection.channel().closeFuture().addListener(f->{pending.done.complete(null);connection.channel().attr(PENDING).compareAndSet(pending,null);});
        // Forge's indexed response barrier and vanilla login lifecycle own the timeout.
        // Queuing the client game-thread task is progress, not a separate 15 second failure.
    }
    private static void hello(Hello hello,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.setPacketHandled(true);var connection=ctx.getNetworkManager();
        Pending pending=connection.channel().attr(PENDING).get();
        if(pending==null){reject(connection,"HUD challenge 缺少登录生命周期");return;}
        synchronized(pending){
            if(pending.done.isDone())return;
            if(hello.getAsInt()<0||!LoginQueryOwnership.matches(connection,ID,hello.nonce,hello.getAsInt())
                    ||!HandshakeHandler.packetNeedsResponse(connection,hello.getAsInt())||pending.index!=-1&&pending.index!=hello.getAsInt()){reject(connection,"HUD challenge 索引不匹配");return;}
            if(pending.offer==null){synchronized(OFFERS){Long issued=OFFERS.remove(hello.nonce);if(issued==null||System.nanoTime()-issued>OFFER_LIFETIME){reject(connection,"未知或过期 HUD offer");return;}}pending.offer=hello.nonce;}
            else if(!pending.offer.equals(hello.nonce)){reject(connection,"同连接 HUD offer 身份冲突");return;}
            pending.index=hello.getAsInt();
            try {pending.descriptor=descriptor(DebuffSafety.server(),pending.token);channel.reply(pending.descriptor,ctx);}
            catch(RuntimeException error){reject(connection,"HUD 字典尚不能唯一恢复："+error.getMessage());pending.done.complete(null);}
        }
    }
    private static void offer(Offer offer,Supplier<NetworkEvent.Context> supplier){
        var context=supplier.get();var connection=context.getNetworkManager();context.setPacketHandled(true);
        if(Boolean.TRUE.equals(connection.channel().attr(RETIRED).get()))return;
        Integer index=connection.channel().attr(CLIENT_INDEX).setIfAbsent(offer.getAsInt());
        if(index!=null&&index!=offer.getAsInt()){reject(connection,"HUD offer 索引冲突");return;}
        Connection prior=activeClient;if(prior!=null&&prior!=connection)prior.channel().attr(RETIRED).set(true);
        if(prior!=connection){activeClient=connection;client=null;serverIssue=null;localIssue=null;descriptorIssue=null;retry=null;nextRequest=0;nextClientBind=0;DebuffHud.reset();
            connection.channel().closeFuture().addListener(f->{if(activeClient==connection){activeClient=null;client=null;serverIssue=null;localIssue=null;descriptorIssue=null;retry=null;nextRequest=0;DebuffHud.reset();}});}
        channel.reply(new Hello(offer.nonce),context);
    }
    private static void receive(Descriptor d,Supplier<NetworkEvent.Context> supplier,boolean login){
        var context=supplier.get();var connection=context.getNetworkManager();context.setPacketHandled(true);
        if(Boolean.TRUE.equals(connection.channel().attr(RETIRED).get()))return;
        if(activeClient!=connection)return;
        if(login){Integer index=connection.channel().attr(CLIENT_INDEX).get();
            if(index==null||index!=d.getAsInt()){reject(connection,"HUD descriptor 与本通道 offer 索引不匹配");return;}}
        Descriptor old=connection.channel().attr(RECEIVED).get();
        if(old!=null&&(!old.generation.equals(d.generation)||old.revision>d.revision))return;
        if(old!=null&&old.revision==d.revision&&(!old.contract.digest().equals(d.contract.digest())||!old.marks.equals(d.marks))){
            descriptorIssue="同一 HUD revision 的字典冲突，等待权威重传";
            report("拒绝同一 HUD revision 的字典冲突",new IllegalStateException(d.revision+" / "+d.contract.digest()));
            if(!login)requestDictionary();else reject(connection,"同一 HUD revision 字典冲突");return;
        }
        if(login&&old!=null){
            if(!old.token.equals(d.token)){reject(connection,"HUD 登录字典会话不匹配");return;}
            if(old.revision==d.revision)return;
        }
        connection.channel().attr(RECEIVED).set(d);
        context.enqueueWork(()->bindDescriptor(d,context,login,false));
    }
    private static boolean current(Connection connection,Descriptor descriptor){
        return activeClient==connection&&connection.isConnected()&&connection.channel().attr(RECEIVED).get()==descriptor;
    }
    private static void bindDescriptor(Descriptor descriptor,NetworkEvent.Context context,boolean login,boolean retrying){
        Connection connection=context.getNetworkManager();
        if(!current(connection,descriptor))return;
        DebuffSnapshot snapshot;
        try {
            snapshot=DebuffSnapshot.bind(descriptor.contract,descriptor.marks);
        }catch(RuntimeException error){
            if(!current(connection,descriptor))return;
            String phase=login?(retrying?"登录复核":"登录初读"):"游戏中更新";
            descriptorIssue="HUD 字典"+phase+"失败："+error.getMessage();
            if(login){
                OrderGuardMod.LOG.warn("[序衡] {} protocol={} revision={} digest={} detail={}",descriptorIssue,
                        DebuffContract.PROTOCOL,descriptor.revision,descriptor.contract.digest(),
                        error instanceof DebuffSnapshot.MissingEffects missing?missing.details:error.toString());
                if(!retrying&&error instanceof DebuffSnapshot.MissingEffects missing&&missing.mayRecover(DebuffSafety.loaded())){
                    retry=()->bindDescriptor(descriptor,context,true,true);
                }else reject(connection,descriptorIssue);
            }else report("HUD 字典更新失败",error);
            return;
        }
        if(!current(connection,descriptor))return;
        try {
            Ack ack=new Ack(descriptor.token,descriptor.generation,descriptor.ackDigest());
            if(login)channel.reply(ack,context);else channel.sendToServer(new PlayAck(ack));
        }catch(RuntimeException error){
            if(!current(connection,descriptor))return;
            descriptorIssue="HUD 字典已匹配，但确认发送失败，请重新连接";
            if(login){
                OrderGuardMod.LOG.warn("[序衡] HUD 登录 ACK 发送失败 revision={} digest={}",descriptor.revision,descriptor.contract.digest(),error);
                reject(connection,descriptorIssue);
            }else report(descriptorIssue,error);
            return;
        }
        if(!current(connection,descriptor))return;
        client=new Client(connection,descriptor.token,descriptor.generation,snapshot,descriptor.revision);
        localIssue=null;descriptorIssue=null;nextClientBind=System.nanoTime()+50_000_000L;
        if(retrying)OrderGuardMod.LOG.info("[序衡] HUD 登录复核已补齐，revision={}，{} 项",descriptor.revision,snapshot.size());
    }
    public static void clientTick(){
        Runnable pending=retry;
        if(pending==null)return;
        retry=null;
        pending.run();
    }
    private static boolean matches(Ack a,Descriptor d){return d!=null&&a.token.equals(d.token)&&a.generation.equals(d.generation)&&a.digest.equals(d.ackDigest());}
    private static void acknowledge(Ack a,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();var connection=ctx.getNetworkManager();ctx.setPacketHandled(true);
        Pending pending=connection.channel().attr(PENDING).get();if(pending==null)return;
        synchronized(pending){
            if(pending.done.isDone())return;
            if(a.getAsInt()!=pending.index||!matches(a,pending.descriptor)){reject(connection,"HUD ACK 会话或摘要不匹配");pending.done.complete(null);return;}
            try {var now=DebuffSafety.server();if(!now.generation().equals(a.generation)||now.revision()!=pending.descriptor.revision){
                pending.descriptor=descriptor(now,pending.token);channel.reply(pending.descriptor,ctx);return;}}
            catch(RuntimeException error){reject(connection,"HUD 字典尚不能唯一恢复");pending.done.complete(null);return;}
            HandshakeHandler.<Ack>indexFirst((handler,msg,c)->{}).accept(a,supplier);
            pending.done.complete(null);OrderGuardMod.LOG.info("[序衡] HUD 字典 ACK 已验证：{}",a.digest);
        }
    }
    public static void dictionaryChanged(DebuffSafety.Sealed state){
        for(var player:state.owner().getPlayerList().getPlayers())try{sendUpdate(player.connection.connection,state);}catch(RuntimeException error){report("单连接 HUD 字典重发失败",error);}
    }
    public static void dictionaryStatus(DebuffSafety.Sealed state,boolean ready,String reason){
        String bounded=reason==null?"":reason.substring(0,Math.min(500,reason.length()));
        for(var player:state.owner().getPlayerList().getPlayers())try{channel.sendTo(new Status(state.generation(),state.revision(),ready,bounded),player.connection.connection,NetworkDirection.PLAY_TO_CLIENT);}catch(RuntimeException error){report("单连接 HUD 状态提示失败",error);}
    }
    private static void sendUpdate(Connection connection,DebuffSafety.Sealed state){
        Descriptor d=connection.channel().attr(EXPECTED).get();
        if(d==null||!d.generation.equals(state.generation())||d.revision!=state.revision()){
            d=descriptor(state,UUID.randomUUID());connection.channel().attr(EXPECTED).set(d);
        }
        channel.sendTo(new Update(d),connection,NetworkDirection.PLAY_TO_CLIENT);
    }
    private static void playAck(PlayAck packet,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.setPacketHandled(true);var c=ctx.getNetworkManager();
        Descriptor expected=c.channel().attr(EXPECTED).get();
        if(matches(packet.ack,expected))c.channel().attr(EXPECTED).compareAndSet(expected,null);
    }
    private static void requestDictionary(){
        Client current=client;if(current==null||!current.connection.isConnected()||System.nanoTime()<nextRequest)return;
        nextRequest=System.nanoTime()+100_000_000L;channel.sendToServer(new Resync(-1,OFFER,""));
    }
    public static void request(net.minecraft.world.entity.Mob mob){
        Client current=client;if(current==null||!current.connection.isConnected()||System.nanoTime()<nextRequest)return;
        nextRequest=System.nanoTime()+100_000_000L;
        channel.sendToServer(new Resync(mob.getId(),mob.getUUID(),mob.level().dimension().location().toString()));
    }
    private static void resync(Resync request,Supplier<NetworkEvent.Context> supplier){
        var ctx=supplier.get();ctx.setPacketHandled(true);var connection=ctx.getNetworkManager();long now=System.nanoTime();
        Long previous=connection.channel().attr(LAST_REQUEST).getAndSet(now);if(previous!=null&&now-previous<50_000_000L)return;
        ctx.enqueueWork(()->{
            var player=ctx.getSender();if(player==null)return;
            try {
                var state=DebuffSafety.server();sendUpdate(connection,state);
                if(!player.serverLevel().dimension().location().toString().equals(request.dimension))return;
                var entity=player.serverLevel().getEntity(request.entity);
                if(entity instanceof net.minecraft.world.entity.Mob mob&&mob.getUUID().equals(request.identity)&&mob.distanceToSqr(player)<=256*256){
                    var data=mob.getEntityData().getNonDefaultValues();
                    if(data!=null)player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(mob.getId(),data));
                }
            }catch(RuntimeException error){report("HUD 重传等待字典恢复",error);}
        });
    }
    private static void reject(Connection connection,String reason){
        Component message=Component.literal("序衡："+reason);
        if(connection.getPacketListener() instanceof ServerLoginPacketListenerImpl login)login.disconnect(message);else connection.disconnect(message);
    }
}
