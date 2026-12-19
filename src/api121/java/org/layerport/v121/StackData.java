package org.layerport.v121;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

/** An optional stack slot used to store an item id and a byte Count even for air. */
public final class StackData {
    private static final AtomicInteger converted=new AtomicInteger();
    private StackData() {}

    public static CompoundTag optional(CompoundTag data) {
        // The strict modern codec is still authoritative for non-empty items, extra
        // metadata, count (lowercase), malformed tags and all non-optional slots.
        if (data.size()!=2 || !data.contains("Count",Tag.TAG_BYTE) || !data.contains("id",Tag.TAG_STRING) ||
                !"minecraft:air".equals(data.getString("id")) || data.getByte("Count")!=1) return data;
        return new CompoundTag();
    }

    public static ItemStack parseOptional(HolderLookup.Provider access,CompoundTag data) {
        CompoundTag migrated=optional(data);
        if (migrated!=data) {
            int number=converted.incrementAndGet();
            if (number<=8 || (number & (number-1))==0)
                System.err.println("[LayerPort/121] legacy optional air stack -> empty compound, total="+number);
        }
        return ItemStack.parseOptional(access,migrated);
    }
}
