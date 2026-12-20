package org.layerport.tests.menu;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/** Inspect the recipe on screen, not just the recipe stored in the game.
 * JEI stays optional for the rest of the client regression suite. */
final class ExtruderPages {
    private static final String CATEGORY="recipe.category.IRecipeCategory", TYPE="recipe.RecipeType";
    private static final String GUI="runtime.IRecipesGui", MANAGER="recipe.IRecipeManager";
    private static final String LAYOUT="gui.IRecipeLayoutDrawable", ROLE="recipe.RecipeIngredientRole";
    private record Page(Object category,Object recipe) {}
    private final Object gui;
    private final List<Page> pages=new ArrayList<>();
    private int index, frames;
    private final Set<String> digests=new HashSet<>();

    private static Class<?> api(String name) throws Exception {
        return Class.forName("mezz.jei.api."+name);
    }
    private static Object read(String type,Object receiver,String method) throws Exception {
        return api(type).getMethod(method).invoke(receiver);
    }

    static Object connectedCodec(Minecraft mc) throws Exception {
        Object runtime=Class.forName("mezz.jei.common.Internal").getMethod("getJeiRuntime").invoke(null);
        Object helpers=read("runtime.IJeiRuntime",runtime,"getJeiHelpers");
        Object helper=read("helpers.IJeiHelpers",helpers,"getCodecHelper");
        var codec=(com.mojang.serialization.Codec<?>)read("helpers.ICodecHelper",helper,"getRecipeHolderCodec");
        List<String> ids=new ArrayList<>();
        for (String material:List.of("basalt","limestone","stone","scoria","cobblestone"))
            ids.add("create_mechanical_extruder:extruding/"+material);
        if (Boolean.getBoolean("layerport.liveCrafts20"))
            for (String path:List.of("rolling/iron_ingot","rolling/straw","charging/copper_block",
                    "liquid_burning/lava","liquid_burning/biofuel")) ids.add("createaddition:"+path);
        for (String id:ids) {
            Object decoded=codec.parse(com.mojang.serialization.JsonOps.INSTANCE,
                    new com.google.gson.JsonPrimitive(id)).getOrThrow();
            var actual=mc.level.getRecipeManager().byKey(net.minecraft.resources.ResourceLocation.parse(id)).orElseThrow();
            if (decoded!=actual) throw new AssertionError("JEI resolved an obsolete recipe holder "+id);
        }
        return codec;
    }

    ExtruderPages() throws Exception {
        Object runtime=Class.forName("mezz.jei.common.Internal").getMethod("getJeiRuntime").invoke(null);
        gui=read("runtime.IJeiRuntime",runtime,"getRecipesGui");
        Object manager=read("runtime.IJeiRuntime",runtime,"getRecipeManager");
        Object lookup=read(MANAGER,manager,"createRecipeCategoryLookup");
        List<?> all=((Stream<?>)read("recipe.IRecipeCategoriesLookup",lookup,"get")).toList();
        if (Boolean.getBoolean("layerport.liveCrafts20")) {
            String pkg="com.mrh0.createaddition.compat.jei.";
            add(manager,all,pkg+"RollingMillCategory","rolling/iron_ingot","rolling/straw");
            add(manager,all,pkg+"ChargingCategory","charging/copper_block");
            add(manager,all,pkg+"LiquidBurningCategory","liquid_burning/lava","liquid_burning/biofuel");
        }
        if (Boolean.getBoolean("layerport.liveExtruder20")) {
            int start=pages.size();
            add(manager,all,"com.oierbravo.createmechanicalextruder.compat.jei.ExtrudingCategory");
            if (pages.size()-start!=5) throw new AssertionError("Expected five JEI extruding recipes: "+(pages.size()-start));
        }
        show();
    }

    private void add(Object manager,List<?> all,String name,String... selected) throws Exception {
        List<?> found=all.stream().filter(c -> c.getClass().getName().equals(name)).toList();
        if (found.size()!=1) throw new AssertionError("JEI category missing or ambiguous: "+name+" "+found);
        Object category=found.get(0);
        Object type=read(CATEGORY,category,"getRecipeType");
        Object recipes=api(MANAGER).getMethod("createRecipeLookup",api(TYPE)).invoke(manager,type);
        List<?> available=((Stream<?>)read("recipe.IRecipeLookup",recipes,"get")).toList();
        if (selected.length==0) {
            for (Object recipe:available) pages.add(new Page(category,recipe));
        }
        for (String id:selected) {
            List<?> matched=available.stream().filter(r -> r instanceof net.minecraft.world.item.crafting.RecipeHolder<?> h
                    && h.id().toString().equals("createaddition:"+id)).toList();
            if (matched.size()!=1) throw new AssertionError("Expected one JEI recipe "+id+" in "+available);
            pages.add(new Page(category,matched.get(0)));
        }
    }

    private void show() throws Exception {
        api(GUI).getMethod("showRecipes",api(CATEGORY),List.class,List.class)
            .invoke(gui,pages.get(index).category(),List.of(pages.get(index).recipe()),List.of());
        frames=0;
    }

    private String ingredients(Object layout,String role) throws Exception {
        Object key=api(ROLE).getField(role).get(null);
        Object view=read(LAYOUT,layout,"getRecipeSlotsView");
        List<?> slots=(List<?>)api("gui.ingredient.IRecipeSlotsView").getMethod("getSlotViews",api(ROLE)).invoke(view,key);
        List<String> names=new ArrayList<>();
        for (Object slot:slots) {
            Object typed=((Optional<?>)read("gui.ingredient.IRecipeSlotView",slot,"getDisplayedIngredient")).orElseThrow();
            Object value=read("ingredients.ITypedIngredient",typed,"getIngredient");
            if (value instanceof ItemStack item) {
                names.add(BuiltInRegistries.ITEM.getKey(item.getItem())+"*"+item.getCount());
            } else if (value instanceof FluidStack fluid) {
                names.add(BuiltInRegistries.FLUID.getKey(fluid.getFluid())+"*"+fluid.getAmount());
            } else throw new AssertionError("Unexpected JEI entry "+value);
        }
        Collections.sort(names);
        return String.join(",",names);
    }

    boolean advance(Minecraft mc) throws Exception {
        if (++frames<6) return false;
        if (mc.screen==null || !mc.screen.getClass().getName().equals("mezz.jei.gui.recipes.RecipesGui"))
            throw new AssertionError("Missing JEI screen "+mc.screen);
        List<?> layouts=(List<?>)read(GUI,gui,"getVisibleRecipeLayouts");
        if (layouts.size()!=1) throw new AssertionError("Unexpected JEI pages "+layouts.size());
        Object layout=layouts.get(0);
        if (read(LAYOUT,layout,"getRecipeCategory")!=pages.get(index).category() ||
                read(LAYOUT,layout,"getRecipe")!=pages.get(index).recipe())
            throw new AssertionError("JEI displayed another recipe");
        Object recipe=pages.get(index).recipe();
        String id=((net.minecraft.world.item.crafting.RecipeHolder<?>)recipe).id().toString();
        try (NativeImage image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int[] pixels=image.getPixelsRGBA();
            int colors=(int)Arrays.stream(pixels).distinct().limit(2048).count();
            ByteBuffer data=ByteBuffer.allocate(pixels.length*4);
            data.asIntBuffer().put(pixels);
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.array()));
            if (pixels.length<640*360 || colors<64 || !digests.add(sha)) throw new AssertionError("Blank or duplicate JEI frame");
            System.out.printf(Locale.ROOT,"LP_LIVE_JEI %s in=%s out=%s colors=%d sha256=%s%n",
                    id,ingredients(layout,"INPUT"),ingredients(layout,"OUTPUT"),colors,sha);
        }
        if (++index==pages.size()) {
            mc.screen.onClose();
            return true;
        }
        show();
        return false;
    }
}
