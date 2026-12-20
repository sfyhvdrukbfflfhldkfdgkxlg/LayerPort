package org.layerport.tests;

import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;

/** Construct inputs through Create's own grid reader. Its Y axis goes up. */
final class MechanicalGrid {
    private static final String CRAFTER="com.simibubi.create.content.kinetics.crafter.";

    static CraftingInput input(ServerLevel level,int width,int height,List<ItemStack> stacks) throws Exception {
        if (width*height!=stacks.size()) throw new AssertionError("Grid shape");
        var slots=new ListTag();
        for (int i=0;i<stacks.size();i++) {
            if (stacks.get(i).isEmpty()) continue;
            var cell=new CompoundTag();
            cell.putInt("x",i%width);
            cell.putInt("y",height-1-i/width);
            cell.put("item",stacks.get(i).save(level.registryAccess()));
            slots.add(cell);
        }
        var grid=new CompoundTag();
        grid.put("Grid",slots);
        Class<?> group=Class.forName(CRAFTER+"RecipeGridHandler$GroupedItems");
        Object data=group.getMethod("read",CompoundTag.class,HolderLookup.Provider.class).invoke(null,grid,level.registryAccess());
        group.getMethod("calcStats").invoke(data);
        return (CraftingInput)Class.forName(CRAFTER+"MechanicalCraftingInput").getMethod("of",group).invoke(null,data);
    }
}
