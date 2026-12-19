package org.layerport.v121;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Apply the post-processor placement anchor to the private copy of template
 * entity data. The game has already rotated and translated this BlockPos and
 * the floating position. Entity constructors, validation and rotation remain
 * the target game's responsibility. World/entity load paths are untouched. */
public final class StructureAnchor {
    private StructureAnchor() {}

    public static void place(CompoundTag nbt,BlockPos placed) {
        switch (nbt.getString("id")) {
            case "minecraft:item_frame", "minecraft:glow_item_frame",
                    "minecraft:painting", "minecraft:leash_knot" -> {
                if (!nbt.contains("TileX",Tag.TAG_INT) || !nbt.contains("TileY",Tag.TAG_INT)
                        || !nbt.contains("TileZ",Tag.TAG_INT)) return;
                nbt.putInt("TileX",placed.getX());
                nbt.putInt("TileY",placed.getY());
                nbt.putInt("TileZ",placed.getZ());
            }
        }
    }
}
