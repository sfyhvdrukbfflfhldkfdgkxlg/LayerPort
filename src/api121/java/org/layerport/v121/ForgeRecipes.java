package org.layerport.v121;

import com.google.gson.*;
import com.mojang.serialization.*;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

/** Connect pre-1.20.2 resource-aware serializers to the 1.21 recipe protocol.
 * Both endpoints need the adapter. IDs belong to RecipeHolder now, so preserve
 * them through the data migration and explicitly include them on the wire. */
public final class ForgeRecipes {
    private ForgeRecipes() {}
    // Create 6 on Forge used one shared java.util.Random for processing chance.
    // Keep a shared, thread-safe 48-bit source for the new rollOutput signature.
    public static final net.minecraft.util.RandomSource PROCESSING_RANDOM =
            net.minecraft.util.RandomSource.createThreadSafe();
    private static final String ID = "layerport_recipe_id";

    public interface Identified {
        ResourceLocation getId();
    }

    public interface Export extends Identified {
        RecipeSerializer<?> getType();
        void serializeRecipeData(JsonObject row);
        JsonObject serializeAdvancement();
        ResourceLocation getAdvancementId();

        default JsonObject serializeRecipe() {
            JsonObject row = new JsonObject();
            row.addProperty("type", BuiltInRegistries.RECIPE_SERIALIZER.getKey(getType()).toString());
            serializeRecipeData(row);
            return row;
        }
    }

    public interface LegacySerializer extends RecipeSerializer<Recipe<?>> {
        Recipe<?> fromJson(ResourceLocation id, JsonObject data);
        JsonObject layerport$recipeJson(JsonObject data, Recipe<?> recipe);
        Recipe<?> fromNetwork(ResourceLocation id, FriendlyByteBuf buffer);
        void toNetwork(FriendlyByteBuf buffer, Recipe<?> value);

        @Override default MapCodec<Recipe<?>> codec() {
            return new MapCodec<>() {
                @Override public <T> DataResult<Recipe<?>> decode(DynamicOps<T> ops, MapLike<T> input) {
                    try {
                        JsonObject json = ops.convertTo(JsonOps.INSTANCE, ops.createMap(input.entries())).getAsJsonObject();
                        if (!json.has(ID)) return DataResult.error(() -> "Missing original recipe ID in Forge data");
                        var id = ResourceLocation.parse(json.remove(ID).getAsString());
                        Recipe<?> recipe = fromJson(id, json);
                        if (!id.equals(((Identified)recipe).getId()))
                            return DataResult.error(() -> "Forge serializer changed ID " + id);
                        return DataResult.success(recipe);
                    } catch (RuntimeException error) {
                        return DataResult.error(() -> "Forge recipe: " + error);
                    }
                }
                @Override public <T> RecordBuilder<T> encode(Recipe<?> recipe, DynamicOps<T> ops, RecordBuilder<T> prefix) {
                    var json = layerport$recipeJson(new JsonObject(), recipe);
                    json.addProperty(ID, ((Identified)recipe).getId().toString());
                    for (var entry : json.entrySet())
                        prefix = prefix.add(entry.getKey(), JsonOps.INSTANCE.convertTo(ops, entry.getValue()));
                    return prefix;
                }
                @Override public <T> Stream<T> keys(DynamicOps<T> ops) {
                    return Stream.of(ID,"ingredients","catalyst","result","requiredBonks").map(ops::createString);
                }
            };
        }

        @Override default StreamCodec<RegistryFriendlyByteBuf, Recipe<?>> streamCodec() {
            return new StreamCodec<>() {
                @Override public void encode(RegistryFriendlyByteBuf buffer, Recipe<?> value) {
                    buffer.writeResourceLocation(((Identified)value).getId());
                    toNetwork(buffer, value);
                }
                @Override public Recipe<?> decode(RegistryFriendlyByteBuf buffer) {
                    ResourceLocation id = buffer.readResourceLocation();
                    var recipe = fromNetwork(id, buffer);
                    if (!id.equals(((Identified)recipe).getId()))
                        throw new IllegalArgumentException("Forge wire ID changed " + id);
                    return recipe;
                }
            };
        }
    }

    public static List<? extends Recipe<?>> values(List<? extends RecipeHolder<?>> recipes) {
        return recipes.stream().map(RecipeHolder::value).toList();
    }

    public static SimpleContainer container(RecipeInput input) {
        SimpleContainer slots = new SimpleContainer(input.size());
        for (int i = 0; i < input.size(); i++) slots.setItem(i, input.getItem(i).copy());
        return slots;
    }

    public static Ingredient fromJson(JsonElement data) {
        return Ingredient.CODEC_NONEMPTY.parse(JsonOps.INSTANCE, data).getOrThrow();
    }
    public static JsonElement toJson(Ingredient item) {
        return Ingredient.CODEC_NONEMPTY.encodeStart(JsonOps.INSTANCE, item).getOrThrow();
    }
    public static Ingredient fromNetwork(FriendlyByteBuf buf) {
        return Ingredient.CONTENTS_STREAM_CODEC.decode((RegistryFriendlyByteBuf)buf);
    }
    public static void toNetwork(Ingredient item, FriendlyByteBuf buf) {
        Ingredient.CONTENTS_STREAM_CODEC.encode((RegistryFriendlyByteBuf)buf, item);
    }

    private static JsonObject result(JsonElement source) {
        JsonObject item = source.getAsJsonObject().deepCopy();
        if (item.has("nbt")) throw new IllegalArgumentException("Unconverted result NBT " + source);
        if (item.has("item")) {
            if (item.has("id")) throw new IllegalArgumentException("Ambiguous item " + source);
            item.add("id", item.remove("item"));
        }
        return item;
    }

    public static ItemStack itemStackFromJson(JsonObject source) {
        return ItemStack.CODEC.parse(JsonOps.INSTANCE, result(source)).getOrThrow();
    }
    public static ItemStack readItem(FriendlyByteBuf buf) {
        return ItemStack.OPTIONAL_STREAM_CODEC.decode((RegistryFriendlyByteBuf)buf);
    }
    public static FriendlyByteBuf writeItemStack(FriendlyByteBuf buf, ItemStack stack, boolean shareTag) {
        // The target codec sends synchronized data components; never send server-only components.
        ItemStack.OPTIONAL_STREAM_CODEC.encode((RegistryFriendlyByteBuf)buf, stack);
        return buf;
    }

    // Codecs supplied by the actual Create build, resolved inside the game class loader.
    public static <T> T deserialize(JsonElement raw, Codec<T> codec) {
        return codec.parse(JsonOps.INSTANCE, result(raw)).getOrThrow();
    }
    public static <T> JsonElement serialize(T value, Codec<T> codec) {
        return codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();
    }
    public static <T> T read(FriendlyByteBuf buf, StreamCodec<RegistryFriendlyByteBuf,T> codec) {
        return codec.decode((RegistryFriendlyByteBuf)buf);
    }
    public static <T> void write(T value, FriendlyByteBuf buf, StreamCodec<RegistryFriendlyByteBuf,T> codec) {
        codec.encode((RegistryFriendlyByteBuf)buf, value);
    }

    /** Exact-fluid branch used in the five bundled recipes. No lossy conversion of
     * tagged ingredients or fluid NBT. The existing matcher reads the stack list. */
    public static final class FluidIngredient {
        public static final FluidIngredient EMPTY = new FluidIngredient();
        private final FluidStack stack;
        private FluidIngredient() { stack = FluidStack.EMPTY; }
        private FluidIngredient(FluidStack original) {
            if (original.isEmpty()) throw new IllegalArgumentException("Empty Forge fluid ingredient");
            stack = original.copy();
        }
        public List<FluidStack> getMatchingFluidStacks() { return stack.isEmpty() ? List.of() : List.of(stack.copy()); }
        public static FluidIngredient fromFluid(Fluid fluid, int amount) {
            return new FluidIngredient(new FluidStack(fluid, amount));
        }
        public static boolean isFluidIngredient(JsonElement data) {
            return data.isJsonObject() && (data.getAsJsonObject().has("fluid") || data.getAsJsonObject().has("fluidTag"));
        }
        public static FluidIngredient deserialize(JsonElement data) {
            JsonObject row = data.getAsJsonObject();
            if (row.has("fluidTag") || (row.has("nbt") && !row.getAsJsonObject("nbt").isEmpty()))
                throw new IllegalArgumentException("Unsupported Forge fluid data " + row);
            ResourceLocation key = ResourceLocation.parse(row.get("fluid").getAsString());
            Fluid fluid = BuiltInRegistries.FLUID.getOptional(key).orElseThrow(() -> new IllegalArgumentException("Unknown fluid " + key));
            int amount = row.get("amount").getAsInt();
            if (amount <= 0 || fluid == Fluids.EMPTY) throw new IllegalArgumentException("Invalid fluid " + row);
            return fromFluid(fluid, amount);
        }
        public JsonObject serialize() {
            if (stack.isEmpty()) throw new IllegalStateException("Cannot serialize an unused fluid slot");
            JsonObject row = new JsonObject();
            row.addProperty("fluid", BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString());
            row.addProperty("amount", stack.getAmount());
            row.add("nbt", new JsonObject());
            return row;
        }
        public static FluidIngredient read(FriendlyByteBuf buf) {
            return new FluidIngredient(FluidStack.STREAM_CODEC.decode((RegistryFriendlyByteBuf)buf));
        }
        public void write(FriendlyByteBuf buf) {
            FluidStack.STREAM_CODEC.encode((RegistryFriendlyByteBuf)buf, stack);
        }
    }
}
