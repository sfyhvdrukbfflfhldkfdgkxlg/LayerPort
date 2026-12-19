package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Migrate simple static resources only. Dynamic item overrides need the item-property graph. */
final class AssetRules {
    private static byte[] encode(JsonObject json) {
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject language(byte[] input) throws IOException {
        JsonObject lang = new JsonObject();
        for (String line : IO.utf8(input).split("\\r?\\n")) {
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) throw new IOException("无法识别的语言键值 " + line);
            String key = line.substring(0,eq);
            if (lang.has(key)) throw new IOException("语言键重复 " + key);
            lang.addProperty(key,line.substring(eq+1).replaceAll("%(\\d+\\$)?[\\d.]*[df]","%$1s"));
        }
        return lang;
    }

    private static void keys(JsonObject object, String... allowed) throws IOException {
        Set<String> unknown = new TreeSet<>(object.keySet());
        unknown.removeAll(Arrays.asList(allowed));
        if (!unknown.isEmpty()) throw new IOException("客户端模型含未转换字段 " + unknown);
    }

    static Map<String,byte[]> migrate(String name, byte[] input, boolean definitions) throws IOException {
        Map<String,byte[]> output = new LinkedHashMap<>();
        String[] parts = name.split("/",3);
        if (parts.length != 3 || !parts[1].matches("[a-z0-9._-]+"))
            throw new IOException("无效资源路径 " + name);
        String ns = parts[1], file = parts[2];
        if (file.matches("lang/[^/]+\\.lang")) {
            output.put("assets/" + ns + "/" + file.substring(0,file.length()-5).toLowerCase(Locale.ROOT) + ".json", encode(language(input)));
            return output;
        }
        if (file.matches("lang/[^/]+\\.json|textures/.+\\.png(\\.mcmeta)?|(.*/)?(icon|logo)\\.png")) {
            output.put(name,input);
            return output;
        }
        if (file.matches("blockstates/.+\\.json")) {
            JsonObject states = JsonParser.parseString(IO.utf8(input)).getAsJsonObject();
            keys(states,"variants");
            JsonObject variants = states.getAsJsonObject("variants");
            if (variants == null || variants.size() == 0) throw new IOException("方块状态缺少 variants");
            for (JsonElement variant : variants.asMap().values()) {
                JsonObject v = variant.getAsJsonObject();
                keys(v,"model","x","y","uvlock","weight");
                if (!v.has("model")) throw new IOException("方块状态缺少 model");
            }
        } else if (file.matches("models/(item|block)/.+\\.json")) {
            JsonObject model = JsonParser.parseString(IO.utf8(input)).getAsJsonObject();
            keys(model,"parent","textures","display","ambientocclusion","gui_light");
            if (!model.has("parent") || !model.get("parent").getAsString().matches("([a-z0-9._-]+:)?(block|item)/[a-z0-9._/-]+"))
                throw new IOException("仅转换静态 parent 模型");
            if (definitions && file.startsWith("models/item/")) {
                String id = file.substring("models/item/".length(),file.length()-5);
                JsonObject definition = new JsonObject(), root = new JsonObject();
                definition.addProperty("type","minecraft:model");
                definition.addProperty("model",ns + ":item/" + id);
                root.add("model",definition);
                output.put("assets/" + ns + "/items/" + id + ".json",encode(root));
            }
        } else throw new IOException("尚未迁移客户端资源 " + name);
        output.put(name,input);
        return output;
    }
}
