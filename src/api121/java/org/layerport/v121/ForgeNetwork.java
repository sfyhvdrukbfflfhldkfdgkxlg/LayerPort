package org.layerport.v121;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Adapt Forge 47 play channel registrations to typed 21.1 payloads. The
 * discriminator is a path component, not a byte in the original body. Both
 * endpoints must use the same bridge. Only matching version predicates are
 * supported. The original factory, codec methods and handler are retained. */
public final class ForgeNetwork {
    private ForgeNetwork() {}
    public enum Direction { PLAY_TO_SERVER, PLAY_TO_CLIENT }
    public static void checkChannel(int index) {
        if (index<0 || index>=10) throw new IllegalArgumentException("Invalid transmitter channel "+index);
    }
    private static final Map<Class<?>,Message<?>> MESSAGES=new ConcurrentHashMap<>();
    private static final Set<ResourceLocation> IDS=ConcurrentHashMap.newKeySet();

    public static final class Context {
        private final IPayloadContext payload;
        private boolean handled;
        private Context(IPayloadContext payload) { this.payload=payload; }
        public void setPacketHandled(boolean success) { handled=success; }
        public java.util.concurrent.CompletableFuture<Void> enqueueWork(Runnable task) {
            return payload.enqueueWork(task);
        }
        public ServerPlayer getSender() {
            if (!(payload.player() instanceof ServerPlayer player))
                throw new IllegalStateException("Expected a server-bound play payload");
            return player;
        }
    }

    /** The underlying Create implementation of handle(ServerPlayer) checks
     * player, distance, level and game mode before calling the settings method. */
    public interface Configuration extends CustomPacketPayload {
        void write(FriendlyByteBuf buffer);
        void handle(ServerPlayer player);
        default boolean handle(Context context) {
            handle(context.getSender());
            return true;
        }
    }

    public interface LegacyPayload extends CustomPacketPayload {
        @Override default Type<? extends CustomPacketPayload> type() { return typeOf(this); }
    }
    public interface Serverbound extends LegacyPayload {}
    public interface Clientbound extends LegacyPayload {}

    public static CustomPacketPayload.Type<? extends CustomPacketPayload> typeOf(CustomPacketPayload payload) {
        Message<?> binding=MESSAGES.get(payload.getClass());
        if (binding==null) throw new IllegalArgumentException("Unregistered Forge payload "+payload.getClass());
        return binding.type;
    }

    public static final class ChannelBuilder {
        private final ResourceLocation id;
        private Predicate<String> server,client;
        private Supplier<String> version;
        private ChannelBuilder(ResourceLocation name) { id=Objects.requireNonNull(name); }
        public static ChannelBuilder named(ResourceLocation id) { return new ChannelBuilder(id); }
        public ChannelBuilder serverAcceptedVersions(Predicate<String> value) { server=value; return this; }
        public ChannelBuilder clientAcceptedVersions(Predicate<String> value) { client=value; return this; }
        public ChannelBuilder networkProtocolVersion(Supplier<String> value) { version=value; return this; }
        public Channel simpleChannel() {
            String protocol=Objects.requireNonNull(version.get());
            if (protocol.isBlank() || !server.test(protocol) || !client.test(protocol) ||
                    server.test(protocol+"_mismatch") || client.test(protocol+"_mismatch"))
                throw new IllegalArgumentException("Unsupported Forge version negotiation "+id);
            Channel channel=new Channel(id,protocol);
            var active=ModLoadingContext.get().getActiveContainer();
            if (!active.getModId().equals(id.getNamespace())) throw new IllegalStateException("Incorrect channel owner "+id);
            active.getEventBus().addListener(RegisterPayloadHandlersEvent.class, channel::register);
            return channel;
        }
    }

    public static final class Channel {
        final ResourceLocation id;
        final String version;
        final List<Message<?>> messages=new ArrayList<>();
        private boolean sealed;
        private Channel(ResourceLocation id,String version) { this.id=id; this.version=version; }

        public <T extends CustomPacketPayload> MessageBuilder<T> messageBuilder(Class<T> type,int index,Direction flow) {
            if (index<0 || sealed || !CustomPacketPayload.class.isAssignableFrom(type))
                throw new IllegalArgumentException("Invalid Forge registration "+type+" #"+index);
            return new MessageBuilder<>(this,type,index,Objects.requireNonNull(flow));
        }

        // The old overload omits direction. Only accept classes whose actual
        // send sites were checked and marked when upgrading the Forge jar.
        public <T extends LegacyPayload> MessageBuilder<T> registerMessage(int index,Class<T> type,
                BiConsumer<T,FriendlyByteBuf> encoder,Function<FriendlyByteBuf,T> decoder,
                BiConsumer<T,Supplier<Context>> handler) {
            boolean toServer=Serverbound.class.isAssignableFrom(type);
            if (toServer==Clientbound.class.isAssignableFrom(type))
                throw new IllegalArgumentException("Unresolved play direction "+type);
            MessageBuilder<T> binding=messageBuilder(type,index,toServer?Direction.PLAY_TO_SERVER:Direction.PLAY_TO_CLIENT)
                    .encoder(encoder).decoder(decoder).consumerMainThread(handler);
            binding.add();
            return binding;
        }

        void register(RegisterPayloadHandlersEvent event) {
            if (messages.isEmpty() || sealed) throw new IllegalStateException("Invalid channel state "+id);
            sealed=true;
            var registrar=event.registrar("layerport_47_"+version).executesOn(HandlerThread.MAIN);
            for (var message:messages) message.register(registrar);
            System.err.println("[LayerPort/121] Forge play channel "+id+" version="+version+" messages="+messages.size());
        }

        private CustomPacketPayload check(Object value,Direction flow) {
            Message<?> message=MESSAGES.get(value.getClass());
            if (!sealed || message==null || message.channel!=this || message.flow!=flow)
                throw new IllegalArgumentException("Payload direction or channel mismatch: "+value.getClass());
            return message.packet.cast(value);
        }

        public void sendToServer(Object value) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(check(value,Direction.PLAY_TO_SERVER));
        }

        public void send(Distributor.PacketTarget target,Object value) {
            var packet=check(value,Direction.PLAY_TO_CLIENT);
            if (target.player!=null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(target.player,packet);
                return;
            }
            var point=target.point;
            var world=Objects.requireNonNull(ServerLifecycleHooks.getCurrentServer().getLevel(point.world));
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayersNear(world,null,point.x,point.y,point.z,
                    point.distance,packet);
        }

        public static final class MessageBuilder<T extends CustomPacketPayload> {
            private final Channel owner;
            private final Class<T> type;
            private final int index;
            private final Direction flow;
            private BiConsumer<T,FriendlyByteBuf> encoder;
            private Function<FriendlyByteBuf,T> decoder;
            private BiConsumer<T,Supplier<Context>> handler;
            private MessageBuilder(Channel owner,Class<T> type,int index,Direction flow) {
                this.owner=owner; this.type=type; this.index=index; this.flow=flow;
            }
            public MessageBuilder<T> encoder(BiConsumer<T,FriendlyByteBuf> encoder) { this.encoder=encoder; return this; }
            public MessageBuilder<T> decoder(Function<FriendlyByteBuf,T> factory) { decoder=factory; return this; }
            public MessageBuilder<T> consumerMainThread(BiConsumer<T,Supplier<Context>> target) { handler=target; return this; }
            public void add() {
                ResourceLocation name=owner.id.withSuffix("/"+index);
                Message<T> message=new Message<>(owner,type,flow,new CustomPacketPayload.Type<>(name),
                        Objects.requireNonNull(encoder),Objects.requireNonNull(decoder),Objects.requireNonNull(handler));
                if (owner.sealed || MESSAGES.putIfAbsent(type,message)!=null || !IDS.add(name))
                    throw new IllegalStateException("Repeated Forge payload "+name);
                owner.messages.add(message);
            }
        }
    }

    private record Message<T extends CustomPacketPayload>(Channel channel,Class<T> packet,Direction flow,
            CustomPacketPayload.Type<T> type,BiConsumer<T,FriendlyByteBuf> encode,
            Function<FriendlyByteBuf,T> decode,BiConsumer<T,Supplier<Context>> handler) {
        void register(net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
            StreamCodec<RegistryFriendlyByteBuf,T> codec=StreamCodec.of((buf,value) -> encode.accept(packet.cast(value),buf),
                    buf -> packet.cast(Objects.requireNonNull(decode.apply(buf))));
            if (flow==Direction.PLAY_TO_SERVER) registrar.playToServer(type,codec,this::handle);
            else registrar.playToClient(type,codec,this::handle);
        }
        void handle(T value,IPayloadContext player) {
            Context context=new Context(player);
            handler.accept(value,()->context);
            if (!context.handled) throw new IllegalStateException("Unhandled Forge packet "+type.id());
        }
    }

    public static final class Distributor {
        public static final Distributor NEAR=new Distributor();
        public static final Distributor PLAYER=new Distributor();
        private Distributor() {}
        public record TargetPoint(double x,double y,double z,double distance,ResourceKey<Level> world) {
            public static Supplier<TargetPoint> p(double x,double y,double z,double distance,ResourceKey<Level> world) {
                return () -> new TargetPoint(x,y,z,distance,world);
            }
        }
        public record PacketTarget(TargetPoint point,ServerPlayer player) {
            public PacketTarget {
                if ((point==null)==(player==null)) throw new IllegalArgumentException("Expected a single distribution target");
            }
        }
        public PacketTarget with(Supplier<?> location) {
            Object value=Objects.requireNonNull(location.get());
            return this==PLAYER?new PacketTarget(null,(ServerPlayer)value):new PacketTarget((TargetPoint)value,null);
        }
    }
}
