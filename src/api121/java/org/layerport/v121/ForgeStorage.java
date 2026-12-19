package org.layerport.v121;

import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.function.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.common.util.INBTSerializable;
import net.neoforged.neoforge.fluids.FluidStack;

/** Registry-bearing reads for legacy SavedData factories. Never retain a world's
 * lookup between calls, including a failed factory or a nested load. */
public final class ForgeStorage {
    private static final class Decoding {
        final HolderLookup.Provider provider;
        boolean dirty;
        Decoding(HolderLookup.Provider provider) { this.provider=Objects.requireNonNull(provider); }
    }
    private static final ThreadLocal<Decoding> DECODING = new ThreadLocal<>();
    private ForgeStorage() {}

    /** A client can open different worlds during one JVM session. The source
     * add-on uses enum singletons for matter and an energy endpoint list.
     * Release those references after the world is flushed and before a new
     * server can populate them. Never clear on login or dimension changes. */
    public interface Session {
        void layerport$releaseChannels();
    }

    public static void clearChannels(List<? extends Map<?,?>> channels) {
        if (channels.size()!=10) throw new IllegalStateException("Expected ten transmitter channels");
        for (var channel:channels) channel.clear();
    }

    static void bind(Session instance) {
        var bus=net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        bus.addListener(net.neoforged.neoforge.event.server.ServerAboutToStartEvent.class,
                event -> instance.layerport$releaseChannels());
        bus.addListener(net.neoforged.neoforge.event.server.ServerStoppedEvent.class,
                event -> instance.layerport$releaseChannels());
    }

    public static <T extends SavedData> T computeIfAbsent(DimensionDataStorage data,Function<CompoundTag,T> load,
                                                          Supplier<T> init,String name) {
        // DimensionDataStorage can recover from a parser exception by creating
        // an empty instance. For a live inventory this would discard the server's data.
        java.util.concurrent.atomic.AtomicReference<RuntimeException> failure=new java.util.concurrent.atomic.AtomicReference<>();
        return data.computeIfAbsent(new SavedData.Factory<T>(() -> {
            if (failure.get()!=null) throw new IllegalStateException("Cannot restore "+name,failure.get());
            return init.get();
        },(tag,provider) -> {
            Decoding previous=DECODING.get();
            Decoding current=new Decoding(provider);
            DECODING.set(current);
            try {
                T result=Objects.requireNonNull(load.apply(tag));
                if (current.dirty) result.setDirty();
                return result;
            } catch (RuntimeException error) {
                failure.set(error);
                throw error;
            } finally {
                if (previous==null) DECODING.remove();
                else DECODING.set(previous);
            }
        }),name);
    }

    // SmartFluidTank.setFluid fires the original change callback while its
    // owning SavedData is still being constructed. Apply the mark on return.
    public static void markChanged(SavedData owner) {
        Decoding current=DECODING.get();
        if (current!=null) current.dirty=true;
        else Objects.requireNonNull(owner,"Missing inventory owner").setDirty();
    }

    public static <T extends Tag> void loadInventory(INBTSerializable<T> inventory,T tag) {
        HolderLookup.Provider provider=Objects.requireNonNull(DECODING.get(),"No SavedData lookup in scope").provider;
        inventory.deserializeNBT(provider,tag);
    }

    public static FluidStack loadFluid(HolderLookup.Provider provider,CompoundTag data) {
        if (data.isEmpty()) return FluidStack.EMPTY;
        if (!data.contains("Fluid",Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Expected 1.21 fluid tank data. Legacy saves require migration.");
        return FluidStack.parse(provider,data.getCompound("Fluid")).orElseThrow(
                () -> new IllegalArgumentException("Invalid saved fluid stack"));
    }
}
