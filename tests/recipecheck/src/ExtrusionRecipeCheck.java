package org.layerport.tests;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Black-box consumer. Uses only public 1.21.1 APIs, with no adapter or add-on classes. */
@Mod("layerport_extrusion_test")
public final class ExtrusionRecipeCheck {
    private static final String MOD="create_mechanical_extruder";
    private static final String ID=MOD+":mechanical_extruder";
    private static final Map<String,String> PRODUCTS=Map.of(
            "basalt","minecraft:basalt","cobblestone","minecraft:cobblestone","stone","minecraft:stone",
            "scoria","create:scoria","limestone","create:limestone");

    public ExtrusionRecipeCheck() {
        if (!Boolean.getBoolean("layerport.isolatedExtrusion")) throw new IllegalStateException("Isolated trial only");
        NeoForge.EVENT_BUS.addListener(ServerStartedEvent.class, this::check);
    }

    private static void require(boolean valid, Object reason) {
        if (!valid) throw new AssertionError(reason);
    }
    private static ItemStack item(String name) {
        return name.isEmpty()?ItemStack.EMPTY:new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(name)).orElseThrow());
    }
    private static void output(ItemStack stack,String id) {
        require(stack.getCount()==1 && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id),stack);
    }
    private static JsonObject serialized(Recipe<?> recipe,ServerLevel world) {
        var ops=world.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        return Recipe.CODEC.encodeStart(ops,recipe).getOrThrow().getAsJsonObject();
    }
    private static void craft(Recipe<?> recipe,ServerLevel world) {
        var shaped=(ShapedRecipe)recipe;
        List<ItemStack> grid=new ArrayList<>(List.of(item(""),item("create:shaft"),item(""),
                item("minecraft:glass"),item("create:andesite_casing"),item("minecraft:glass"),
                item(""),item("minecraft:glass"),item("")));
        var valid=CraftingInput.of(3,3,grid);
        require(shaped.matches(valid,world),"Could not craft extruder");
        output(shaped.assemble(valid,world.registryAccess()),ID);
        grid.set(1,item(""));
        require(!shaped.matches(CraftingInput.of(3,3,grid),world),"Missing shaft was accepted");
    }
    private static void checkValue(RecipeHolder<?> entry,ServerLevel world,JsonObject observed) {
        String id=entry.id().toString();
        if (id.equals(MOD+":crafting/mechanical_extruder")) {
            craft(entry.value(),world);
            observed.addProperty(id,"positive-and-negative");
            return;
        }
        String path=entry.id().getPath();
        String key=path.substring(path.indexOf('/')+1);
        require(PRODUCTS.containsKey(key),id);
        var original=entry.value();
        output(original.getResultItem(world.registryAccess()),PRODUCTS.get(key));
        var json=serialized(original,world);
        require(json.get("layerport_recipe_id").getAsString().equals(id),json);
        require(json.getAsJsonArray("ingredients").size()==2,json);
        if (key.equals("basalt")) {
            var catalyst=json.getAsJsonObject("catalyst");
            require(catalyst.get("id").getAsString().equals("minecraft:soul_soil"),json);
        } else require(!json.has("catalyst"),json);
        var ops=world.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        Recipe<?> parsed=Recipe.CODEC.parse(ops,json).getOrThrow();
        require(json.equals(serialized(parsed,world)),"JSON round trip "+id);
        output(parsed.getResultItem(world.registryAccess()),PRODUCTS.get(key));
        observed.add(id,json);
    }
    private void check(ServerStartedEvent event) {
        try {
            var world=event.getServer().overworld();
            net.minecraft.world.item.CreativeModeTabs.tryRebuildTabContents(world.enabledFeatures(),true,world.registryAccess());
            if (System.getProperty("layerport.testTransmitterRecipes")!=null)
                TransmitterRecipes.run(world,Boolean.getBoolean("layerport.testTransmitterRecipes"));
            if (Boolean.getBoolean("layerport.testPowerRecipes")) PowerRecipes.run(world);
            if (Boolean.getBoolean("layerport.testElectricalRecipes")) ElectricalRecipes.run(world);
            var tab=BuiltInRegistries.CREATIVE_MODE_TAB.getOptional(ResourceLocation.parse(MOD+":main")).orElseThrow();
            var search=net.minecraft.world.item.CreativeModeTabs.searchTab();
            var machine=item(ID).getItem();
            long[] sizes=new long[2];
            int index=0;
            for (var section:List.of(tab,search)) {
                long n=section.getDisplayItems().stream().filter(stack->stack.is(machine)).count();
                require(n==1,"Expected one machine in "+section.getDisplayName()+" got "+n);
                sizes[index++]=n;
            }
            System.out.println("LP_EXTRUSION_TABS main="+sizes[0]+" search="+sizes[1]);
            var entries=world.getRecipeManager().getRecipes().stream().filter(r->r.id().getNamespace().equals(MOD))
                    .sorted(Comparator.comparing(RecipeHolder::id)).toList();
            require(entries.size()==6,entries);
            var expected=new JsonObject();
            for (var entry:entries) checkValue(entry,world,expected);
            var wire=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
            int bytes;
            var actual=new JsonObject();
            try {
                ClientboundUpdateRecipesPacket.STREAM_CODEC.encode(wire,new ClientboundUpdateRecipesPacket(entries));
                bytes=wire.readableBytes();
                var packet=ClientboundUpdateRecipesPacket.STREAM_CODEC.decode(wire);
                require(!wire.isReadable(),"Trailing bytes "+wire.readableBytes());
                require(packet.getRecipes().size()==6,packet.getRecipes());
                for (var entry:packet.getRecipes()) checkValue(entry,world,actual);
                require(expected.equals(actual),"Wire changed recipes "+expected+" -> "+actual);
            } finally { wire.release(); }
            var record=new JsonObject();
            record.addProperty("bytes",bytes);
            record.addProperty("main_tab",sizes[0]);
            record.addProperty("search_tab",sizes[1]);
            record.add("recipes",actual);
            Files.writeString(Path.of("recipe-packet.json"),record.toString(),StandardOpenOption.CREATE_NEW);
            System.out.println("LP_EXTRUSION_PACKET "+bytes+" 6");
        } catch (java.io.IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }
}
