package io.layerport;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

/**
 * A deferred registration is tied to a mod bus. No wrappers escape into the vanilla
 * registry. Suppliers see the actual previously registered game objects.
 */
public final class Registers {
    public enum Key { BLOCKS, ITEMS }
    public static final Key BLOCKS = Key.BLOCKS, ITEMS = Key.ITEMS;
    private static RegistryHost host() { return RuntimeHost.instance.registry; }

    public static final class Holder<T> implements Supplier<T> {
        final String id;
        private T object;
        private Object location;
        Holder(String id) { this.id = id; }
        void bind(T object, Object location) {
            if (this.object != null) throw new IllegalStateException("重复赋值 " + id);
            this.object = Objects.requireNonNull(object);
            this.location = location;
        }
        public boolean isPresent() { return object != null; }
        public boolean isBound() { return isPresent(); }
        public Object getId() { return location == null ? host().location(id) : location; }
        public T value() { return get(); }
        @Override public T get() {
            if (object == null) throw new IllegalStateException("尚未注册 " + id);
            return object;
        }
    }

    private static final class Task<T> {
        final Holder<T> holder;
        final Function<Object,T> factory;
        Task(String id, Function<Object,T> factory) { this.factory = factory; holder = new Holder<>(id); }
        void run(Key key) {
            Object location = host().location(holder.id);
            T value = host().make(key, location, factory);
            host().add(key, holder.id, value);
            holder.bind(value, location);
        }
    }

    public static final class Deferred {
        final Key key;
        final String namespace;
        private final Map<String,Task<?>> tasks = new LinkedHashMap<>();
        boolean attached, fired;
        private Deferred(Key key, String namespace) {
            this.key = Objects.requireNonNull(key);
            if (!namespace.matches("[a-z0-9._-]+")) throw new IllegalArgumentException("Invalid namespace " + namespace);
            this.namespace = namespace;
            host().declare(this);
        }
        public static Deferred create(Key key, String namespace) { return new Deferred(key,namespace); }
        public static Deferred create(Object key, String namespace) { return new Deferred(host().match(key),namespace); }
        public static Deferred createBlocks(String namespace) { return new Deferred(BLOCKS,namespace); }
        public static Deferred createItems(String namespace) { return new Deferred(ITEMS,namespace); }
        public String getNamespace() { return namespace; }

        public <T> Holder<T> register(String name, Supplier<T> factory) {
            Objects.requireNonNull(factory);
            return register(name, location -> factory.get());
        }
        public <T> Holder<T> register(String name, Function<Object,T> factory) {
            if (fired || host().closed) throw new IllegalStateException("注册阶段已结束 " + namespace);
            if (!name.matches("[a-z0-9._/-]+")) throw new IllegalArgumentException("Invalid registry path " + name);
            Task<T> task = new Task<>(namespace + ":" + name, Objects.requireNonNull(factory));
            if (tasks.putIfAbsent(name, task) != null) throw new IllegalArgumentException("重复注册 " + task.holder.id);
            return task.holder;
        }
        public Holder<Object> registerSimpleBlock(String name, Object properties) {
            if (key != BLOCKS) throw new IllegalStateException("Expected block register");
            return register(name, () -> host().newBlock(properties));
        }
        public Holder<Object> registerSimpleItem(String name, Object properties) {
            if (key != ITEMS) throw new IllegalStateException("Expected item register");
            return register(name, () -> host().newItem(properties));
        }
        public Holder<Object> registerSimpleBlockItem(String name, Supplier<?> block) {
            if (key != ITEMS) throw new IllegalStateException("Expected item register");
            return register(name, () -> host().newBlockItem(block.get()));
        }
        public Holder<Object> registerSimpleBlockItem(Holder<?> block) {
            return registerSimpleBlockItem(block.id.substring(block.id.indexOf(':')+1),block);
        }
        public void register(Bridge.Events bus) {
            if (attached || host().closed) throw new IllegalStateException("注册表重复绑定 " + namespace);
            if (!host().modBus(bus)) throw new IllegalArgumentException("需要模组生命周期总线 " + namespace);
            attached = true;
            bus.addListener(Registration.class, event -> {
                if (event.key != key) return;
                if (fired) throw new IllegalStateException("重复注册事件 " + namespace);
                fired = true;
                for (Task<?> task : tasks.values()) task.run(key);
            });
        }
        int size() { return tasks.size(); }
    }

    public static final class Registration extends Bridge.Event {
        final Key key;
        Registration(Key key) { this.key = key; }
        public Object getRegistryKey() { return host().key(key); }
    }

    public static final class Tab extends Bridge.Event {
        private final Object tab, key, output;
        Tab(Object tab, Object key, Object output) { this.tab = tab; this.key = key; this.output = output; }
        public Object getTabKey() { return key; }
        public Object getTab() { return tab; }
        public void accept(Object value) { host().accept(output,value); }
        public void accept(Supplier<?> value) { accept(value.get()); }
    }

    public static void onTab(Object tab, Object output) {
        RegistryHost state = host();
        if (state.declarations.isEmpty() && !state.hasTabListeners) return;
        state.tab(tab,output);
    }
    public static void onItem(Object item, Object properties) { host().prepareItem(item, properties); }
    public static void onBlock(Object properties) { host().prepareBlock(properties); }
    public static void onFuel(Map<Object,Integer> fuels) { host().fuels(fuels); }

    /**
     * Forge 1.20 multiplies XP before the vanilla durability calculation, NeoForge 1.21
     * scales the enchantment result. Respect an override on the actual item first.
     */
    public static float xpRepairForge(Object stack) { return host().ratio(stack,2.0f); }
    public static float xpRepairNeo(Object stack) { return host().ratio(stack,1.0f); }
}
