package org.layerport.tests;

import java.util.*;
import java.nio.file.*;
import com.google.gson.JsonObject;
import io.netty.buffer.Unpooled;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Create 6.0.10 requires a real MechanicalCraftingInput. Build one through
 * the public GroupedItems NBT reader. The 5x5 pattern is vertically symmetric. */
final class TransmitterRecipes {
    private static final String MOD="createendertransmission";
    private static final String CRAFTER="com.simibubi.create.content.kinetics.crafter.";
    private static final Map<String,String> PART=Map.of("energy","create:shaft",
            "item","create:chute","fluid","create:mechanical_pump");

    private static ItemStack item(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow());
    }
    private static CraftingInput input(ServerLevel level,String name,boolean invalid) throws Exception {
        if (name.equals("chunk_loader")) {
            List<ItemStack> grid=new ArrayList<>();
            for (int i=0;i<9;i++) grid.add(item(i==4 && !invalid ? "minecraft:beacon" : "minecraft:obsidian"));
            return CraftingInput.of(3,3,grid);
        }
        String id=name.substring(0,name.indexOf('_'));
        var slots=new ListTag();
        String pattern="OOSOO"+"OMPMO"+"OMEMO"+"OMPMO"+"OOSOO";
        for (int i=0;i<25;i++) {
            String ingredient=switch (pattern.charAt(i)) {
                case 'O' -> "minecraft:obsidian";
                case 'P' -> "create:precision_mechanism";
                case 'E' -> invalid?"minecraft:ender_pearl":"minecraft:ender_eye";
                case 'M' -> "minecraft:ender_pearl";
                case 'S' -> PART.get(id);
                default -> throw new AssertionError(i);
            };
            var cell=new CompoundTag();
            cell.putInt("x",i%5);
            cell.putInt("y",i/5);
            cell.put("item",item(ingredient).save(level.registryAccess()));
            slots.add(cell);
        }
        var grid=new CompoundTag();
        grid.put("Grid",slots);
        Class<?> group=Class.forName(CRAFTER+"RecipeGridHandler$GroupedItems");
        Object data=group.getMethod("read",CompoundTag.class,HolderLookup.Provider.class).invoke(null,grid,level.registryAccess());
        group.getMethod("calcStats").invoke(data);
        return (CraftingInput)Class.forName(CRAFTER+"MechanicalCraftingInput").getMethod("of",group).invoke(null,data);
    }

    private static JsonObject test(ServerLevel world,Collection<RecipeHolder<?>> recipes,boolean enabled) throws Exception {
        var result=new JsonObject();
        var expected=new TreeSet<>(List.of("item_transmitter","fluid_transmitter","energy_transmitter"));
        if (enabled) expected.add("chunk_loader");
        for (var entry:recipes) {
            String path=entry.id().getPath();
            if (!entry.id().getNamespace().equals(MOD) || !expected.remove(path)) throw new AssertionError(entry.id());
            var recipe=(ShapedRecipe)entry.value();
            var valid=input(world,path,false);
            var invalid=input(world,path,true);
            if (!recipe.matches(valid,world) || recipe.matches(invalid,world)) throw new AssertionError("Invalid grid match "+entry);
            var value=recipe.assemble(valid,world.registryAccess());
            if (!entry.id().equals(BuiltInRegistries.ITEM.getKey(value.getItem())) || value.getCount()!=1)
                throw new AssertionError("Invalid craft result "+value);
            if (!path.equals("chunk_loader") && !(boolean)recipe.getClass().getMethod("acceptsMirrored").invoke(recipe))
                throw new AssertionError("Mirrored setting lost");
            result.addProperty(path,valid.width()+"x"+valid.height()+" valid-and-invalid");
        }
        if (!expected.isEmpty()) throw new AssertionError("Missing recipes "+expected);
        return result;
    }

    static void run(ServerLevel world,boolean enabled) {
        try {
            var entries=world.getRecipeManager().getRecipes().stream().filter(r -> r.id().getNamespace().equals(MOD))
                    .sorted(Comparator.comparing(RecipeHolder::id)).toList();
            var before=test(world,entries,enabled);
            var main=BuiltInRegistries.CREATIVE_MODE_TAB.getOptional(ResourceLocation.parse(MOD+":ender_transmission")).orElseThrow();
            var search=net.minecraft.world.item.CreativeModeTabs.searchTab();
            int visible=0;
            for (String id:List.of("item_transmitter","fluid_transmitter","energy_transmitter","chunk_loader")) {
                var match=item(MOD+":"+id).getItem();
                for (var tab:List.of(main,search)) {
                    if (tab.getDisplayItems().stream().filter(stack -> stack.is(match)).count()!=1)
                        throw new AssertionError("Expected one entry for "+id+" in "+tab.getDisplayName());
                    visible++;
                }
            }
            var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
            var result=new JsonObject();
            try {
                ClientboundUpdateRecipesPacket.STREAM_CODEC.encode(buf,new ClientboundUpdateRecipesPacket(entries));
                result.addProperty("bytes",buf.readableBytes());
                var decoded=ClientboundUpdateRecipesPacket.STREAM_CODEC.decode(buf);
                if (buf.isReadable() || !test(world,decoded.getRecipes(),enabled).equals(before))
                    throw new AssertionError("Transmitter recipe packet mismatch");
            } finally { buf.release(); }
            result.addProperty("chunk_loader",enabled);
            result.addProperty("tab_checks",visible);
            result.add("recipes",before);
            Files.writeString(Path.of("transmitter-packet.json"),result.toString(),StandardOpenOption.CREATE_NEW);
            System.out.println("LP_TRANSMITTER_PACKET "+result);
        } catch (Exception ex) { throw new IllegalStateException("Transmitter recipes",ex); }
    }
}
