package io.layerport;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.Stream;

/** Contracts implemented by the independent runtime. Foreign references are linked to these types via ASM. */
public final class Bridge {
    public static <T> Supplier<T> constant(T value) { return () -> value; }
    public interface Common { void onInitialize(); }
    public interface Client { void onInitializeClient(); }
    public interface Dedicated { void onInitializeServer(); }
    public interface PreLaunch { void onPreLaunch(); }
    public interface Extension {}
    public interface ScreenFactory<T> extends Extension {
        T createScreen(Container owner,T parent);
        static Optional<ScreenFactory<?>> getForMod(Archives.Descriptor mod) {
            return Loading.get().getModContainerById(mod.getModId())
                    .flatMap(c->c.getCustomExtension(ScreenFactory.class))
                    .map(f->(ScreenFactory<?>)f);
        }
    }

    public static final class Container {
        final Mod mod;
        final Events bus;
        private final String id;
        private final Map<Class<?>,Supplier<? extends Extension>> extensions=new ConcurrentHashMap<>();
        public <T extends Extension> void registerExtensionPoint(Class<T> type,Supplier<T> factory) {
            Objects.requireNonNull(factory);
            if (extensions.putIfAbsent(Objects.requireNonNull(type),factory)!=null)
                throw new IllegalStateException(id+" duplicate extension "+type.getName());
        }
        public <T extends Extension> void registerExtensionPoint(Class<T> type,T extension) {
            T value=type.cast(Objects.requireNonNull(extension));
            registerExtensionPoint(type,(Supplier<T>)()->value);
        }
        public <T extends Extension> Optional<T> getCustomExtension(Class<T> type) {
            Supplier<? extends Extension> supplier=extensions.get(type);
            return supplier==null ? Optional.empty() : Optional.of(type.cast(supplier.get()));
        }
        final Queue<Message> messages = new ConcurrentLinkedQueue<>();
        Container(Mod mod) { this(mod,mod.id,new EventBus()); }
        Container(Mod mod,String id,Events bus) { this.mod=mod;this.id=id;this.bus=bus; }
        public String getModId() { return id; }
        public Archives.Descriptor getModInfo() { return Loading.get().getModFileInfo(id); }
        public Events getEventBus() { return bus; }
        public Events getModEventBus() { return bus; }
        public static Container get() {
            Container container = RuntimeHost.active.get();
            if (container == null) throw new IllegalStateException("Outside mod construction");
            return container;
        }
    }

    public static class Event {
        private boolean cancelled;
        public boolean isCancelable() { return this instanceof Cancellable; }
        public boolean isCanceled() { return cancelled; }
        public void setCanceled(boolean cancel) {
            if (!isCancelable()) throw new UnsupportedOperationException("不可取消的事件 " + getClass());
            cancelled = cancel;
        }
    }

    public static final class Pickup extends Event implements Cancellable {
        private final Object player, orb;
        public Pickup(Object player, Object orb) {
            this.player = Objects.requireNonNull(player);
            this.orb = Objects.requireNonNull(orb);
        }
        public Object getEntity() { return player; }
        public Object getOrb() { return orb; }
    }

    public static abstract class Lifecycle extends Event {
        final Container owner;
        final List<Runnable> work = new ArrayList<>();
        Lifecycle(Container owner) { this.owner = owner; }
        public Stream<Message> getIMCStream() { return Messages.take(owner, method -> true); }
        public Stream<Message> getIMCStream(Predicate<String> methods) { return Messages.take(owner, methods); }
        public CompletableFuture<Void> enqueueWork(Runnable task) {
            CompletableFuture<Void> future = new CompletableFuture<>();
            work.add(() -> {
                try { task.run(); future.complete(null); }
                catch (RuntimeException | Error problem) { future.completeExceptionally(problem); throw problem; }
            });
            return future;
        }
        void drain() { for (Runnable runnable : work) runnable.run(); }
    }
    public static final class Setup extends Lifecycle { Setup(Container owner) { super(owner); } }
    public static final class Enqueue extends Lifecycle { Enqueue(Container owner) { super(owner); } }
    public static final class Process extends Lifecycle { Process(Container owner) { super(owner); } }
    public static final class Complete extends Lifecycle { Complete(Container owner) { super(owner); } }
    public static final class Message {
        private final String sender, recipient, method;
        private final Supplier<?> value;
        public Message(String sender,String recipient,String method,Supplier<?> value) {
            this.sender=Objects.requireNonNull(sender);
            this.recipient=Objects.requireNonNull(recipient);
            this.method=Objects.requireNonNull(method);
            this.value=Objects.requireNonNull(value);
        }
        public String senderModId() { return sender; }
        public String getSenderModId() { return sender; }
        public String modId() { return recipient; }
        public String getModId() { return recipient; }
        public String method() { return method; }
        public String getMethod() { return method; }
        public Supplier<?> getMessageSupplier() { return value; }
        public Supplier<?> messageSupplier() { return value; }
    }

    public static final class Messages {
        private static Container owner(String name) {
            RuntimeHost host=RuntimeHost.instance;
            return host.containers.get(host.plan.byId.get(name));
        }
        public static boolean sendTo(String target,String method,Supplier<?> value) {
            return sendTo(Container.get().getModId(),target,method,value);
        }
        public static boolean sendTo(String from,String target,String method,Supplier<?> value) {
            Container recipient=owner(target);
            if (recipient!=null) return recipient.messages.offer(new Message(from,target,method,value));
            RuntimeHost host=RuntimeHost.instance;
            if (host.game.api==null) return false;
            try {
                Class<?> api=Class.forName("net.neoforged.fml.InterModComms",true,host.loader);
                return (Boolean)api.getMethod("sendTo",String.class,String.class,String.class,Supplier.class)
                        .invoke(null,from,target,method,value);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Cannot dispatch IMC to "+target,ex);
            }
        }
        static Stream<Message> take(Container owner,Predicate<String> methods) {
            return owner==null ? Stream.empty() : owner.messages.stream()
                    .filter(m -> methods.test(m.method())).filter(owner.messages::remove);
        }
        public static Stream<Message> getMessages(String target) { return getMessages(target, m -> true); }
        public static Stream<Message> getMessages(String target,Predicate<String> methods) {
            return take(owner(target),methods);
        }
    }
    public static final class ClientSetup extends Lifecycle { ClientSetup(Container owner) { super(owner); } }
    public static final class ServerSetup extends Lifecycle { ServerSetup(Container owner) { super(owner); } }

    public static final class ServerStarting extends Event {
        private final Object server;
        ServerStarting(Object server) { this.server=Objects.requireNonNull(server); }
        public Object getServer() { return server; }
    }

    public static final class RegisterCommands extends Event {
        final Object dispatcher;
        RegisterCommands(Object dispatcher) { this.dispatcher = dispatcher; }
        public Object getDispatcher() { return dispatcher; }
    }

    public interface Events {
        void register(Object receiver);
        void unregister(Object receiver);
        <T> void addListener(Class<T> type, Consumer<T> consumer);
        <T> void addListener(Priority priority, boolean cancelled, Class<T> type, Consumer<T> consumer);
        <T> void addInferred(Consumer<T> consumer, Class<T> type);
        <T> void addInferred(Priority priority, Consumer<T> consumer, Class<T> type);
        <T> void addInferred(Priority priority, boolean cancelled, Consumer<T> consumer, Class<T> type);
        boolean post(Event event);
        default Event postNeo(Event event) { post(event); return event; }
    }

    public static final Events EVENT_BUS = new EventBus();

    public enum Priority { HIGHEST, HIGH, NORMAL, LOW, LOWEST }
    static final class Subscription {
        final Priority priority;
        final boolean receiveCanceled;
        Subscription(Priority priority, boolean receiveCanceled) {
            this.priority = priority;
            this.receiveCanceled = receiveCanceled;
        }
    }

    private static final class Listener {
        final Object receiver;
        final Class<?> type;
        final Consumer<Object> call;
        final Subscription settings;
        Listener(Object receiver, Class<?> type, Subscription settings, Consumer<Object> call) {
            this.receiver = receiver; this.type = type; this.call = call;
            this.settings = settings;
        }
    }
    static final class EventBus implements Events {
        final List<Listener> listeners = new CopyOnWriteArrayList<>();
        private synchronized void insert(Listener listener) {
            int i = 0;
            for (Listener old : listeners) {
                if (old.settings.priority.compareTo(listener.settings.priority) > 0) break;
                i++;
            }
            listeners.add(i, listener);
        }
        public <T> void addInferred(Consumer<T> consumer, Class<T> type) { addListener(type, consumer); }
        public <T> void addInferred(Priority p, Consumer<T> consumer, Class<T> type) {
            addListener(p, false, type, consumer);
        }
        public <T> void addInferred(Priority p, boolean cancelled, Consumer<T> consumer, Class<T> type) {
            addListener(p, cancelled, type, consumer);
        }
        public <T> void addListener(Class<T> type, Consumer<T> consumer) {
            addListener(Priority.NORMAL, false, type, consumer);
        }
        public <T> void addListener(Priority p, boolean cancelled, Class<T> type, Consumer<T> consumer) {
            insert(new Listener(consumer, type, new Subscription(p, cancelled), e -> consumer.accept(type.cast(e))));
        }
        public void register(Object receiver) {
            boolean statics = receiver instanceof Class;
            Class<?> type = statics ? (Class<?>)receiver : receiver.getClass();
            Map<String,Subscription> methods = RuntimeHost.instance.subscribers.get(type.getName());
            if (methods == null) {
                if (RuntimeHost.instance.classes.containsKey(type.getName())) {
                    Main.log("register %s: no declared @SubscribeEvent listeners", type.getName());
                    return;
                }
                throw new IllegalArgumentException("没有可适配的 @SubscribeEvent " + type);
            }
            int registered = 0;
            for (Method method : type.getDeclaredMethods()) {
                Subscription s = methods.get(method.getName() + org.objectweb.asm.Type.getMethodDescriptor(method));
                if (s == null || statics != Modifier.isStatic(method.getModifiers())) continue;
                if (method.getParameterCount() != 1) throw new IllegalArgumentException("事件签名错误 " + method);
                method.setAccessible(true);
                insert(new Listener(receiver, method.getParameterTypes()[0], s, event -> {
                    try { method.invoke(statics ? null : receiver, event); }
                    catch (ReflectiveOperationException ex) { throw new IllegalStateException("事件回调失败 " + method, ex); }
                }));
                registered++;
            }
            if (registered == 0) throw new IllegalArgumentException("没有匹配的事件订阅方法 " + type);
        }
        public synchronized void unregister(Object receiver) { listeners.removeIf(l -> l.receiver == receiver); }
        public boolean post(Event event) {
            Objects.requireNonNull(event);
            for (Listener listener : listeners)
                if (listener.type.isInstance(event) && (!event.isCanceled() || listener.settings.receiveCanceled))
                    listener.call.accept(event);
            if (event instanceof Lifecycle) ((Lifecycle)event).drain();
            return event.isCanceled();
        }
    }
    public interface Cancellable { boolean isCanceled(); void setCanceled(boolean cancel); }
}
