package org.layerport.v121;

import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.neoforged.fml.LogicalSide;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Adapt data that a 1.20.1 mod owns. Do not change vanilla's position
 * representation or load a client world to infer an event's logical side. */
public final class ForgeValues {
    private ForgeValues() {}

    public static LogicalSide side(LevelTickEvent event) {
        return event.getLevel().isClientSide() ? LogicalSide.CLIENT : LogicalSide.SERVER;
    }

    public static void listenLevel(IEventBus bus,Consumer<LevelTickEvent> listener) {
        bus.addListener(LevelTickEvent.Pre.class,listener::accept);
        bus.addListener(LevelTickEvent.Post.class,listener::accept);
    }

    public static <T> TagKey<T> optionalTag(Registry<T> registry,ResourceLocation id,Set<?> defaults) {
        if (!defaults.isEmpty()) throw new IllegalArgumentException("Unsupported tag defaults for "+id);
        TagKey<T> key=TagKey.create(registry.key(),id);
        registry.getOrCreateTag(key);
        return key;
    }

    /** Modern saves use int[3]. A named legacy value can also be migrated
     * without converting a missing or malformed position to the origin. */
    public static BlockPos readBlockPos(CompoundTag parent,String key) {
        if (!parent.contains(key,Tag.TAG_COMPOUND))
            return NbtUtils.readBlockPos(parent,key).orElseThrow(() ->
                    new IllegalArgumentException("Missing or invalid position "+key));
        CompoundTag tag=parent.getCompound(key);
        if (!tag.contains("X",Tag.TAG_INT) || !tag.contains("Y",Tag.TAG_INT) || !tag.contains("Z",Tag.TAG_INT))
            throw new IllegalArgumentException("Incomplete legacy position "+key);
        return new BlockPos(tag.getInt("X"),tag.getInt("Y"),tag.getInt("Z"));
    }
}
