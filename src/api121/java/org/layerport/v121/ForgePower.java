package org.layerport.v121;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.*;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import org.layerport.v121.ForgeAccess.Lazy;

/** Bridge old object lookups to actual sided world and item queries. */
public final class ForgePower {
    private ForgePower() {}
    public static final BlockCapability<IEnergyStorage,Direction> ENERGY=Capabilities.EnergyStorage.BLOCK;
    public static final BlockCapability<IItemHandler,Direction> ITEM_HANDLER=Capabilities.ItemHandler.BLOCK;
    public static final BlockCapability<IFluidHandler,Direction> FLUID_HANDLER=Capabilities.FluidHandler.BLOCK;

    public static Lazy<?> query(BlockEntity part,BlockCapability<?,Direction> capability) {
        return query(part,capability,null);
    }

    public static Lazy<?> query(BlockEntity part,BlockCapability<?,Direction> capability,Direction side) {
        var world=part.getLevel();
        if (world==null || part.isRemoved()) return Lazy.empty();
        var pos=part.getBlockPos();
        Object found=world.getCapability(capability,pos,part.getBlockState(),part,side);
        if (found==null) return Lazy.empty();
        Lazy<Object> answer=Lazy.of(()->found);
        // The target holds a weak listener. Its lifetime follows the old
        // consumer's cached optional, not a global map of loaded worlds.
        if (world instanceof ServerLevel server) server.registerCapabilityListener(pos,answer);
        return answer;
    }

    public static Lazy<?> query(ItemStack stack,BlockCapability<?,Direction> capability) {
        Object found;
        if (capability==ENERGY) found=stack.getCapability(Capabilities.EnergyStorage.ITEM);
        else if (capability==ITEM_HANDLER) found=stack.getCapability(Capabilities.ItemHandler.ITEM);
        else if (capability==FLUID_HANDLER) found=stack.getCapability(Capabilities.FluidHandler.ITEM);
        else throw new IllegalArgumentException("Unmapped legacy item capability "+capability);
        return found==null ? Lazy.empty() : Lazy.of(()->found);
    }

    public static Lazy<?> nextProvider(BlockEntity entity,BlockCapability<?,Direction> cap,Direction side) {
        // A super.getCapability that declines a side must return control to
        // the next real provider in NeoForge's chain. A new world lookup
        // here would query this same source indefinitely.
        if (entity instanceof ForgeAccess.Source && (cap==ENERGY || cap==ITEM_HANDLER || cap==FLUID_HANDLER ||
                cap.name().toString().equals("computercraft:peripheral"))) return Lazy.empty();
        return ForgeAccess.inherited(entity,cap,side);
    }

    private static <T> void provide(IEventBus bus,BlockCapability<T,Direction> cap,String... ids) {
        for (String id:ids) ForgeAccess.register(bus,ResourceLocation.fromNamespaceAndPath("createaddition",id),
                cap,cap.typeClass());
    }

    @SuppressWarnings("unchecked")
    static void crafts(IEventBus bus) {
        provide(bus,ENERGY,"alternator","electric_motor","creative_energy","connector","large_connector",
                "small_light_connector","modular_accumulator","portable_energy_interface","tesla_coil");
        provide(bus,ITEM_HANDLER,"rolling_mill");
        provide(bus,FLUID_HANDLER,"liquid_blaze_burner");
        if (ModList.get().isLoaded("computercraft")) {
            try {
                var api=Class.forName("dan200.computercraft.api.peripheral.PeripheralCapability");
                var cap=(BlockCapability<?,Direction>)api.getMethod("get").invoke(null);
                provide(bus,cap,"electric_motor","portable_energy_interface","modular_accumulator",
                        "redstone_relay","digital_adapter");
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Cannot bind peripheral capability",ex);
            }
        }
    }
}
