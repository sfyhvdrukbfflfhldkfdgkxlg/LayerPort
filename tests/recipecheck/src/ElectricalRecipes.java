package org.layerport.tests;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Exercise game codecs using the loaded recipes, without linking the old mod or LayerPort. */
final class ElectricalRecipes {
    private ElectricalRecipes() {}

    private static void require(boolean valid,Object reason) {
        if (!valid) throw new AssertionError(reason);
    }

    private static JsonObject snapshot(RecipeHolder<?> holder,ServerLevel level) {
        var ops=level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        String id=holder.id().toString();
        var data=Recipe.CODEC.encodeStart(ops,holder.value()).getOrThrow().getAsJsonObject();
        require(id.equals(data.get("layerport_recipe_id").getAsString()),data);
        String type=data.get("type").getAsString();
        require(id.startsWith(type+"/"),data);
        if (type.equals("createaddition:rolling")) {
            require(!data.has("input") && !data.has("result") && data.getAsJsonArray("ingredients").size()==1 &&
                    data.getAsJsonArray("results").size()==1,data);
            data.add("input",data.remove("ingredients").getAsJsonArray().get(0));
            data.add("result",data.remove("results").getAsJsonArray().get(0));
        }
        // The vanilla ingredient wire codec expands tags. Compare accepted items
        // rather than demanding that the tag reference itself survive the packet.
        if (!type.equals("createaddition:liquid_burning")) {
            var ingredient=Ingredient.CODEC_NONEMPTY.parse(ops,data.get("input")).getOrThrow();
            var items=new TreeSet<String>();
            for (var stack:ingredient.getItems()) {
                require(!stack.isEmpty() && ingredient.test(stack),data);
                items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            }
            require(!items.isEmpty(),data);
            var array=new JsonArray();
            items.forEach(array::add);
            data.add("input",array);
        }
        return data;
    }

    private static JsonArray tabItems() {
        var category=BuiltInRegistries.CREATIVE_MODE_TAB.getOptional(
                net.minecraft.resources.ResourceLocation.parse("createaddition:main")).orElseThrow();
        var search=net.minecraft.world.item.CreativeModeTabs.searchTab();
        var result=new JsonArray();
        boolean computer=net.neoforged.fml.ModList.get().isLoaded("computercraft");
        var excluded=computer?Set.of("cake_base","cake_base_baked"):Set.of("cake_base","cake_base_baked","digital_adapter");
        int registered=0;
        for (var id:new TreeSet<>(BuiltInRegistries.ITEM.keySet())) {
            if (!id.getNamespace().equals("createaddition")) continue;
            registered++;
            var item=BuiltInRegistries.ITEM.getOptional(id).orElseThrow();
            long main=category.getDisplayItems().stream().filter(stack->stack.is(item)).count();
            long indexed=search.getDisplayItems().stream().filter(stack->stack.is(item)).count();
            System.out.println("LP_ELECTRICAL_TAB "+id+" main="+main+" search="+indexed);
            long expected=excluded.contains(id.getPath())?0:1;
            require(main==expected && indexed==expected,id+" expected "+expected+" got "+main+"/"+indexed);
            if (expected==1) result.add(id.getPath());
        }
        require(registered==46 && result.size()==46-excluded.size(),"Missing electrical item registrations");
        return result;
    }

    static void run(ServerLevel world) throws IOException {
        var items=tabItems();
        var entries=world.getRecipeManager().getRecipes().stream()
                .filter(r->r.id().getNamespace().equals("createaddition") &&
                        r.id().getPath().matches("(rolling|charging|liquid_burning)/.+"))
                .sorted(Comparator.comparing(RecipeHolder::id)).toList();
        var before=new JsonObject();
        var after=new JsonObject();
        var ops=world.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        for (var holder:entries) {
            var encoded=Recipe.CODEC.encodeStart(ops,holder.value()).getOrThrow();
            var again=Recipe.CODEC.parse(ops,encoded).getOrThrow();
            var expected=snapshot(holder,world);
            require(expected.equals(snapshot(new RecipeHolder<>(holder.id(),again),world)),encoded);
            before.add(holder.id().getPath(),expected);
        }
        require(entries.size()==before.size() && before.has("liquid_burning/lava") &&
                before.has("liquid_burning/biofuel") && before.has("rolling/iron_ingot") &&
                before.has("charging/copper_block"),before.keySet());
        var wire=new RegistryFriendlyByteBuf(Unpooled.buffer(),world.registryAccess(),ConnectionType.NEOFORGE);
        int size;
        try {
            ClientboundUpdateRecipesPacket.STREAM_CODEC.encode(wire,new ClientboundUpdateRecipesPacket(entries));
            size=wire.readableBytes();
            var packet=ClientboundUpdateRecipesPacket.STREAM_CODEC.decode(wire);
            require(!wire.isReadable() && packet.getRecipes().size()==entries.size(),wire.readableBytes());
            for (var holder:packet.getRecipes()) {
                var row=snapshot(holder,world);
                String key=holder.id().getPath();
                require(row.equals(before.get(key)),key+": "+before.get(key)+" -> "+row);
                after.add(key,row);
            }
            require(before.equals(after),"Missing electrical recipe after packet");
        } finally {
            wire.release();
        }
        var record=new JsonObject();
        record.addProperty("bytes",size);
        record.add("recipes",after);
        record.add("visible",items);
        Files.writeString(Path.of("electrical-packet.json"),record.toString(),StandardOpenOption.CREATE_NEW);
        System.out.println("LP_ELECTRICAL_PACKET "+size+" "+after.size());
    }
}
