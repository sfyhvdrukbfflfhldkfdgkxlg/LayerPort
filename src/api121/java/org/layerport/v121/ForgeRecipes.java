package org.layerport.v121;

import com.google.gson.*;
import com.mojang.serialization.*;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.common.conditions.ConditionalOps;
import net.neoforged.neoforge.common.conditions.ICondition;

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
    // Legacy callbacks do not accept DynamicOps. Retain the active lookup for
    // the duration of a callback only, including nested recipe decoding.
    private static final ThreadLocal<DynamicOps<JsonElement>> ACTIVE = new ThreadLocal<>();
    private static DynamicOps<JsonElement> jsonOps() {
        return ACTIVE.get()==null?JsonOps.INSTANCE:ACTIVE.get();
    }
    private static <R> R scoped(DynamicOps<?> ops, java.util.function.Supplier<R> work) {
        DynamicOps<JsonElement> parent=ACTIVE.get();
        ACTIVE.set(ops instanceof RegistryOps<?> reg?reg.withParent(JsonOps.INSTANCE):JsonOps.INSTANCE);
        try { return work.get(); }
        finally {
            if (parent==null) ACTIVE.remove();
            else ACTIVE.set(parent);
        }
    }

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
        default <T> Recipe<?> layerport$decode(ResourceLocation id,JsonObject json,DynamicOps<T> ops,MapLike<T> input) {
            return fromJson(id,json);
        }
        default Stream<String> layerport$keys() {
            return Stream.of(ID,"ingredients","catalyst","result","requiredBonks");
        }

        @Override default MapCodec<Recipe<?>> codec() {
            return new MapCodec<>() {
                @Override public <T> DataResult<Recipe<?>> decode(DynamicOps<T> ops, MapLike<T> input) {
                    try {
                        JsonObject json = ops.convertTo(JsonOps.INSTANCE, ops.createMap(input.entries())).getAsJsonObject();
                        if (!json.has(ID)) return DataResult.error(() -> "Missing original recipe ID in Forge data");
                        var id = ResourceLocation.parse(json.remove(ID).getAsString());
                        Recipe<?> recipe = scoped(ops,()->layerport$decode(id,json,ops,input));
                        if (recipe==null) return DataResult.error(() -> "Rejected Forge recipe "+id);
                        if (!id.equals(((Identified)recipe).getId()))
                            return DataResult.error(() -> "Forge serializer changed ID " + id);
                        return DataResult.success(recipe);
                    } catch (RuntimeException error) {
                        return DataResult.error(() -> "Forge recipe: " + error);
                    }
                }
                @Override public <T> RecordBuilder<T> encode(Recipe<?> recipe, DynamicOps<T> ops, RecordBuilder<T> prefix) {
                    var json = scoped(ops,()->layerport$recipeJson(new JsonObject(), recipe));
                    json.addProperty(ID, ((Identified)recipe).getId().toString());
                    for (var entry : json.entrySet())
                        prefix = prefix.add(entry.getKey(), JsonOps.INSTANCE.convertTo(ops, entry.getValue()));
                    return prefix;
                }
                @Override public <T> Stream<T> keys(DynamicOps<T> ops) {
                    return layerport$keys().map(ops::createString);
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

    public interface ConditionalSerializer extends LegacySerializer {
        Recipe<?> fromJson(ResourceLocation id, JsonObject json, ICondition.IContext context);
        @Override default <T> Recipe<?> layerport$decode(ResourceLocation id,JsonObject json,DynamicOps<T> ops,MapLike<T> input) {
            return fromJson(id,json,ConditionalOps.retrieveContext().decode(ops,input).getOrThrow());
        }
        @Override default Stream<String> layerport$keys() {
            return Stream.of(ID,"input","ingredient","result","energy","maxChargeRate","burnTime","superheated","conditions");
        }
        @Override default JsonObject layerport$recipeJson(JsonObject json,Recipe<?> value) {
            if (value instanceof Charging r) {
                json.add("input",toJson(r.getIngredient()));
                json.add("result",outputJson(r.getResultItem()));
                json.addProperty("energy",r.getEnergy());
                json.addProperty("maxChargeRate",r.getMaxChargeRate());
            } else if (value instanceof Burning r) {
                json.add("input",r.getFluidIngredient().serialize());
                json.addProperty("burnTime",r.getBurnTime());
                json.addProperty("superheated",r.isSuperheated());
            } else if (value instanceof Rolling r) {
                json.add("input",toJson(r.getIngredient()));
                json.add("result",outputJson(r.getResultItem()));
            } else throw new IllegalArgumentException("Unknown Forge recipe "+value);
            return json;
        }
    }

    public interface Rolling {
        Ingredient getIngredient();
        ItemStack getResultItem();
    }
    public interface Charging extends Rolling {
        int getEnergy();
        int getMaxChargeRate();
    }
    public interface Burning {
        FluidIngredient getFluidIngredient();
        int getBurnTime();
        boolean isSuperheated();
    }
    private static JsonObject outputJson(ItemStack value) {
        var row=ItemStack.CODEC.encodeStart(jsonOps(),value).getOrThrow().getAsJsonObject();
        row.add("item",row.remove("id"));
        return row;
    }

    // The pinned rolling serializer implements all three read/write callbacks
    // itself. Its writeToJson delegates to the old processing recipe base.
    public abstract static class RollingBase<R extends Recipe<?>> implements LegacySerializer {
        protected final Object factory;
        protected RollingBase(Object factory) { this.factory=java.util.Objects.requireNonNull(factory); }
        @Override public Stream<String> layerport$keys() {
            return Stream.of(ID,"input","result","ingredients","results");
        }
        @Override public JsonObject layerport$recipeJson(JsonObject row,Recipe<?> value) {
            var rolling=(Rolling)value;
            JsonArray input=new JsonArray(),output=new JsonArray();
            input.add(toJson(rolling.getIngredient()));
            output.add(outputJson(rolling.getResultItem()));
            row.add("ingredients",input);
            row.add("results",output);
            return row;
        }
        protected final void writeToJson(JsonObject row,Recipe<?> value) { layerport$recipeJson(row,value); }
    }

    public static <I extends RecipeInput,T extends Recipe<I>> java.util.Optional<T> find(
            RecipeManager manager,RecipeType<T> type,I input,net.minecraft.world.level.Level level) {
        return manager.getRecipeFor(type,input,level).map(RecipeHolder::value);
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
        return Ingredient.CODEC_NONEMPTY.parse(jsonOps(), data).getOrThrow();
    }
    public static JsonElement toJson(Ingredient item) {
        return Ingredient.CODEC_NONEMPTY.encodeStart(jsonOps(), item).getOrThrow();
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
        return ItemStack.CODEC.parse(jsonOps(), result(source)).getOrThrow();
    }
    public static ItemStack readItem(FriendlyByteBuf buf) {
        return ItemStack.OPTIONAL_STREAM_CODEC.decode((RegistryFriendlyByteBuf)buf);
    }
    public static FriendlyByteBuf writeItem(FriendlyByteBuf buf, ItemStack stack) {
        return writeItemStack(buf,stack,true);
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

    /** Retain the tag key through reload and synchronization. Create 6 on 1.20.1
     * tests fluid identity here, leaving the amount check to the machine. */
    public static final class FluidIngredient {
        public static final FluidIngredient EMPTY = new FluidIngredient();
        private final FluidStack stack;
        private final TagKey<Fluid> tag;
        private final int amount;
        private FluidIngredient() { stack = FluidStack.EMPTY; tag=null; amount=0; }
        private FluidIngredient(FluidStack original) {
            if (original.isEmpty()) throw new IllegalArgumentException("Empty Forge fluid ingredient");
            stack = original.copy();
            tag=null;
            amount=stack.getAmount();
        }
        private FluidIngredient(ResourceLocation id,int amount) {
            if (amount<=0) throw new IllegalArgumentException("Invalid tag amount "+amount);
            tag=TagKey.create(Registries.FLUID,id);
            this.amount=amount;
            stack=FluidStack.EMPTY;
        }
        public SizedFluidIngredient sized() {
            if (this==EMPTY) throw new IllegalStateException("Unused fluid slot");
            return tag==null?SizedFluidIngredient.of(stack.copy()):SizedFluidIngredient.of(tag,amount);
        }
        public boolean test(FluidStack candidate) {
            if (candidate==null) throw new IllegalArgumentException("Fluid stack cannot be null");
            return tag==null?!stack.isEmpty() && stack.getFluid().isSame(candidate.getFluid()):candidate.is(tag);
        }
        public List<FluidStack> getMatchingFluidStacks() {
            if (tag==null) return stack.isEmpty()?List.of():List.of(stack.copy());
            return java.util.Arrays.stream(sized().getFluids()).map(FluidStack::copy).toList();
        }
        public static FluidIngredient fromFluid(Fluid fluid, int amount) {
            return new FluidIngredient(new FluidStack(fluid, amount));
        }
        public static boolean isFluidIngredient(JsonElement data) {
            return data.isJsonObject() && (data.getAsJsonObject().has("fluid") || data.getAsJsonObject().has("fluidTag"));
        }
        public static FluidIngredient deserialize(JsonElement data) {
            JsonObject row = data.getAsJsonObject();
            if (row.has("fluidTag")==row.has("fluid") || (row.has("nbt") && !row.getAsJsonObject("nbt").isEmpty()))
                throw new IllegalArgumentException("Unsupported Forge fluid data " + row);
            if (row.has("fluidTag"))
                return new FluidIngredient(ResourceLocation.parse(row.get("fluidTag").getAsString()),row.get("amount").getAsInt());
            ResourceLocation key = ResourceLocation.parse(row.get("fluid").getAsString());
            Fluid fluid = BuiltInRegistries.FLUID.getOptional(key).orElseThrow(() -> new IllegalArgumentException("Unknown fluid " + key));
            int amount = row.get("amount").getAsInt();
            if (amount <= 0 || fluid == Fluids.EMPTY) throw new IllegalArgumentException("Invalid fluid " + row);
            return fromFluid(fluid, amount);
        }
        public JsonObject serialize() {
            if (this==EMPTY) throw new IllegalStateException("Cannot serialize an unused fluid slot");
            JsonObject row = new JsonObject();
            if (tag==null) {
                row.addProperty("fluid", BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString());
                row.add("nbt", new JsonObject());
            } else row.addProperty("fluidTag",tag.location().toString());
            row.addProperty("amount", amount);
            return row;
        }
        public static FluidIngredient read(FriendlyByteBuf buf) {
            return new FluidIngredient(FluidStack.STREAM_CODEC.decode((RegistryFriendlyByteBuf)buf));
        }
        public void write(FriendlyByteBuf buf) {
            if (tag!=null) throw new IllegalArgumentException("Expected an exact fluid slot");
            FluidStack.STREAM_CODEC.encode((RegistryFriendlyByteBuf)buf, stack);
        }
        public static FluidIngredient readFuel(FriendlyByteBuf buf) {
            return buf.readBoolean()?new FluidIngredient(buf.readResourceLocation(),buf.readVarInt()):read(buf);
        }
        public void writeFuel(FriendlyByteBuf buf) {
            buf.writeBoolean(tag!=null);
            if (tag==null) write(buf);
            else {
                buf.writeResourceLocation(tag.location());
                buf.writeVarInt(amount);
            }
        }
    }
}
