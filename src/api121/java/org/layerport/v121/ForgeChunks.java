package org.layerport.v121;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.world.chunk.*;

/** Give each 1.20 chunk loader its own tickets. The original loop calls
 * ServerLevel.setChunkForced on 25 shared player tickets every tick. A
 * no-change write can reset the dirty bit and discard unrelated changes.
 * Keep the original radius computation and use full-ticking block tickets. */
public final class ForgeChunks {
    private static final ResourceLocation BLOCK=ResourceLocation.parse("createendertransmission:chunk_loader");
    private static final TicketController CONTROLLER=new TicketController(BLOCK,ForgeChunks::validate);
    private ForgeChunks() {}

    static void register(IEventBus bus) {
        bus.addListener(RegisterTicketControllersEvent.class,event -> event.register(CONTROLLER));
    }

    private static boolean nearby(BlockPos pos,int x,int z) {
        return Math.abs((long)(pos.getX()>>4)-x)<=2 && Math.abs((long)(pos.getZ()>>4)-z)<=2;
    }

    private static void validate(ServerLevel world,TicketHelper helper) {
        var block=BuiltInRegistries.BLOCK.getOptional(BLOCK).orElseThrow();
        helper.getEntityTickets().keySet().forEach(helper::removeAllTickets);
        helper.getBlockTickets().forEach((pos,set) -> {
            if (!world.isInWorldBounds(pos) || !world.getBlockState(pos).is(block)) {
                helper.removeAllTickets(pos);
                return;
            }
            for (long chunk:set.nonTicking().toLongArray()) helper.removeTicket(pos,chunk,false);
            for (long chunk:set.ticking().toLongArray()) {
                if (!nearby(pos,ChunkPos.getX(chunk),ChunkPos.getZ(chunk))) helper.removeTicket(pos,chunk,true);
            }
        });
    }

    public static boolean force(ServerLevel world,int x,int z,boolean add,BlockPos owner) {
        if (!world.getServer().isSameThread() || !nearby(owner,x,z))
            throw new IllegalStateException("Invalid block ticket "+owner+" -> "+x+","+z);
        return CONTROLLER.forceChunk(world,owner.immutable(),x,z,add,true);
    }
}
