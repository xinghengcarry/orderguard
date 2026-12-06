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

/** Real production channel, codecs, dispatcher and Context queue; registry binding is an explicit fault-injection port. */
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
 static void offer(Connection c)throws Exception {
  // A real login payload event exercises the registered Offer decoder and handler, with the established query index.
  var contextCtor=NetworkEvent.Context.class.getDeclaredConstructor(Connection.class,NetworkDirection.class,int.class);contextCtor.setAccessible(true);
  var context=contextCtor.newInstance(c,NetworkDirection.LOGIN_TO_CLIENT,9);FriendlyByteBuf b=new FriendlyByteBuf(Unpooled.buffer());b.writeByte(7);b.writeUUID(UUID.randomUUID());
  var eventCtor=NetworkEvent.LoginPayloadEvent.class.getDeclaredConstructor(FriendlyByteBuf.class,Supplier.class,int.class);eventCtor.setAccessible(true);
  var event=eventCtor.newInstance(b,(Supplier<NetworkEvent.Context>)()->context,9);Method dispatch=instance.getClass().getDeclaredMethod("dispatchLoginPacket",NetworkEvent.LoginPayloadEvent.class);dispatch.setAccessible(true);dispatch.invoke(instance,event);b.release();
  check(context.getPacketHandled(),"Offer codec installs connection-owned HUD session");drain(c);
 }
 static void drain(Connection c){EmbeddedChannel e=(EmbeddedChannel)c.channel();Object p;while((p=e.readOutbound())!=null)if(p instanceof ICustomPacket<?> custom)custom.getInternalData().release();}
 static DebuffContract contract(String id){return new DebuffContract(List.of(new DebuffContract.Entry(id,true,false,16)));}
 static DebuffNetwork.Descriptor descriptor(UUID generation,long revision,DebuffContract contract){return new DebuffNetwork.Descriptor(UUID.randomUUID(),generation,revision,contract,List.of());}
 public static void main(String[] args)throws Exception {
  Field provider=field(LogicalSidedProvider.class,"clientSide");Object previous=provider.get(LogicalSidedProvider.WORKQUEUE);provider.set(LogicalSidedProvider.WORKQUEUE,(Function<Object,Object>)ignored->queue);
  List<Connection> connections=new ArrayList<>();
  try {
   DebuffNetwork.register();channel=(SimpleChannel)field(DebuffNetwork.class,"channel").get(null);instance=field(SimpleChannel.class,"instance").get(channel);
   Connection c=connection();connections.add(c);offer(c);UUID generation=UUID.randomUUID();var first=descriptor(generation,0,contract("fixture:a"));
   deliver(c,new DebuffNetwork.Update(first),NetworkDirection.PLAY_TO_CLIENT);check(DebuffNetwork.client()==null,"descriptor bind waits for actual client queue");queue.drain();
   check(DebuffNetwork.client()!=null&&DebuffNetwork.client().revision()==0&&DebuffNetwork.clientIssue()==null,"initial PLAY descriptor installs valid dictionary and clears issue");drain(c);
   var next=descriptor(generation,1,contract("fixture:b"));DebuffSnapshot.failBind=true;
   deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   check(DebuffNetwork.client().revision()==0&&DebuffNetwork.clientIssue()!=null,"failed new dictionary bind retains prior session but marks it unavailable");
   field(DebuffNetwork.class,"nextClientBind").setLong(null,0);DebuffNetwork.client();
   check(DebuffNetwork.clientIssue()!=null,"successful old local registry check cannot clear failed incoming descriptor issue");
   DebuffSnapshot.failBind=false;deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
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
   var current=descriptor(UUID.randomUUID(),0,contract("fixture:next"));deliver(fresh,new DebuffNetwork.Update(current),NetworkDirection.PLAY_TO_CLIENT);queue.drain();
   deliver(c,new DebuffNetwork.Update(next),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.client().connection()==fresh&&DebuffNetwork.client().generation().equals(current.generation),"late old connection update cannot overwrite reconnect dictionary");drain(fresh);
   deliver(c,new DebuffNetwork.Update(conflict),NetworkDirection.PLAY_TO_CLIENT);queue.drain();check(DebuffNetwork.clientIssue()==null,"conflicting late packet on closed old connection cannot poison active recovery status");
   System.out.println("HUD NETWORK PASS "+checks);
  }finally {provider.set(LogicalSidedProvider.WORKQUEUE,previous);for(Connection c:connections)((EmbeddedChannel)c.channel()).finishAndReleaseAll();}
 }
}
