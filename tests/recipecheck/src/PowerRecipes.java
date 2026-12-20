package org.layerport.tests;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Only the test server gets this fixture. Use game recipes, inventory handling and entities. */
final class PowerRecipes {
    private static final String MOD="create_power_loader";
    private static final List<String> MATERIALS=List.of("andesite","brass");

    private static void require(boolean value,Object detail) {
        if (!value) throw new AssertionError(detail);
    }
    private static ItemStack stack(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow());
    }
    private static CraftingInput input(ServerLevel world,boolean brass,boolean invalid) throws Exception {
        String pattern=brass ? "GGGGG"+"G   G"+"G R G"+"CPPPC"+"CCSCC" : "GGG"+"GRG"+"CSC";
        var stacks=new ArrayList<ItemStack>();
        for (char c:pattern.toCharArray()) stacks.add(switch (c) {
            case 'G' -> stack("minecraft:glass");
            case 'C' -> stack(brass?"create:brass_casing":"create:andesite_casing");
            case 'S' -> stack("create:shaft");
            case 'P' -> stack("create:precision_mechanism");
            case 'R' -> stack(invalid?"minecraft:obsidian":"minecraft:respawn_anchor");
            case ' ' -> ItemStack.EMPTY;
            default -> throw new AssertionError(c);
        });
        return brass ? MechanicalGrid.input(world,5,5,stacks) : CraftingInput.of(3,3,stacks);
    }
    private static JsonObject check(ServerLevel level,Collection<RecipeHolder<?>> entries) throws Exception {
        var data=new JsonObject();
        var remaining=new HashSet<>(MATERIALS);
        for (var entry:entries) {
            String key=entry.id().getPath();
            boolean brass=key.endsWith("brass_chunk_loader");
            String material=brass?"brass":"andesite";
            String path="empty_"+material+"_chunk_loader";
            require(remaining.remove(material) && entry.id().toString().equals(MOD+":crafting/"+path),entry.id());
            var recipe=(ShapedRecipe)entry.value();
            var valid=input(level,brass,false);
            require(recipe.matches(valid,level) && !recipe.matches(input(level,brass,true),level),"Grid "+entry.id());
            var output=recipe.assemble(valid,level.registryAccess());
            require(output.is(stack(MOD+":"+path).getItem()) && output.getCount()==1,output);
            var row=new JsonObject();
            row.addProperty("id",entry.id().toString());
            row.addProperty("product",BuiltInRegistries.ITEM.getKey(output.getItem()).toString());
            row.addProperty("count",output.getCount());
            row.addProperty("shape",valid.width()+"x"+valid.height());
            row.addProperty("filled",valid.ingredientCount());
            if (brass) {
                boolean mirrored=(boolean)recipe.getClass().getMethod("acceptsMirrored").invoke(recipe);
                require(!mirrored,"Changed acceptMirrored");
                row.addProperty("mirrored",mirrored);
            }
            data.add(material,row);
        }
        require(remaining.isEmpty(),remaining);
        return data;
    }

    private static JsonObject capture(ServerLevel level,String material,InteractionHand hand,int count) {
        String path=material+"_chunk_loader";
        var player=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"GridTester"));
        require(!player.isCreative(),"Test needs survival mode");
        var held=stack(MOD+":empty_"+path);
        held.setCount(count);
        var reward=stack(MOD+":"+path).getItem();
        player.setItemInHand(hand,held);
        var cow=Objects.requireNonNull(EntityType.COW.create(level));
        var ghast=Objects.requireNonNull(EntityType.GHAST.create(level));
        try {
            var pos=level.getSharedSpawnPos().above(12);
            cow.moveTo(pos,0,0);
            ghast.moveTo(pos.above(6),0,0);
            player.moveTo(pos,0,0);
            require(level.addFreshEntity(cow) && level.addFreshEntity(ghast),"Failed to add capture subjects");
            var rejected=held.interactLivingEntity(player,cow,hand);
            require(rejected==InteractionResult.PASS && !cow.isRemoved() && held.getCount()==count &&
                    player.getInventory().countItem(reward)==0,"Captured a cow");
            var result=held.interactLivingEntity(player,ghast,hand);
            var after=player.getItemInHand(hand);
            // The released mod explicitly returns FAIL after a successful capture.
            require(result==InteractionResult.FAIL && ghast.isRemoved() && held.getCount()==count-1 &&
                    player.getInventory().countItem(reward)==1 &&
                    after.is(count==1 ? reward : held.getItem()) && after.getCount()==1,"Bad capture "+material+" "+after);
            var data=new JsonObject();
            data.addProperty("hand",hand.name());
            data.addProperty("cow",rejected.name());
            data.addProperty("ghast",result.name());
            data.addProperty("removed",ghast.isRemoved());
            data.addProperty("empty_left",held.getCount());
            data.addProperty("reward",player.getInventory().countItem(reward));
            data.addProperty("held",BuiltInRegistries.ITEM.getKey(after.getItem()).toString());
            return data;
        } finally {
            if (!cow.isRemoved()) cow.discard();
            if (!ghast.isRemoved()) ghast.discard();
        }
    }

    static void run(ServerLevel level) {
        try {
            verify(level);
        } catch (Exception e) {
            throw new IllegalStateException("Power Loader recipes and capture",e);
        }
    }

    private static void verify(ServerLevel level) throws Exception {
        var main=BuiltInRegistries.CREATIVE_MODE_TAB.getOptional(ResourceLocation.parse(MOD+":main")).orElseThrow();
        var result=new JsonObject();
        var tabs=new JsonObject();
        for (var material:MATERIALS) for (String prefix:List.of("empty_","")) {
            String name=prefix+material+"_chunk_loader";
            var item=stack(MOD+":"+name).getItem();
            var row=new JsonObject();
            for (var tab:List.of(main,CreativeModeTabs.searchTab())) {
                long count=tab.getDisplayItems().stream().filter(s->s.is(item)).count();
                require(count==1,"Tab "+name+" "+tab.getDisplayName()+" count "+count);
                row.addProperty(tab==main?"main":"search",count);
            }
            tabs.add(name,row);
        }
        result.add("tabs",tabs);
        var entries=level.getRecipeManager().getRecipes().stream().filter(r->r.id().getNamespace().equals(MOD))
                .sorted(Comparator.comparing(RecipeHolder::id)).toList();
        var before=check(level,entries);
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
        try {
            ClientboundUpdateRecipesPacket.STREAM_CODEC.encode(buf,new ClientboundUpdateRecipesPacket(entries));
            result.addProperty("bytes",buf.readableBytes());
            var after=check(level,ClientboundUpdateRecipesPacket.STREAM_CODEC.decode(buf).getRecipes());
            require(!buf.isReadable() && before.equals(after),"Power recipe packet "+before+" -> "+after);
            result.add("recipes",after);
        } finally { buf.release(); }
        result.add("andesite",capture(level,"andesite",InteractionHand.MAIN_HAND,1));
        result.add("brass",capture(level,"brass",InteractionHand.OFF_HAND,2));
        Files.writeString(Path.of("power-packet.json"),result.toString(),StandardOpenOption.CREATE_NEW);
        System.out.println("LP_POWER_PACKET "+result.get("bytes")+" "+entries.size());
    }
}
