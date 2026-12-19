package org.layerport.tests;

import java.security.*;
import java.util.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import com.simibubi.create.content.equipment.toolbox.ToolboxEquipPacket;
import com.simibubi.create.content.logistics.filter.*;
import com.simibubi.create.content.trains.entity.*;
import com.simibubi.create.content.trains.graph.TrackGraphRequestPacket;

/** Test-only. Exercise the installed game codecs and server menu on an in-game automation player. */
@Mod("layerport_protocol")
public final class CreateProtocol {
    private static void require(boolean value,String what) {
        if (!value) throw new AssertionError(what);
    }

    public CreateProtocol() {
        if (!Boolean.getBoolean("layerport.isolatedProtocol"))
            throw new IllegalStateException("Use only in isolated test runs");
        NeoForge.EVENT_BUS.addListener(ServerStartedEvent.class,this::run);
    }

    private static RegistryFriendlyByteBuf buffer(ServerLevel level) {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
    }

    private static void encode(RegistryFriendlyByteBuf buffer,PacketFlow direction,CustomPacketPayload payload) {
        if (direction==PacketFlow.CLIENTBOUND)
            ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(buffer,new ClientboundCustomPayloadPacket(payload));
        else
            ServerboundCustomPayloadPacket.STREAM_CODEC.encode(buffer,new ServerboundCustomPayloadPacket(payload));
    }

    private static byte[] copy(RegistryFriendlyByteBuf buf) {
        byte[] binary=new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(),binary);
        return binary;
    }

    private static CustomPacketPayload roundTrip(ServerLevel level,PacketFlow flow,CustomPacketPayload original)
        throws GeneralSecurityException {
        ResourceLocation id=original.type().id();
        require(id.getNamespace().equals("create"),"Wrong channel "+id);
        require(NetworkRegistry.getCodec(id,ConnectionProtocol.PLAY,flow)!=null,"Missing PLAY codec "+id);
        RegistryFriendlyByteBuf a=buffer(level), b=buffer(level);
        try {
            encode(a,flow,original);
            byte[] binary=copy(a);
            require(binary.length>0,"Empty packet");
            CustomPacketPayload decoded = flow==PacketFlow.CLIENTBOUND
                ? ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.decode(a).payload()
                : ServerboundCustomPayloadPacket.STREAM_CODEC.decode(a).payload();
            require(!a.isReadable(),"Trailing packet bytes "+id);
            require(decoded.getClass()==original.getClass() && decoded.equals(original),"Payload mismatch "+original+" -> "+decoded);
            encode(b,flow,decoded);
            require(Arrays.equals(binary,copy(b)),"Non-canonical packet "+id);
            System.out.printf(Locale.ROOT,"LP_NET_PACKET %s %s %d %s%n",flow,id,binary.length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(binary)));
            return decoded;
        } finally {
            a.release();
            b.release();
        }
    }

    private static void filter(ServerLevel level,ServerPlayer player,ItemStack held,boolean blacklist)
        throws GeneralSecurityException {
        ListFilterItem item=(ListFilterItem)held.getItem();
        FilterMenu menu=(FilterMenu)item.createMenu(1,player.getInventory(),player);
        var previous=player.containerMenu;
        try {
            player.containerMenu=menu;
            require(menu.stillValid(player),"Filter not in hand");
            if (!blacklist) {
                menu.setCarried(new ItemStack(Items.IRON_INGOT,7));
                menu.clicked(36,0,ClickType.PICKUP,player);
                require(menu.getCarried().getCount()==7,"Ghost slot consumed items");
                require(menu.ghostInventory.getStackInSlot(0).is(Items.IRON_INGOT),"Missing filter entry");
                menu.setCarried(ItemStack.EMPTY);
            } else {
                require(menu.ghostInventory.getStackInSlot(0).is(Items.IRON_INGOT),"Reopened menu lost item");
            }
            var option=blacklist ? FilterScreenPacket.Option.BLACKLIST : FilterScreenPacket.Option.WHITELIST;
            var payload=(FilterScreenPacket)roundTrip(level,PacketFlow.SERVERBOUND,new FilterScreenPacket(option));
            payload.handle(player);
            menu.removed(player);
        } finally {
            player.containerMenu=previous;
        }
        var encoded=held.save(level.registryAccess());
        ItemStack stored=ItemStack.parse(level.registryAccess(),encoded).orElseThrow();
        FilterItemStack filter=FilterItemStack.of(stored);
        boolean iron=filter.test(level,new ItemStack(Items.IRON_INGOT));
        boolean copper=filter.test(level,new ItemStack(Items.COPPER_INGOT));
        require(iron!=blacklist && copper==blacklist,"Filter decision incorrect "+stored);
        System.out.printf(Locale.ROOT,"LP_NET_FILTER %s iron=%b copper=%b%n",
                blacklist?"blacklist":"whitelist",iron,copper);
    }

    private void run(ServerStartedEvent event) {
        ServerLevel level=event.getServer().overworld();
        require(event.getServer().getPlayerCount()==0,"No players expected");
        reports();
        optionalSlots(level);
        try {
            roundTrip(level,PacketFlow.CLIENTBOUND,new RemoveTrainPacket(UUID.fromString("12345678-9abc-4def-8123-456789abcdef")));
            roundTrip(level,PacketFlow.CLIENTBOUND,new TrainPromptPacket(Component.literal("LayerPort \u8f66\u7ad9 12"),true));
            roundTrip(level,PacketFlow.SERVERBOUND,new TrackGraphRequestPacket(314159));
            roundTrip(level,PacketFlow.SERVERBOUND,new ToolboxEquipPacket(new BlockPos(-99,-22,333),2,7));
            var player=FakePlayerFactory.getMinecraft(level);
            var prior=player.getMainHandItem();
            try {
                var filter=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:filter")));
                require(filter.getItem() instanceof ListFilterItem,"Filter missing");
                player.setItemInHand(InteractionHand.MAIN_HAND,filter);
                filter(level,player,filter,false);
                filter(level,player,filter,true);
            } finally {
                player.setItemInHand(InteractionHand.MAIN_HAND,prior);
            }
            System.out.println("LP_NET_RESULT verified");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Packet digest",ex);
        }
    }

    private static void reports() {
        Set<String> pending=new HashSet<>(List.of("ModLauncher","ModLauncher launch target",
                "ModLauncher services","FML Language Providers"));
        for (var report : net.neoforged.fml.CrashReportCallables.allCrashCallables()) {
            if (!pending.remove(report.getLabel())) continue;
            String value=report.get();
            require(value!=null && !value.isBlank() && !Set.of("ERR","MISSING").contains(value),
                    "Missing runtime detail "+report.getLabel());
            if (report.getLabel().equals("FML Language Providers"))
                require(value.contains("javafml") && value.contains("lowcodefml"),"No language providers");
        }
        require(pending.isEmpty(),"Missing diagnostics "+pending);
        System.out.println("LP_REPORT_SUPPLIERS verified");
    }

    private static void optionalSlots(ServerLevel level) {
        var access=level.registryAccess();
        CompoundTag valid=(CompoundTag)new ItemStack(Items.COPPER_INGOT,3).saveOptional(access);
        ItemStack restored=ItemStack.parseOptional(access,valid);
        require(restored.is(Items.COPPER_INGOT) && restored.getCount()==3,"Optional slot lost copper");
        require(ItemStack.parseOptional(access,new CompoundTag()).isEmpty(),"Empty slot turned into an item");
        if (!net.neoforged.fml.loading.FMLLoader.launcherHandlerName().equals("layerportserver")) return;
        try {
            var migrate=Class.forName("org.layerport.v121.StackData").getMethod("optional",CompoundTag.class);
            CompoundTag old=new CompoundTag();
            old.putString("id","minecraft:air");
            old.putByte("Count",(byte)1);
            CompoundTag backup=old.copy();
            require(((CompoundTag)migrate.invoke(null,old)).isEmpty() && ItemStack.parseOptional(access,old).isEmpty()
                    && old.equals(backup),"Legacy empty slot or input changed");
            CompoundTag extra=old.copy(),other=old.copy(),modern=old.copy(),typed=old.copy(),negative=old.copy();
            extra.putString("note","keep");
            other.putString("id","minecraft:stone");
            modern.remove("Count");
            modern.putInt("count",1);
            typed.putInt("Count",1);
            negative.putByte("Count",(byte)-1);
            for (CompoundTag v : List.of(extra,other,modern,typed,negative,valid))
                require(migrate.invoke(null,v)==v,"Unexpected optional slot rewrite "+v);
            System.out.println("LP_OPTIONAL_STACKS verified");
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Slot migration",ex); }
    }
}
