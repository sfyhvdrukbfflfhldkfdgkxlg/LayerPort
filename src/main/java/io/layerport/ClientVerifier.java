package io.layerport;

import java.util.*;
import net.fabricmc.mappingio.tree.*;

/** Force client bytecode through the same game class loader without invoking main or creating a session. */
final class ClientVerifier {
    static void run(RuntimeHost runtime) throws Exception {
        Game game = runtime.game;
        Map<String,String> types = new LinkedHashMap<>();
        types.put("entry",game.main);
        if (game.version.equals("1.7.10") || game.version.equals("1.12.2")) {
            String[] ids = game.version.equals("1.7.10") ?
                new String[]{"bao","bdw","bee","bjf","blt","bma"} : new String[]{"bib","blk","blr","bsb","buq","buy"};
            String[] labels = {"Minecraft","GuiScreen","GuiMainMenu","WorldClient","EntityRenderer","RenderGlobal"};
            for (int i=0; i<ids.length; i++) types.put(labels[i],ids[i]);
        } else {
            MemoryMappingTree ns = new Symbols.Pool(game).vanilla(game.version);
            for (String id : Arrays.asList("Minecraft", "Options", "gui/screens/Screen", "gui/screens/TitleScreen",
                    "gui/screens/inventory/InventoryScreen", "gui/screens/inventory/CreativeModeInventoryScreen",
                    "multiplayer/ClientLevel", "renderer/GameRenderer", "renderer/LevelRenderer",
                    ns == null ? "renderer/block/ModelBlockRenderer" : "renderer/block/BlockRenderDispatcher",
                    "renderer/texture/TextureManager")) {
                String name = "net/minecraft/client/" + id;
                if (ns != null && game.api == null) {
                    if (ns.getClass(name) == null) throw new IllegalStateException("缺少该版本的客户端类名 " + name);
                    name = ns.getClass(name).getDstName(0);
                }
                types.put(id,name.replace('/','.'));
            }
        }
        if (game.api != null) {
            types.put("clientLifecycle","net.neoforged.neoforge.client.loading.ClientModLoader");
            types.put("window","com.mojang.blaze3d.platform.Window");
        }
        for (Map.Entry<String,String> entry : types.entrySet()) {
            Class<?> type = Class.forName(entry.getValue(),false,runtime.loader);
            if (type.getClassLoader() != runtime.loader) throw new IllegalStateException("客户端类隔离失败 " + type);
            int members = type.getDeclaredConstructors().length + type.getDeclaredFields().length +
                          type.getDeclaredMethods().length;
            Main.log("verified type %s %s members=%d",entry.getKey(),type.getName(),members);
        }
        Main.log("verified %d client types, no client main, rendering, session or gameplay", types.size());
        if (runtime.options.opts.containsKey("verify-content")) {
            Class<?> shared = Class.forName("net.minecraft.SharedConstants",true,runtime.loader);
            shared.getMethod("tryDetectVersion").invoke(null);
            Class<?> bootstrap = Class.forName("net.minecraft.server.Bootstrap",true,runtime.loader);
            bootstrap.getMethod("bootStrap").invoke(null);
            Class<?> language = Class.forName("net.neoforged.neoforge.server.LanguageHook",true,runtime.loader);
            language.getMethod("loadBuiltinLanguages").invoke(null);
            Class<?> adapter = Class.forName("org.layerport.v121.Host",true,runtime.loader);
            adapter.getMethod("clientBegin",Runnable.class,boolean.class).invoke(null,
                (Runnable)() -> Main.log("client registry events finished"),false);
            Class<?> registries = Class.forName("net.minecraft.core.registries.BuiltInRegistries",true,runtime.loader);
            Class<?> registry = Class.forName("net.minecraft.core.Registry",true,runtime.loader);
            for (String id : Arrays.asList("BLOCK","ITEM","BLOCK_ENTITY_TYPE","ENTITY_TYPE","MENU","RECIPE_TYPE")) {
                Object table = registries.getField(id).get(null);
                Set<?> keys = (Set<?>)registry.getMethod("keySet").invoke(table);
                Map<String,Integer> counts = new TreeMap<>();
                for (Object key : keys) counts.merge(key.toString().split(":",2)[0],1,Integer::sum);
                Main.log("client registry %s %s",id,counts);
            }
            Main.log("verified client registries, no session or graphical run");
        }
        String probe = runtime.options.opts.get("client-probe");
        if (probe != null) {
            Main.log("running requested client test %s",probe);
            Class<?> type = Class.forName(probe,false,runtime.loader);
            if (type.getClassLoader() != runtime.loader) throw new IllegalStateException("客户端探针未隔离 " + probe);
            type.getMethod("test").invoke(null);
            Main.log("client test returned %s",probe);
        }
    }
}
