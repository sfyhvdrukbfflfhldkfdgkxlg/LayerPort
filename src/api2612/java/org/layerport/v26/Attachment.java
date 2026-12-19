package org.layerport.v26;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/** Called on the private copy made in StructureTemplate.placeEntities.
 * Preserve missing or invalid data for the game's own integrity checks. */
public final class Attachment {
    private Attachment() {}

    public static void place(CompoundTag data,BlockPos anchor) {
        switch (data.getStringOr("id","")) {
            case "minecraft:item_frame", "minecraft:glow_item_frame",
                    "minecraft:painting", "minecraft:leash_knot" -> {
                var old=data.get("block_pos");
                if (old!=null && BlockPos.CODEC.parse(NbtOps.INSTANCE,old).result().isPresent())
                    data.put("block_pos",BlockPos.CODEC.encodeStart(NbtOps.INSTANCE,anchor).getOrThrow());
            }
        }
    }
}
