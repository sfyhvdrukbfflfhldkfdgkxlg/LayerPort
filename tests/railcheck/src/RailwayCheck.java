package org.layerport.tests;

import com.google.gson.*;
import com.hlysine.create_power_loader.content.LoaderType;
import com.hlysine.create_power_loader.content.trains.*;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.entity.*;
import com.simibubi.create.content.trains.graph.*;
import com.simibubi.create.content.trains.station.GlobalStation;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/** Isolated serializer fixture. Never insert the detached train into a live graph. */
@Mod("layerport_rail_test")
public final class RailwayCheck {
    private static final UUID STATION=new UUID(17,83),TRAIN=new UUID(18,84),OWNER=new UUID(19,85);
    private static final BlockPos BASE=new BlockPos(-37,71,511);
    private static final String NAME="Plate 车站";
    private static final Path SAVE=Path.of("railway.nbt");

    public RailwayCheck() {
        if (Boolean.getBoolean("layerport.testRailMotion")) new RailMotion();
        else NeoForge.EVENT_BUS.addListener(this::start);
    }

    private static void require(boolean condition,Object detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static StationChunkLoader loader(GlobalStation station) {
        return ((CPLGlobalStation)station).getLoader();
    }

    private static TrainChunkLoader loader(Train train) {
        return ((CPLTrain)train).getLoader();
    }

    private static GlobalStation station(ServerLevel level) {
        GlobalStation station=EdgePointType.STATION.create();
        station.setId(STATION);
        station.setLocation(Couple.create(new TrackNodeLocation(-40,70,511).in(level),
                new TrackNodeLocation(-34,70,511).in(level)),2.5);
        station.blockEntityPos=BASE;
        station.blockEntityDimension=level.dimension();
        station.name=NAME;
        station.assembling=true;
        var loader=loader(station);
        loader.addAttachment(LoaderType.ANDESITE,BASE.west());
        loader.addAttachment(LoaderType.ANDESITE,BASE.east());
        loader.addAttachment(LoaderType.BRASS,BASE.east());
        return station;
    }

    private static Carriage carriage() {
        return new Carriage(new CarriageBogey(AllBlocks.SMALL_BOGEY.get(),false,new CompoundTag()),null,0);
    }

    private static Train train() {
        Train train=new Train(TRAIN,OWNER,null,List.of(carriage(),carriage()),List.of(5),true,2);
        var attached=loader(train).carriageLoaders;
        attached.add(new CarriageChunkLoader(train.carriages.get(0),true,true,false));
        attached.add(new CarriageChunkLoader(train.carriages.get(1),true,false,true));
        return train;
    }

    private static JsonObject check(GlobalStation station) {
        require(STATION.equals(station.getId()) && NAME.equals(station.name) && station.assembling &&
                BASE.equals(station.blockEntityPos) && station.position==2.5,"Station fields");
        var data=new JsonObject();
        data.addProperty("name",station.name);
        data.addProperty("position",station.position);
        data.addProperty("assembling",station.assembling);
        var loader=loader(station);
        require(loader.attachments.size()==2 && loader.getLoaderType()==LoaderType.BRASS,loader.attachments);
        for (var attachment:loader.attachments) {
            BlockPos pos=attachment.pos();
            boolean brass=attachment.type()==LoaderType.BRASS;
            require(pos.equals(brass?BASE.east():BASE.west()),attachment);
            var coord=new JsonArray();
            coord.add(pos.getX());
            coord.add(pos.getY());
            coord.add(pos.getZ());
            data.add(brass?"brass":"andesite",coord);
        }
        require(data.has("brass") && data.has("andesite"),data);
        return data;
    }

    private static JsonObject check(Train train) {
        require(TRAIN.equals(train.id) && OWNER.equals(train.owner) && train.doubleEnded &&
                train.carriages.size()==2 && train.carriageSpacing.equals(List.of(5)),"Train fields");
        var loader=loader(train);
        require(loader.carriageLoaders.size()==2 && loader.getLoaderType()==LoaderType.BRASS,"Train loaders");
        var data=new JsonObject();
        var spacing=new JsonArray();
        spacing.add(train.carriageSpacing.get(0));
        data.add("spacing",spacing);
        data.addProperty("type",loader.getLoaderType().name());
        var list=new JsonArray();
        for (int i=0;i<2;i++) {
            var attached=loader.carriageLoaders.get(i);
            var flags=attached.write();
            require(attached.carriage==train.carriages.get(i) && flags.size()==2 &&
                    flags.getBoolean("andesite")==(i==0) && flags.getBoolean("brass")==(i==1),flags);
            var row=new JsonArray();
            row.add(flags.getBoolean("andesite"));
            row.add(flags.getBoolean("brass"));
            list.add(row);
        }
        data.add("carriages",list);
        return data;
    }

    private static CompoundTag save(ServerLevel level) {
        var palette=new DimensionPalette();
        var source=station(level);
        var train=train();
        check(source);
        check(train);
        var entry=new CompoundTag();
        source.write(entry,level.registryAccess(),palette);
        var all=new CompoundTag();
        all.put("Station",entry);
        all.put("Train",train.write(palette,level.registryAccess()));
        palette.write(all);
        return all;
    }

    private static JsonObject verify(ServerLevel level,CompoundTag saved) {
        var palette=DimensionPalette.read(saved);
        var tag=saved.getCompound("Station");
        var station=EdgePointType.STATION.create();
        station.read(tag,level.registryAccess(),false,palette);
        var report=new JsonObject();
        var data=check(station);
        report.add("station",data);
        var train=Train.read(saved.getCompound("Train"),level.registryAccess(),Map.of(),palette);
        report.add("train",check(train));
        var wire=new FriendlyByteBuf(Unpooled.buffer());
        try {
            station.write(wire,palette);
            report.addProperty("bytes",wire.readableBytes());
            wire.writeInt(0x4a18629b);
            var point=EdgePointType.read(wire,palette);
            require(point instanceof GlobalStation && check((GlobalStation)point).equals(data),"Station packet");
            require(wire.readInt()==0x4a18629b && !wire.isReadable(),"Packet boundary");
        } finally { wire.release(); }
        var list=tag.getCompound("CPLData").getList("Attachments",Tag.TAG_COMPOUND);
        require(list.size()==2,list);
        for (int i=0;i<2;i++)
            require(NbtUtils.readBlockPos(list.getCompound(i),"Pos").isPresent(),"Invalid 1.21.1 position "+list.get(i));
        return report;
    }

    private static void legacy(ServerLevel level,CompoundTag saved,JsonObject report) {
        var tag=saved.getCompound("Station").copy();
        var list=tag.getCompound("CPLData").getList("Attachments",Tag.TAG_COMPOUND);
        for (int i=0;i<2;i++) {
            var item=list.getCompound(i);
            var pos=NbtUtils.readBlockPos(item,"Pos").orElseThrow();
            var compound=new CompoundTag();
            compound.putInt("X",pos.getX());
            compound.putInt("Y",pos.getY());
            compound.putInt("Z",pos.getZ());
            item.put("Pos",compound);
        }
        var palette=DimensionPalette.read(saved);
        var migrated=EdgePointType.STATION.create();
        migrated.read(tag,level.registryAccess(),false,palette);
        require(check(migrated).equals(report.get("station")),"Legacy positions");
        var current=new CompoundTag();
        migrated.write(current,level.registryAccess(),palette);
        var converted=current.getCompound("CPLData").getList("Attachments",Tag.TAG_COMPOUND);
        for (int i=0;i<2;i++) require(NbtUtils.readBlockPos(converted.getCompound(i),"Pos").isPresent(),current);
        list.getCompound(0).getCompound("Pos").remove("Z");
        try {
            EdgePointType.STATION.create().read(tag,level.registryAccess(),false,palette);
            throw new AssertionError("Missing coordinate was accepted");
        } catch (IllegalArgumentException expected) {
            require(expected.getMessage().equals("Incomplete legacy position Pos"),expected);
        }
        report.addProperty("legacy",true);
    }

    private void start(ServerStartedEvent event) {
        try {
            var level=event.getServer().overworld();
            boolean restart=Files.exists(SAVE);
            if (!restart) NbtIo.writeCompressed(save(level),SAVE);
            var saved=NbtIo.readCompressed(SAVE,NbtAccounter.create(4L<<20));
            var report=verify(level,saved);
            try (var in=RailwayCheck.class.getResourceAsStream("/railway-peer.nbt")) {
                if (in!=null) {
                    byte[] raw=in.readNBytes((1<<20)+1);
                    require(raw.length<=1<<20,"Peer size");
                    var peer=NbtIo.readCompressed(new java.io.ByteArrayInputStream(raw),NbtAccounter.create(4L<<20));
                    require(verify(level,peer).equals(report),"Different railway peer");
                    var digest=java.security.MessageDigest.getInstance("SHA-256").digest(raw);
                    report.addProperty("peer",HexFormat.of().formatHex(digest));
                }
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
            if (net.neoforged.fml.ModList.get().getModContainerById("create_power_loader").orElseThrow()
                    .getModInfo().getVersion().toString().startsWith("2.0.3")) legacy(level,saved,report);
            report.addProperty("restart",restart);
            Files.writeString(Path.of("railway.json"),report.toString(),StandardOpenOption.CREATE_NEW);
            System.out.println("LP_RAILWAY "+report.get("bytes")+" "+(restart?1:0));
        } catch (IOException e) {
            throw new IllegalStateException("Railway fixture",e);
        }
    }
}
