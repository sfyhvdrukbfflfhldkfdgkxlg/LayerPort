package org.layerport.v121;

import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketSet;

/** Forge 47 identifies each ticket group by mod id. Keep the original mod's
 * validation callback and owner, using a stable named controller for storage. */
public final class ForgeTickets {
    private ForgeTickets() {}
    private static final Map<String,Binding> bindings=new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface LoadingValidationCallback {
        void validateTickets(ServerLevel level,TicketHelper tickets);
    }

    private static final class Binding {
        final TicketController controller;
        volatile LoadingValidationCallback callback;

        Binding(ResourceLocation key) {
            controller=new TicketController(key,(level,tickets) -> {
                var validator=callback;
                if (validator==null) throw new IllegalStateException("Missing ticket validator for "+key);
                validator.validateTickets(level,new TicketHelper(tickets));
            });
        }
    }

    static void register(IEventBus bus,String mod,String path) {
        var binding=new Binding(ResourceLocation.fromNamespaceAndPath(mod,path));
        if (bindings.putIfAbsent(mod,binding)!=null)
            throw new IllegalStateException("Duplicate Forge chunk controller "+mod);
        bus.addListener(RegisterTicketControllersEvent.class,event -> event.register(binding.controller));
    }

    private static Binding binding(String mod) {
        var binding=bindings.get(mod);
        if (binding==null) throw new IllegalArgumentException("No Forge chunk controller for "+mod);
        return binding;
    }

    public static synchronized void setForcedChunkLoadingCallback(String mod,LoadingValidationCallback callback) {
        var binding=binding(mod);
        if (binding.callback!=null) throw new IllegalStateException("Duplicate Forge chunk validator "+mod);
        binding.callback=Objects.requireNonNull(callback);
    }

    public static boolean forceChunk(ServerLevel level,String mod,BlockPos owner,int x,int z,boolean add,boolean ticking) {
        return binding(mod).controller.forceChunk(level,owner.immutable(),x,z,add,ticking);
    }

    public static boolean forceChunk(ServerLevel level,String mod,UUID owner,int x,int z,boolean add,boolean ticking) {
        return binding(mod).controller.forceChunk(level,owner,x,z,add,ticking);
    }

    public static boolean forceChunk(ServerLevel level,String mod,Entity owner,int x,int z,boolean add,boolean ticking) {
        return binding(mod).controller.forceChunk(level,owner,x,z,add,ticking);
    }

    public static final class TicketHelper {
        private final net.neoforged.neoforge.common.world.chunk.TicketHelper source;

        private TicketHelper(net.neoforged.neoforge.common.world.chunk.TicketHelper source) {
            this.source=source;
        }

        // Forge exposes (non-ticking, ticking) pairs. In 1.21 the same two
        // sets live in a record. Validation must still remove actual tickets.
        private static <T> Map<T,Pair<LongSet,LongSet>> pairs(Map<T,TicketSet> tickets) {
            Map<T,Pair<LongSet,LongSet>> result=new LinkedHashMap<>();
            tickets.forEach((owner,set) -> result.put(owner,Pair.of(set.nonTicking(),set.ticking())));
            return Collections.unmodifiableMap(result);
        }

        public Map<BlockPos,Pair<LongSet,LongSet>> getBlockTickets() { return pairs(source.getBlockTickets()); }
        public Map<UUID,Pair<LongSet,LongSet>> getEntityTickets() { return pairs(source.getEntityTickets()); }
        public void removeAllTickets(BlockPos owner) { source.removeAllTickets(owner); }
        public void removeAllTickets(UUID owner) { source.removeAllTickets(owner); }
        public void removeTicket(BlockPos owner,long chunk,boolean ticking) { source.removeTicket(owner,chunk,ticking); }
        public void removeTicket(UUID owner,long chunk,boolean ticking) { source.removeTicket(owner,chunk,ticking); }
    }
}
