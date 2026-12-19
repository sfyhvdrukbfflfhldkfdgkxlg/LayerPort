package org.layerport.v121;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** Only the legacy fields owned by the mod are stored in CUSTOM_DATA.
 * Block entity components keep their own serializer and copy-on-write rules. */
public final class ForgeItems {
    private ForgeItems() {}

    public static CompoundTag getTag(ItemStack stack) {
        var value=stack.get(DataComponents.CUSTOM_DATA);
        return value==null?null:value.copyTag();
    }

    public static void setTag(ItemStack stack,CompoundTag data) {
        if (data==null || data.isEmpty()) stack.remove(DataComponents.CUSTOM_DATA);
        else stack.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
    }

    public static CompoundTag getTagElement(ItemStack stack,String key) {
        if (!"BlockEntityTag".equals(key)) throw new IllegalArgumentException("Unconverted component "+key);
        var data=stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return data==null ? null : data.copyTag();
    }

    public static void commitBlockData(ItemStack stack,CompoundTag data) {
        if (data!=null) stack.set(DataComponents.BLOCK_ENTITY_DATA,CustomData.of(data));
    }

    public static BlockPos readBlockPos(CompoundTag tag) {
        return new BlockPos(tag.getInt("X"),tag.getInt("Y"),tag.getInt("Z"));
    }
    public static CompoundTag writeBlockPos(BlockPos pos) {
        var tag=new CompoundTag();
        tag.putInt("X",pos.getX());tag.putInt("Y",pos.getY());tag.putInt("Z",pos.getZ());
        return tag;
    }

    public static ResourceKey<CreativeModeTab> spawnEggsTab() {
        return ResourceKey.create(Registries.CREATIVE_MODE_TAB,ResourceLocation.withDefaultNamespace("spawn_eggs"));
    }

    public static Holder<MobEffect> effect(Object value) {
        return BuiltInRegistries.MOB_EFFECT.wrapAsHolder((MobEffect)value);
    }
}
