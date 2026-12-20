package org.layerport.tests;

import com.google.gson.JsonObject;
import com.hlysine.create_power_loader.content.LoaderType;
import com.hlysine.create_power_loader.content.trains.*;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.*;
import com.simibubi.create.content.trains.graph.*;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.track.TrackMaterial;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.commands.Commands;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Test-only straight track graph. All entity, motion, ticket and save handlers are the originals. */
final class RailMotion {
    static final UUID GRAPH=new UUID(21,9001), STATION=new UUID(22,9002),
            TRAIN=new UUID(23,9003), OWNER=new UUID(24,9004);
    private static final BlockPos START=new BlockPos(648,193,-508);
    private static final BlockPos STOP=START.south(2);
    private int remaining;
    private double throttle;

    RailMotion() {
        NeoForge.EVENT_BUS.addListener(this::commands);
        NeoForge.EVENT_BUS.addListener(this::drive);
    }

    private void commands(RegisterCommandsEvent event) {
        var command=Commands.literal("lprail").requires(source->
                source.hasPermission(4) && source.getEntity()==null && source.getServer().isDedicatedServer());
        for (String action:List.of("assemble","brass","depart","forward","backward","dock","detach","dismantle","read")) {
            command.then(Commands.literal(action).executes(ctx->{
                try {
                    handle(ctx.getSource().getServer().overworld(),action);
                    return 1;
                } catch (Exception e) {
                    e.printStackTrace();
                    System.out.println("LP_MOTION_FAILED "+action+" "+e);
                    return 0;
                }
            }));
        }
        event.getDispatcher().register(command);
    }

    private static Train train() {
        Train train=Create.RAILWAYS.trains.get(TRAIN);
        if (train==null || train.invalid || train.derailed || train.graph==null || !train.graph.id.equals(GRAPH)
                || train.carriages.size()!=1) throw new IllegalStateException("Invalid train "+train);
        return train;
    }

    private static GlobalStation station(Train train) {
        return train.graph.getPoint(EdgePointType.STATION,STATION);
    }

    private void drive(ServerTickEvent.Pre tick) {
        if (remaining==0) return;
        Train t=train();
        t.manualTick=true;
        t.speed=t.targetSpeed=remaining>1?throttle:0;
        remaining--;
    }

    private void handle(ServerLevel level,String action) throws Exception {
        if (remaining!=0 && !action.equals("read")) throw new IllegalStateException("Still moving");
        if (action.equals("assemble")) assemble(level);
        if (action.equals("read")) {
            System.out.println("LP_MOTION_DATA "+report());
            return;
        }
        Train t=train();
        GlobalStation s=station(t);
        switch (action) {
            case "assemble" -> { }
            case "brass" -> {
                var loader=((CPLGlobalStation)s).getLoader();
                loader.addAttachment(LoaderType.BRASS,STOP.east());
                // An out-of-range attachment must be pruned by the add-on on the next tick.
                loader.addAttachment(LoaderType.BRASS,STOP.east(48));
            }
            case "depart" -> t.leaveStation();
            case "forward", "backward" -> {
                if (t.getCurrentStation()!=null) throw new IllegalStateException("Still docked");
                throttle=action.equals("forward")?.5:-.5;
                remaining=161;
            }
            case "dock" -> {
                s.reserveFor(t);
                t.arriveAt(s);
            }
            case "detach" -> {
                s.blockEntityRemoved(STOP,true);
                t.leaveStation();
            }
            case "dismantle" -> {
                if (!t.disassemble(Direction.EAST,START)) throw new IllegalStateException("Cannot disassemble train");
                Create.RAILWAYS.removeGraphAndGroup(t.graph);
            }
            default -> throw new IllegalArgumentException(action);
        }
        System.out.println("LP_MOTION_OK "+action);
    }

    private static void assemble(ServerLevel level) throws Exception {
        if (Create.RAILWAYS.trains.containsKey(TRAIN) || Create.RAILWAYS.trackNetworks.containsKey(GRAPH))
            throw new IllegalStateException("Dirty railway");
        for (var p:BlockPos.betweenClosed(START.offset(-2,-2,-2),START.offset(2,4,2)))
            if (!level.isEmptyBlock(p)) throw new IllegalStateException("Occupied "+p);
        TrackGraph graph=new TrackGraph(GRAPH);
        var from=new TrackNodeLocation(632.5,192,-507.5).in(level);
        var to=new TrackNodeLocation(760.5,192,-507.5).in(level);
        var normal=new Vec3(0,1,0);
        TrackNode a=new TrackNode(from,901,normal), b=new TrackNode(to,902,normal);
        graph.addNode(a);
        graph.addNode(b);
        var east=new TrackEdge(a,b,null,TrackMaterial.ANDESITE);
        graph.putConnection(a,b,east);
        graph.putConnection(b,a,new TrackEdge(b,a,null,TrackMaterial.ANDESITE));
        Create.RAILWAYS.putGraphWithDefaultGroup(graph);
        GlobalStation s=EdgePointType.STATION.create();
        s.setId(STATION);
        s.blockEntityPos=STOP;
        s.blockEntityDimension=level.dimension();
        s.name="Copper stop";
        s.setLocation(Couple.create(from,to),16);
        graph.addPoint(EdgePointType.STATION,s);
        ((CPLGlobalStation)s).getLoader().addAttachment(LoaderType.ANDESITE,STOP.west());

        var block=BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create_power_loader","brass_chunk_loader"));
        if (block==Blocks.AIR) throw new IllegalStateException("Missing brass loader");
        level.setBlockAndUpdate(START,AllBlocks.SMALL_BOGEY.getDefaultState()
                .setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.X));
        level.setBlockAndUpdate(START.above(),Blocks.SLIME_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(START.above(2),block.defaultBlockState());
        level.setBlockAndUpdate(START.above().east(),AllBlocks.TRAIN_CONTROLS.getDefaultState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.EAST));
        var contraption=new CarriageContraption(Direction.EAST);
        if (!contraption.assemble(level,START) || !contraption.hasForwardControls() ||
                contraption.getBlocks().size()!=4 || contraption.getActors().stream().noneMatch(p->p.left.state().is(block)))
            throw new IllegalStateException("Incomplete carriage "+contraption.getBlocks());
        contraption.removeBlocksFromWorld(level,BlockPos.ZERO);
        contraption.expandBoundsAroundAxis(Direction.Axis.Y);

        var bogey=new CarriageBogey(AllBlocks.SMALL_BOGEY.get(),false,new CompoundTag(),
                new TravellingPoint(a,b,east,17,false),new TravellingPoint(a,b,east,15,false));
        Carriage carriage=new Carriage(bogey,null,0);
        var t=new Train(TRAIN,OWNER,graph,List.of(carriage),List.of(),false,0);
        carriage.setContraption(level,contraption);
        t.setCurrentStation(s);
        s.reserveFor(t);
        t.collectInitiallyOccupiedSignalBlocks();
        Create.RAILWAYS.addTrain(t);
    }

    private JsonObject report() {
        JsonObject out=new JsonObject();
        out.addProperty("ticksLeft",remaining);
        out.addProperty("graph",Create.RAILWAYS.trackNetworks.containsKey(GRAPH));
        out.addProperty("train",Create.RAILWAYS.trains.containsKey(TRAIN));
        if (!out.get("train").getAsBoolean()) return out;
        Train t=train();
        var s=station(t);
        var car=t.carriages.getFirst();
        var ent=Objects.requireNonNull(car.anyAvailableEntity(),"Missing live carriage");
        if (!ent.isAlive() || ent.getContraption().getBlocks().size()!=4 || !ent.level().dimension().equals(ServerLevel.OVERWORLD))
            throw new IllegalStateException("Invalid carriage entity");
        out.addProperty("blocks",ent.getContraption().getBlocks().size());
        out.addProperty("axis",Math.round(ent.getX()*1000));
        out.addProperty("front",Math.round(car.getLeadingPoint().getPosition(t.graph).x*1000));
        out.addProperty("back",Math.round(car.getTrailingPoint().getPosition(t.graph).x*1000));
        out.addProperty("station",s!=null);
        out.addProperty("docked",s!=null && s.getPresentTrain()==t && t.getCurrentStation()==s);
        if (s!=null) {
            var stop=((CPLGlobalStation)s).getLoader();
            out.addProperty("attachments",stop.attachments.size());
            out.addProperty("stationType",stop.getLoaderType().name());
            out.addProperty("stationTickets",stop.getForcedChunks().size());
        }
        var loader=((CPLTrain)t).getLoader();
        var attached=loader.carriageLoaders.getFirst();
        if (!attached.known || !attached.brass || attached.andesite || attached.carriage!=car)
            throw new IllegalStateException("Incorrect actor detection "+attached.write());
        out.addProperty("type",loader.getLoaderType().name());
        out.addProperty("trainTickets",loader.getForcedChunks().size());
        return out;
    }
}
