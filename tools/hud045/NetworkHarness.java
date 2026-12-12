package com.immortaladdon.orderguard.debuff;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;
import net.minecraft.network.*;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraftforge.common.util.LogicalSidedProvider;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import com.tearhpi.immortal.effect.DebuffType;
import net.minecraftforge.registries.ForgeRegistries;

public final class NetworkHarness {
 static int checks;static SimpleChannel channel;static Object instance;static Queue queue=new Queue();
 static class Queue extends BlockableEventLoop<Runnable> {Queue(){super("hud-play-check");}protected Runnable wrapRunnable(Runnable r){return r;}protected boolean shouldRun(Runnable r){return true;}protected Thread getRunningThread(){return owner;}final Thread owner=Thread.currentThread();void drain(){runAllTasks();}}
 static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);checks++;System.out.println("PASS "+text);}
 static Field field(Class<?> type,String name)throws Exception{Field f=type.getDeclaredField(name);f.setAccessible(true);return f;}
 static Connection connection()throws Exception {
  Connection c=new Connection(PacketFlow.CLIENTBOUND);EmbeddedChannel wire=new EmbeddedChannel();field(Connection.class,"channel").set(c,wire);
  wire.attr(Connection.ATTRIBUTE_PROTOCOL).set(ConnectionProtocol.PLAY);
  net.minecraft.client.Minecraft.getInstance().connection=new net.minecraft.client.multiplayer.ClientPacketListener(c);return c;
 }
 static void deliver(Connection c,Object value,NetworkDirection direction)throws Exception {
  ICustomPacket<?> packet=(ICustomPacket<?>)channel.toVanillaPacket(value,direction);AtomicReference<Throwable> fail=new AtomicReference<>();
  Thread t=new Thread(()->{try{
   Method dispatch=instance.getClass().getDeclaredMethod("dispatch",NetworkDirection.class,ICustomPacket.class,Connection.class);dispatch.setAccessible(true);
   check(Boolean.TRUE.equals(dispatch.invoke(instance,direction,packet,c)),"actual Forge dispatcher handles "+value.getClass().getSimpleName());
  }catch(Throwable error){fail.set(error);}},"hud-real-network");t.start();t.join(5000);packet.getInternalData().release();
  if(t.isAlive()||fail.get()!=null)throw new AssertionError("network dispatch failed",fail.get());
 }
 static void login(Connection connection,DebuffNetwork.Descriptor descriptor)throws Exception {
  var contextCtor=NetworkEvent.Context.class.getDeclaredConstructor(Connection.class,NetworkDirection.class,int.class);contextCtor.setAccessible(true);
  var context=contextCtor.newInstance(connection,NetworkDirection.LOGIN_TO_CLIENT,9);FriendlyByteBuf buffer=new FriendlyByteBuf(Unpooled.buffer());
  if(descriptor==null){buffer.writeByte(7);buffer.writeUUID(UUID.randomUUID());}
  else {buffer.writeByte(0);DebuffNetwork.Descriptor.encode(descriptor,buffer);}
  var eventCtor=NetworkEvent.LoginPayloadEvent.class.getDeclaredConstructor(FriendlyByteBuf.class,Supplier.class,int.class);eventCtor.setAccessible(true);
  var event=eventCtor.newInstance(buffer,(Supplier<NetworkEvent.Context>)()->context,9);Method dispatch=instance.getClass().getDeclaredMethod("dispatchLoginPacket",NetworkEvent.LoginPayloadEvent.class);dispatch.setAccessible(true);dispatch.invoke(instance,event);buffer.release();
  queue.drain();check(context.getPacketHandled(),descriptor==null?"offer installs session":"Forge dispatched LOGIN descriptor");
 }
 static void offer(Connection connection)throws Exception {login(connection,null);drain(connection);}
 static Connection open(List<Connection> connections)throws Exception {
  var next=connection();connections.add(next);next.channel().attr(Connection.ATTRIBUTE_PROTOCOL).set(ConnectionProtocol.LOGIN);offer(next);return next;
 }
 static int replies(Connection connection){return ((EmbeddedChannel)connection.channel()).outboundMessages().size();}
 static void types(String... ids){
  var entries=new DebuffType[ids.length];
  for(int slot=0;slot<ids.length;slot++)entries[slot]=new DebuffType("TYPE_"+slot,ids[slot],slot);
  DebuffType.current=entries;
 }
 static void loginCases(List<Connection> connections)throws Exception {
  types("fixture:a");DebuffSafety.loaded();
  var required=descriptor(UUID.randomUUID(),0,contract("penitent:sin"));
  var absent=open(connections);login(absent,required);
  check(!absent.isConnected()&&replies(absent)==0&&absent.getDisconnectedReason().getString().contains("未注册"),"absent rejects immediately, no ACK");
  ForgeRegistries.add("penitent:sin");var stable=open(connections);login(stable,required);
  check(!stable.isConnected()&&replies(stable)==0&&stable.getDisconnectedReason().getString().contains("未收录"),"stable omission is not retried");
  types("fixture:a","fixture:b");var late=open(connections);login(late,required);login(late,required);
  check(late.isConnected()&&replies(late)==0&&DebuffNetwork.client()==null,"changed registry waits without ACK");
  types("fixture:a","penitent:sin");DebuffNetwork.clientTick();DebuffNetwork.clientTick();login(late,required);
  check(replies(late)==1&&DebuffNetwork.client().snapshot().type(0).effect().id.equals("penitent:sin"),"late mapping ACK exactly once despite duplicate");drain(late);
  var healthy=DebuffNetwork.client();field(DebuffNetwork.class,"nextClientBind").setLong(null,0);
  check(DebuffNetwork.client()==healthy,"healthy local check reuses client object");
  types("fixture:b");var failed=open(connections);ForgeRegistries.lookups=0;login(failed,required);DebuffNetwork.clientTick();DebuffNetwork.clientTick();
  check(ForgeRegistries.lookups==2&&replies(failed)==0&&!failed.isConnected()&&failed.getDisconnectedReason().getString().contains("登录复核"),"retry once then reject");
  var closed=open(connections);login(closed,required);closed.channel().close().syncUninterruptibly();DebuffNetwork.clientTick();
  check(replies(closed)==0&&DebuffNetwork.client()==null,"close cancels retry");
  var obsolete=open(connections);login(obsolete,required);var fresh=open(connections);DebuffNetwork.clientTick();
  check(replies(obsolete)==0&&obsolete.isConnected()&&DebuffNetwork.clientIssue()==null,"switch cancels retry without disconnecting old channel");
  login(fresh,required);var replacement=new DebuffNetwork.Descriptor(required.token,required.generation,1,contract("fixture:b"),List.of());
  login(fresh,replacement);DebuffNetwork.clientTick();check(replies(fresh)==1&&fresh.isConnected()&&DebuffNetwork.client().revision()==1,"new revision replaces pending task");drain(fresh);
  var mixed=open(connections);var entries=List.of("penitent:sin","fixture:x1","fixture:x2","fixture:x3").stream().map(id->new DebuffContract.Entry(id,true,false,1)).toList();
  login(mixed,descriptor(UUID.randomUUID(),0,new DebuffContract(entries)));String message=mixed.getDisconnectedReason().getString();
  check(!mixed.isConnected()&&replies(mixed)==0&&message.contains("共缺 4 项")&&!message.contains("penitent:sin"),"hard and soft misses reject together, three ID display limit");
  var marks=open(connections);login(marks,new DebuffNetwork.Descriptor(required.token,required.generation,required.contract,List.of("fixture:mark")));
  check(!marks.isConnected()&&replies(marks)==0&&marks.getDisconnectedReason().getString().contains("标记"),"missing mark prevents retry");
  var broken=open(connections);types("fixture:b","fixture:b");login(broken,required);
  check(!broken.isConnected()&&replies(broken)==0&&broken.getDisconnectedReason().getString().contains("重复"),"duplicate identity not retried");
  types("penitent:sin");var unsent=open(connections);var channelField=field(DebuffNetwork.class,"channel");
  try{channelField.set(null,null);login(unsent,required);}finally{channelField.set(null,channel);}
  check(!unsent.isConnected()&&replies(unsent)==0&&unsent.getDisconnectedReason().getString().contains("确认发送失败"),"ACK delivery failure is not a missing effect");
 }
 static void drain(Connection c){EmbeddedChannel e=(EmbeddedChannel)c.channel();Object p;while((p=e.readOutbound())!=null)if(p instanceof ICustomPacket<?> custom)custom.getInternalData().release();}
 static DebuffContract contract(String id){return new DebuffContract(List.of(new DebuffContract.Entry(id,true,false,16)));}
 static DebuffNetwork.Descriptor descriptor(UUID generation,long revision,DebuffContract contract){return new DebuffNetwork.Descriptor(UUID.randomUUID(),generation,revision,contract,List.of());}
 public static void main(String[] args)throws Exception {
  Field provider=field(LogicalSidedProvider.class,"clientSide");Object previous=provider.get(LogicalSidedProvider.WORKQUEUE);provider.set(LogicalSidedProvider.WORKQUEUE,(Function<Object,Object>)ignored->queue);
  List<Connection> connections=new ArrayList<>();
  try {
   DebuffNetwork.register();channel=(SimpleChannel)field(DebuffNetwork.class,"channel").get(null);instance=field(SimpleChannel.class,"instance").get(channel);
   loginCases(connections);types("fixture:a");
   Connection c=connection();connections.add(c);offer(c);UUID generation=UUID.randomUUID();var first=descriptor(generation,0,contract("fixture:a"));
   deliver(c,new DebuffNetwork.Update(first),NetworkDirection.PLAY_TO_CLIENT);check(DebuffNetwork.client()==null,"descriptor bind waits for actual client queue");queue.drain();
   check(DebuffNetwork.client()!=null&&DebuffNetwork.client().revision()==0&&DebuffNetwork.clientIssue()==null,"initial PLAY descriptor installs valid dictionary and clears issue");drain(c);
   var next=descriptor(generation,1,contract("fixture:b"));
   deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   check(DebuffNetwork.client().revision()==0&&DebuffNetwork.clientIssue()!=null,"failed new dictionary bind retains prior session but marks it unavailable");
   field(DebuffNetwork.class,"nextClientBind").setLong(null,0);DebuffNetwork.client();
   check(DebuffNetwork.clientIssue()!=null,"successful old local registry check cannot clear failed incoming descriptor issue");
   types("fixture:a","fixture:b");deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   check(DebuffNetwork.client().revision()==1&&DebuffNetwork.clientIssue()==null,"successful descriptor retry restores authoritative revision and clears correct issue");drain(c);
   var conflict=descriptor(generation,1,contract("fixture:conflict"));deliver(c,new DebuffNetwork.Update(conflict),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   check(DebuffNetwork.clientIssue()!=null&&DebuffNetwork.client().snapshot().contract.digest().equals(next.contract.digest()),"same revision conflicting dictionary is reported and never replaces accepted mapping");drain(c);
   deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.clientIssue()==null,"authoritative same revision retry resolves descriptor conflict status");drain(c);
   deliver(c,new DebuffNetwork.Status(generation,1,false,"server cache cannot recover"),NetworkDirection.PLAY_TO_CLIENT);
   check(DebuffNetwork.clientIssue().contains("server cache"),"server dictionary failure reaches client visible issue source");
   deliver(c,new DebuffNetwork.Status(UUID.randomUUID(),1,true,""),NetworkDirection.PLAY_TO_CLIENT);check(DebuffNetwork.clientIssue()!=null,"foreign generation status cannot clear active failure");
   deliver(c,new DebuffNetwork.Status(generation,0,true,""),NetworkDirection.PLAY_TO_CLIENT);check(DebuffNetwork.clientIssue()!=null,"old revision status cannot clear active failure");
   deliver(c,new DebuffNetwork.Status(generation,1,true,""),NetworkDirection.PLAY_TO_CLIENT);check(DebuffNetwork.clientIssue()==null,"matching recovered server status clears failure");
   deliver(c,new DebuffNetwork.Update(first),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.client().revision()==1,"late prior revision descriptor cannot regress mapping");
   var foreign=descriptor(UUID.randomUUID(),99,contract("fixture:c"));deliver(c,new DebuffNetwork.Update(foreign),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.client().generation().equals(generation),"foreign generation descriptor cannot mutate current connection session");
   field(DebuffNetwork.class,"nextRequest").setLong(null,Long.MAX_VALUE);c.channel().close().syncUninterruptibly();check(DebuffNetwork.client()==null&&DebuffNetwork.clientIssue()==null,"disconnect resets client dictionary and all recovery issue sources");
   Connection fresh=connection();connections.add(fresh);offer(fresh);check(field(DebuffNetwork.class,"nextRequest").getLong(null)==0,"reconnect resets request throttle rather than suppressing recovery");
   types("fixture:next");var current=descriptor(UUID.randomUUID(),0,contract("fixture:next"));deliver(fresh,new DebuffNetwork.Update(current),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.client().connection()==fresh&&DebuffNetwork.client().generation().equals(current.generation),"late old connection update cannot overwrite reconnect dictionary");drain(fresh);
   deliver(c,new DebuffNetwork.Update(conflict),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.clientIssue()==null,"conflicting late packet on closed old connection cannot poison active recovery status");
   System.out.println("HUD NETWORK PASS "+checks);
  }finally {provider.set(LogicalSidedProvider.WORKQUEUE,previous);for(Connection c:connections)((EmbeddedChannel)c.channel()).finishAndReleaseAll();}
 }
}
