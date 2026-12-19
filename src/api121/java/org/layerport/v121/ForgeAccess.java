package org.layerport.v121;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.FileConfig;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.FlowingFluid;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.config.*;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.capabilities.*;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.conditions.ICondition;
import net.neoforged.neoforge.items.IItemHandler;

/** Lifecycle and game access for audited Forge 47 classes on the named 21.1 image. */
public final class ForgeAccess {
    private ForgeAccess() {}
    private static final java.util.Map<IConfigSpec,ModConfig> EARLY =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    public static void registerConfig(ModLoadingContext context, ModConfig.Type type, IConfigSpec spec) {
        var owner = context.getActiveContainer();
        if (type == ModConfig.Type.COMMON && !spec.isEmpty())
            EARLY.put(spec, ConfigTracker.INSTANCE.registerConfig(type, spec, owner));
        else owner.registerConfig(type, spec);
    }

    public static void registerConfig(ModLoadingContext context, ModConfig.Type type, IConfigSpec spec, String filename) {
        context.getActiveContainer().registerConfig(type,spec,filename);
    }

    public interface ConditionSerializer<C extends ICondition> {
        ResourceLocation getID();
        C read(JsonObject row);
        void write(JsonObject row,C value);
    }

    public interface Condition extends ICondition {
        ResourceLocation getID();
        @Override default com.mojang.serialization.MapCodec<? extends ICondition> codec() {
            return net.neoforged.neoforge.registries.NeoForgeRegistries.CONDITION_SERIALIZERS.getOptional(getID()).orElseThrow();
        }
    }

    public static <C extends ICondition> ConditionSerializer<C> register(ConditionSerializer<C> serializer) {
        // The only reviewed custom condition has no parameters. Verify both
        // directions of its original JSON representation before registering.
        ResourceLocation id=serializer.getID();
        var object=new JsonObject();
        C condition=Objects.requireNonNull(serializer.read(object));
        serializer.write(object,condition);
        if (!object.isEmpty() || !(condition instanceof Condition original) || !id.equals(original.getID()))
            throw new IllegalArgumentException("Expected an unparameterized Forge condition "+id);
        net.minecraft.core.Registry.register(net.neoforged.neoforge.registries.NeoForgeRegistries.CONDITION_SERIALIZERS,
                id,com.mojang.serialization.MapCodec.unit(() -> serializer.read(new JsonObject())));
        System.err.println("[LayerPort/121] Forge condition codec registered "+id);
        return serializer;
    }

    /** A Forge 47 serializer registered during mod construction must defer
     * registry insertion until the 21.1 condition registry event. */
    public static <C extends ICondition> ConditionSerializer<C> fluidCondition(ConditionSerializer<C> serializer,
                                                                              IEventBus bus) {
        var id=serializer.getID();
        var codec=ResourceLocation.CODEC.fieldOf("fluidTag").xmap(key -> {
            JsonObject row=new JsonObject();
            row.addProperty("fluidTag",key.toString());
            C value=Objects.requireNonNull(serializer.read(row));
            if (!(value instanceof Condition original) || !id.equals(original.getID()))
                throw new IllegalArgumentException("Invalid Forge tag condition "+id);
            return value;
        },value -> {
            JsonObject row=new JsonObject();
            serializer.write(row,value);
            if (row.size()!=1) throw new IllegalArgumentException("Invalid Forge tag condition "+row);
            return ResourceLocation.parse(row.get("fluidTag").getAsString());
        });
        bus.addListener(net.neoforged.neoforge.registries.RegisterEvent.class,event ->
                event.register(net.neoforged.neoforge.registries.NeoForgeRegistries.Keys.CONDITION_CODECS,id,()->codec));
        return serializer;
    }

    public static boolean processConditions(JsonObject row,String name,ICondition.IContext context) {
        if (!row.has(name)) return true;
        for (var entry:row.getAsJsonArray(name))
            if (!ICondition.CODEC.parse(JsonOps.INSTANCE,entry).getOrThrow().test(context)) return false;
        return true;
    }

    public static void loadConfig(ModConfigSpec spec, CommentedConfig input) {
        if (!(input instanceof FileConfig file))
            throw new IllegalArgumentException("Expected a writable Forge configuration file");
        var owner = Objects.requireNonNull(EARLY.remove(spec), "Unregistered early Forge spec");
        // The addon opens a synchronous REPLACE autosaver during construction.
        // Apply the target spec to that owner. An atomic replace by a second
        // writer fails on Windows while the legacy file is being initialized.
        var path = file.getNioPath();
        try (file) {
            if (!spec.isCorrect(input)) {
                System.err.println("[LayerPort/121] Correcting early Forge configuration " + path.getFileName());
                spec.correct(input);
                file.save();
            }
        }
        // ILoadedConfig is sealed. Use FML's actual value holder, file and event owner.
        // Normal lifecycle loading will attach the watched copy to the same spec.
        try {
            CommentedConfig data;
            try (var source = java.nio.file.Files.newBufferedReader(path)) {
                data = new com.electronwill.nightconfig.toml.TomlParser().parse(source);
            }
            if (!spec.isCorrect(data)) throw new IllegalStateException("Could not persist corrected Forge spec " + path);
            var holder = Class.forName("net.neoforged.fml.config.LoadedConfig")
                    .asSubclass(IConfigSpec.ILoadedConfig.class)
                    .getDeclaredConstructor(CommentedConfig.class, java.nio.file.Path.class, ModConfig.class);
            holder.setAccessible(true);
            spec.acceptConfig(holder.newInstance(data, path, owner));
        } catch (ReflectiveOperationException | java.io.IOException error) {
            throw new IllegalStateException("Cannot attach Forge config " + path, error);
        }
    }

    public static void unsafeRunWhenOn(Dist requested, Supplier<Runnable> action) {
        if (FMLEnvironment.dist == requested) action.get().run();
    }

    /** Forge EventBus 6 enumerates public methods. NeoForge rejects a registration
     * with zero subscribers. Count candidates before handing the object to it. */
    public static void register(IEventBus bus, Object target) {
        Objects.requireNonNull(bus);
        boolean statics = target instanceof Class<?>;
        Class<?> type = statics ? (Class<?>)target : target.getClass();
        int candidates = 0;
        for (var method : type.getMethods()) {
            if (java.lang.reflect.Modifier.isStatic(method.getModifiers()) != statics) continue;
            if (method.isAnnotationPresent(net.neoforged.bus.api.SubscribeEvent.class)) candidates++;
        }
        System.err.println("[LayerPort/121] Forge EventBus " + type.getName() + " public subscribers=" + candidates);
        if (candidates != 0) bus.register(target);
    }

    public static JsonObject serialize(ICondition condition) {
        return ICondition.CODEC.encodeStart(JsonOps.INSTANCE, condition).getOrThrow().getAsJsonObject();
    }

    public static FlowingFluid getFluid(LiquidBlock block) {
        return (FlowingFluid)block.defaultBlockState().getFluidState().getType();
    }

    public static int getBurnTime(net.minecraft.world.item.ItemStack stack,
                                  net.minecraft.world.item.crafting.RecipeType<?> kind) {
        return stack.getBurnTime(kind);
    }

    public static net.minecraft.resources.ResourceKey<net.minecraft.world.item.CreativeModeTab> searchTab() {
        return net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.CREATIVE_MODE_TAB,
                ResourceLocation.withDefaultNamespace("search"));
    }

    public static ItemInteractionResult itemResult(InteractionResult value) {
        return switch (value) {
            case SUCCESS, SUCCESS_NO_ITEM_USED -> ItemInteractionResult.SUCCESS;
            case CONSUME -> ItemInteractionResult.CONSUME;
            case CONSUME_PARTIAL -> ItemInteractionResult.CONSUME_PARTIAL;
            case FAIL -> ItemInteractionResult.FAIL;
            // The Forge callback already ran. A second default use would run it twice.
            case PASS -> ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        };
    }

    /** The owner exposes the Forge method and owns invalidation. The NeoForge
     * capability cache owns lookups and is invalidated on chunk/block changes. */
    public interface Source {
        Lazy<?> getCapability(BlockCapability<?, ?> cap, Direction side);
    }

    public static final class Lazy<T> implements ICapabilityInvalidationListener {
        private Supplier<? extends T> initializer;
        private T value;
        private List<Consumer<? super Lazy<T>>> listeners;
        private List<java.lang.ref.WeakReference<BlockEntity>> providers;

        private Lazy(Supplier<? extends T> initializer) { this.initializer = initializer; }
        public static <T> Lazy<T> of(Supplier<T> init) { return new Lazy<>(Objects.requireNonNull(init)); }
        public static <T> Lazy<T> empty() { return new Lazy<>(null); }
        @SuppressWarnings("unchecked")
        public <R> Lazy<R> cast() { return (Lazy<R>)this; }

        public synchronized boolean isPresent() { return initializer!=null || value!=null; }
        public T orElse(T other) {
            T t=resolve();
            return t==null ? other : t;
        }
        public <R> Optional<R> map(Function<? super T,? extends R> fn) {
            return Optional.ofNullable(resolve()).map(fn);
        }
        public void addListener(Consumer<? super Lazy<T>> fn) {
            Objects.requireNonNull(fn);
            synchronized (this) {
                if (isPresent()) {
                    if (listeners==null) listeners=new ArrayList<>();
                    listeners.add(fn);
                    return;
                }
            }
            fn.accept(this);
        }
        synchronized void provider(BlockEntity entity) {
            if (!isPresent()) return;
            if (providers==null) providers=new ArrayList<>();
            providers.removeIf(r -> r.get()==null);
            for (var ref:providers) if (ref.get()==entity) return;
            providers.add(new java.lang.ref.WeakReference<>(entity));
        }
        public boolean onInvalidate() {
            invalidate();
            // A Forge optional is single-use. The consumer must re-query.
            return false;
        }
        public void invalidate() {
            List<Consumer<? super Lazy<T>>> callbacks;
            List<java.lang.ref.WeakReference<BlockEntity>> owners;
            synchronized (this) {
                if (!isPresent()) return;
                initializer=null;
                value=null;
                callbacks=listeners;listeners=null;
                owners=providers;providers=null;
            }
            if (owners!=null) for (var ref:owners) {
                var entity=ref.get();
                if (entity!=null && entity.hasLevel()) entity.invalidateCapabilities();
            }
            if (callbacks!=null) for (var fn:callbacks) fn.accept(this);
        }

        public synchronized T resolve() {
            if (initializer != null) {
                T t = Objects.requireNonNull(initializer.get(), "Forge capability factory returned null");
                if (initializer != null) value = t;
                initializer = null;
            }
            return value;
        }
    }

    public static boolean isItemHandlerCap(BlockEntity entity, BlockCapability<?, ?> cap) {
        return !entity.isRemoved() && cap == Capabilities.ItemHandler.BLOCK;
    }

    public static boolean isFluidHandlerCap(BlockEntity entity, BlockCapability<?, ?> cap) {
        return !entity.isRemoved() && cap == Capabilities.FluidHandler.BLOCK;
    }

    /** Only items are registered by this adapter. Allow other native providers to
     * supply a different capability. Never re-enter the provider for the item case. */
    public static Lazy<?> inherited(BlockEntity entity, BlockCapability<?, Direction> cap, Direction side) {
        var world = entity.getLevel();
        if (entity.isRemoved() || world == null || cap == Capabilities.ItemHandler.BLOCK ||
                cap == Capabilities.FluidHandler.BLOCK) return Lazy.empty();
        Object inherited = world.getCapability(cap, entity.getBlockPos(), entity.getBlockState(), entity, side);
        return inherited == null ? Lazy.empty() : Lazy.of(() -> inherited);
    }

    static void registerItemProvider(IEventBus bus, ResourceLocation name) {
        register(bus,name,Capabilities.ItemHandler.BLOCK,IItemHandler.class);
    }

    static void registerFluidProvider(IEventBus bus, ResourceLocation name) {
        register(bus,name,Capabilities.FluidHandler.BLOCK,net.neoforged.neoforge.fluids.capability.IFluidHandler.class);
    }

    static <T> void register(IEventBus bus,ResourceLocation name,BlockCapability<T,Direction> capability,Class<T> target) {
        bus.addListener(RegisterCapabilitiesEvent.class, event -> {
            var type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(name).orElseThrow(
                () -> new IllegalStateException("Missing migrated block entity " + name));
            event.registerBlockEntity(capability, type, (entity, direction) -> {
                Lazy<?> handler = ((Source)entity).getCapability(capability, direction);
                handler.provider(entity);
                return target.cast(handler.resolve());
            });
            System.err.println("[LayerPort/121] Forge capability registered " + name + " " + target.getSimpleName());
        });
    }
}
