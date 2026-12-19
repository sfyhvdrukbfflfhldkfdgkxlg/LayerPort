package io.layerport;

import com.google.gson.*;
import java.util.*;
import java.util.jar.*;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/** Resource schemas through data pack 48. A merge always precedes any path or JSON conversion. */
final class Data121 {
    private final List<Pending> items=new ArrayList<>();
    private static final class Pending {
        final String item,tag;
        final JsonObject function;
        Pending(String item,String tag,JsonObject function) {
            this.item=item;
            this.tag=tag;
            this.function=function;
        }
    }

    private static final class Table {
        final Map<String,byte[]> files;
        final String path;
        final int source;
        final JsonElement data;
        final List<Pending> items;
        Table(Map<String,byte[]> files,String path,int source,JsonElement data,List<Pending> items) {
            this.files=files; this.path=path; this.source=source; this.data=data; this.items=items;
        }
    }

    private final List<Table> deferred=new ArrayList<>();
    private final Map<Map<String,byte[]>,List<String>> functions=new IdentityHashMap<>();
    boolean pending(Map<String,byte[]> files) {
        if (functions.containsKey(files)) return true;
        for (Table table:deferred) if (table.files==files) return true;
        return false;
    }
    private static int edge(JsonElement format,boolean high) {
        if (format.isJsonArray()) {
            if (format.getAsJsonArray().size()!=2) throw new IllegalArgumentException("Expected two format bounds");
            return PackSet.component(format.getAsJsonArray().get(high?1:0));
        }
        if (format.isJsonObject()) {
            String key=high?"max_inclusive":"min_inclusive";
            if (!format.getAsJsonObject().has(key)) throw new IllegalArgumentException("Missing "+key);
            return PackSet.component(format.getAsJsonObject().get(key));
        }
        return PackSet.component(format);
    }
    private static int low(JsonElement format) { return edge(format,false); }
    private static int high(JsonElement format) { return edge(format,true); }

    static boolean covers(JsonObject meta,int major) {
        if (!meta.has("pack") || !meta.get("pack").isJsonObject()) return false;
        JsonObject pack=meta.getAsJsonObject("pack");
        if (!pack.has("pack_format")) return false;
        int declared=PackSet.component(pack.get("pack_format"));
        if (!pack.has("supported_formats")) return declared==major;
        JsonElement range=pack.get("supported_formats");
        int start=low(range),end=high(range);
        return start<=declared && declared<=end && start<=major && major<=end;
    }

    static void select(JarFile jar,JsonObject meta,Map<String,JarEntry> files,Mod mod) throws IOException {
        if (meta.has("filter")) throw new IOException("跨版本包过滤规则需要独立的资源来源");
        if (!meta.has("overlays")) return;
        JsonObject pack=meta.getAsJsonObject("pack");
        int format=pack.has("supported_formats") ? Math.min(48,high(pack.get("supported_formats")))
                : pack.get("pack_format").getAsInt();
        if (format>48 || (pack.has("supported_formats") && low(pack.get("supported_formats"))>format))
            throw new IOException("没有可迁移的数据包格式");
        Set<String> selected=new LinkedHashSet<>();
        for (JsonElement row : meta.getAsJsonObject("overlays").getAsJsonArray("entries")) {
            JsonObject entry=row.getAsJsonObject();
            String dir=entry.get("directory").getAsString();
            if (!dir.matches("[A-Za-z0-9._-]+") || dir.contains("..")) throw new IOException("无效 overlay 目录 "+dir);
            JsonElement range=entry.get("formats");
            if (format<low(range) || format>high(range)) continue;
            selected.add(dir);
            String prefix=dir+"/";
            for (Enumeration<JarEntry> list=jar.entries();list.hasMoreElements();) {
                JarEntry e=list.nextElement();
                if (e.isDirectory() || !e.getName().startsWith(prefix+"data/")) continue;
                files.put(e.getName().substring(prefix.length()),e);
            }
        }
        mod.notes.add("按原包声明叠加数据格式 "+format+" "+selected+"，再迁移到 48");
        Main.log("overlay %s at format %d: %s",mod.id,format,selected);
    }

    static boolean supports(Mod m) {
        return m.named121 && Arrays.asList("1.16.5","1.18.2","1.19.2","1.20.1").contains(m.source);
    }

    static String migratePath(String path) {
        return path.replace("/worldgen/configured_structure_feature/","/worldgen/structure/");
    }

    static int version(String source) throws IOException {
        switch (source) {
            case "1.16.5": return 2586;
            case "1.18.2": return 2975;
            case "1.19.2": return 3120;
            case "1.20.1": return 3465;
            case "1.21.1": return 3955;
            default: throw new IOException("未知原版数据版本 "+source);
        }
    }

    private static byte[] encode(JsonElement value) {
        return value.toString().getBytes(StandardCharsets.UTF_8);
    }

    static void move(JsonObject o,String old,String target) throws IOException {
        if (!o.has(old)) return;
        if (o.has(target) && !o.get(target).equals(o.get(old))) throw new IOException("字段冲突 "+old+" 与 "+target);
        o.add(target,o.remove(old));
    }

    private static String text(JsonObject object,String field) {
        JsonElement elem=object.get(field);
        return elem!=null && elem.isJsonPrimitive() ? elem.getAsString() : "";
    }

    static void providers(JsonElement value) throws IOException {
        if (value.isJsonArray()) {
            for (JsonElement element : value.getAsJsonArray()) providers(element);
        } else if (value.isJsonObject()) {
            JsonObject obj=value.getAsJsonObject();
            if (text(obj,"predicate_type").matches("(minecraft:)?(random_)?block_match") &&
                    text(obj,"block").matches("(minecraft:)?grass_path"))
                obj.addProperty("block","minecraft:dirt_path");
            if (text(obj,"Name").matches("(minecraft:)?grass_path")) obj.addProperty("Name","minecraft:dirt_path");
            if (obj.has("value") && obj.get("value").isJsonObject() &&
                    text(obj,"type").matches("(minecraft:)?(uniform|trapezoid|biased_to_bottom|clamped|clamped_normal|weighted_list)")) {
                JsonObject args=obj.getAsJsonObject("value");
                if (args.has("min") || args.has("min_inclusive") || args.has("distribution")) {
                    for (String field : args.keySet()) if (obj.has(field))
                        throw new IOException("随机数提供器属性冲突 "+field);
                    obj.remove("value");
                    for (String field : args.keySet()) obj.add(field,args.get(field));
                }
            }
            for (Map.Entry<String,JsonElement> row : obj.entrySet()) providers(row.getValue());
        }
    }

    static void structure(JsonObject o) throws IOException {
        String type=text(o,"type");
        if (!Arrays.asList("minecraft:village","minecraft:pillager_outpost","minecraft:bastion_remnant").contains(type))
            throw new IOException("未映射的旧结构类型 "+type);
        o.addProperty("type","minecraft:jigsaw");
        JsonObject config=o.remove("config").getAsJsonObject();
        for (Map.Entry<String,JsonElement> row : config.entrySet()) {
            if (o.has(row.getKey()) && !o.get(row.getKey()).equals(row.getValue()))
                throw new IOException("结构配置冲突 "+row.getKey());
            o.add(row.getKey(),row.getValue());
        }
        if (o.has("adapt_noise")) {
            boolean adapt=o.remove("adapt_noise").getAsBoolean();
            o.addProperty("terrain_adaptation",!adapt ? "none" : type.endsWith("bastion_remnant") ? "beard_box" : "beard_thin");
        }
        if (!o.has("start_height")) {
            JsonObject height=new JsonObject();height.addProperty("absolute",0);o.add("start_height",height);
        }
        if (!o.has("project_start_to_heightmap")) o.addProperty("project_start_to_heightmap","WORLD_SURFACE_WG");
        if (!o.has("use_expansion_hack")) o.addProperty("use_expansion_hack",true);
        if (!o.has("max_distance_from_center")) o.addProperty("max_distance_from_center",80);
        if (!o.has("step")) o.addProperty("step","surface_structures");
        if (!o.has("spawn_overrides")) o.add("spawn_overrides",new JsonObject());
    }

    private static void advancement(JsonObject object) throws IOException {
        if (object.has("display")) {
            JsonObject icon=object.getAsJsonObject("display").getAsJsonObject("icon");
            if (icon!=null) move(icon,"item","id");
        }
        if (!object.has("criteria")) return;
        for (Map.Entry<String,JsonElement> e : object.getAsJsonObject("criteria").entrySet()) {
            JsonObject criterion=e.getValue().getAsJsonObject();
            if (!criterion.has("conditions")) continue;
            JsonObject c=criterion.getAsJsonObject("conditions");
            if ("minecraft:location".equals(text(criterion,"trigger")) &&
                    (c.has("feature") || c.has("biome") || c.has("dimension"))) {
                JsonObject location=new JsonObject();
                for (String key : Arrays.asList("feature","biome","dimension")) if (c.has(key)) location.add(key,c.remove(key));
                if (c.has("player")) throw new IOException("无法安全合并两个位置条件");
                JsonObject player=new JsonObject();
                player.add("location",location);
                c.add("player",player);
            }
        }
    }

    private void update(JsonElement value,String item,boolean loot) throws IOException {
        if (value.isJsonArray()) {
            for (JsonElement e : value.getAsJsonArray()) update(e,item,loot);
            return;
        }
        if (!value.isJsonObject()) return;
        JsonObject obj=value.getAsJsonObject();
        String type=text(obj,"type");
        if (loot && (type.equals("minecraft:item") || type.equals("item"))) item=text(obj,"name");
        if (loot && (type.equals("minecraft:loot_table") || type.equals("loot_table"))) move(obj,"name","value");
        if (obj.has("location") && obj.get("location").isJsonObject()) {
            JsonObject loc=obj.getAsJsonObject("location");
            move(loc,"biome","biomes");
            move(loc,"feature","structures");
            move(loc,"structure","structures");
        }
        if ("minecraft:location_check".equals(text(obj,"condition")) && obj.has("predicate")) {
            JsonObject predicate=obj.getAsJsonObject("predicate");
            move(predicate,"biome","biomes");
            move(predicate,"feature","structures");
            move(predicate,"structure","structures");
        }
        switch (text(obj,"function").replace("minecraft:","")) {
            case "set_nbt":
                if (item.isEmpty()) throw new IOException("NBT 战利品函数缺少来源物品");
                items.add(new Pending(item,obj.get("tag").getAsString(),obj));
                break;
            case "set_loot_table":
                if (!obj.has("type")) {
                    if (!item.matches("minecraft:(chest|trapped_chest|barrel|shulker_box|dispenser|dropper|hopper)"))
                        throw new IOException("战利品容器没有对应方块实体类型 "+item);
                    obj.addProperty("type",item);
                }
                break;
            case "set_attributes":
                for (JsonElement element:obj.getAsJsonArray("modifiers")) {
                    JsonObject modifier=element.getAsJsonObject();
                    String op=text(modifier,"operation");
                    switch (op) {
                        case "addition": modifier.addProperty("operation","add_value"); break;
                        case "multiply_base": modifier.addProperty("operation","add_multiplied_base"); break;
                        case "multiply_total": modifier.addProperty("operation","add_multiplied_total"); break;
                    }
                    if (!modifier.has("id")) {
                        String hash=IO.hash(encode(modifier));
                        modifier.addProperty("id","layerport:modifier/"+hash.substring(0,32));
                        modifier.remove("name");
                    }
                }
                break;
            case "enchant_randomly":
                move(obj,"enchantments","options");
                break;
            case "enchant_with_levels":
                if (obj.has("treasure")) {
                    boolean treasure=obj.remove("treasure").getAsBoolean();
                    if (!obj.has("options")) obj.addProperty("options",treasure ?
                            "#minecraft:on_random_loot" : "#minecraft:in_enchanting_table");
                }
                break;
        }
        for (Map.Entry<String,JsonElement> pair : obj.entrySet()) update(pair.getValue(),item,loot);
    }

    byte[] convert(Mod m,String original,byte[] raw) throws IOException {
        items.clear();
        if ("1.21.1".equals(m.source)) return raw; // Already at data pack 48.
        String path=original.split("/",3)[2];
        // Worldgen registries read JSON only. Keep the author's accompanying
        // notes and archives as opaque resources, never unpack or execute them.
        if (path.matches("(worldgen|dimension_type|dimension)/.+\\.(txt|zip)")) return raw;
        if (path.startsWith("tags/") || path.startsWith("structures/") || path.startsWith("structure/")
                || path.startsWith("functions/") && path.endsWith(".mcfunction")) return raw;
        // Files immediately under a namespace are opaque pack metadata, outside
        // the game's registry folders. Preserve them in place.
        if (path.matches("[A-Za-z0-9._-]+\\.json")) return raw;
        if (!path.endsWith(".json") || !path.matches("(worldgen|dimension_type|dimension|wolf_variant|loot_tables|advancements|predicates|item_modifiers)/.*"))
            throw new IOException("未适配的文件 "+original);
        String text=IO.utf8(raw);
        // The entire JSON matches the author's later 1.2.8 resource once this
        // one registry key is corrected (discounting whitespace). Only the
        // authenticated release and affected resource get the erratum.
        if ("255015ab6007ca374003d38d62fd923effa20a7073eacbe6a1a0239d44c38e42".equals(m.sha256)
                && original.equals("data/nullscape/worldgen/placed_feature/crystal/crystal.json")) {
            String typo="\"minecraft:obsidiann\"";
            if (text.indexOf(typo)<0 || text.indexOf(typo)!=text.lastIndexOf(typo))
                throw new IOException("原始晶体配置不符合 1.2.2 的勘误条件");
            text=text.replace(typo,"\"minecraft:obsidian\"");
            Main.log("Nullscape 1.2.2 crystal: applied the 1.2.8 obsidian palette correction in memory");
        }
        JsonElement parsed=JsonParser.parseString(text);
        if (path.startsWith("worldgen/") || path.startsWith("dimension_type/") || path.startsWith("dimension/"))
            providers(parsed);
        if (path.startsWith("worldgen/configured_structure_feature/")) structure(parsed.getAsJsonObject());
        else if (path.startsWith("worldgen/biome/")) {
            JsonObject biome=parsed.getAsJsonObject();
            if (biome.has("precipitation")) biome.addProperty("has_precipitation",
                    !"none".equals(biome.remove("precipitation").getAsString()));
        } else if (path.startsWith("advancements/") || path.startsWith("loot_tables/") ||
                path.startsWith("item_modifiers/") || path.startsWith("predicates/")) {
            if (path.startsWith("advancements/")) advancement(parsed.getAsJsonObject());
            update(parsed,"",path.startsWith("loot_tables/"));
        }
        if (!items.isEmpty()) pending=parsed;
        return encode(parsed);
    }

    private JsonElement pending;
    private void patches(JsonElement node,String id) throws IOException {
        if (node.isJsonArray()) {
            for (JsonElement child:node.getAsJsonArray()) patches(child,id);
        } else if (node.isJsonObject()) {
            JsonObject o=node.getAsJsonObject();
            if ("item".equals(Data26.id(o,"type")) && o.has("name")) id=o.get("name").getAsString();
            if ("set_components".equals(Data26.id(o,"function"))) {
                if (id==null || !o.has("components") || !o.get("components").isJsonObject())
                    throw new IOException("Component patch without a source item or component map");
                if (o.getAsJsonObject("components").size()>0) items.add(new Pending(id,null,o));
            }
            for (Map.Entry<String,JsonElement> row:o.entrySet())
                if (!row.getKey().equals("components")) patches(row.getValue(),id);
        }
    }

    void queueComponentPatches(String path,byte[] raw) throws IOException {
        if (!path.matches("data/[^/]+/loot_table/.+\\.json")) return;
        if (pending!=null || !items.isEmpty()) throw new IOException("Overlapping component migrations");
        JsonElement data=JsonParser.parseString(IO.utf8(raw));
        patches(data,null);
        if (!items.isEmpty()) pending=data;
    }

    void queue(Mod m,Map<String,byte[]> files,String path) throws IOException {
        if (pending==null) return;
        deferred.add(new Table(files,path,version(m.source),pending,new ArrayList<>(items)));
        pending=null;
    }

    void queueFunction(Map<String,byte[]> files,String path) throws IOException {
        if (!path.matches("data/[^/]+/function/.+\\.mcfunction")) return;
        String script=IO.utf8(files.get(path));
        if (script.contains("HandItems") || script.contains("ArmorItems"))
            functions.computeIfAbsent(files,k->new ArrayList<>()).add(path);
    }

    void finish(GameLoader loader) throws Exception {
        if (deferred.isEmpty() && functions.isEmpty()) return;
        Method fix=Class.forName("org.layerport.v121.ItemUpgrade",true,loader)
                .getMethod("components",String.class,String.class,int.class);
        Method patch=null;
        int count=0;
        for (Table table : deferred) {
            for (Pending item : table.items) {
                String components;
                try {
                    if (item.tag==null) {
                        if (patch==null) patch=fix.getDeclaringClass().getMethod("patch",String.class,String.class,int.class);
                        components=(String)patch.invoke(null,item.item,item.function.get("components").toString(),table.source);
                    } else {
                        components=(String)fix.invoke(null,item.item,item.tag,table.source);
                        item.function.remove("tag");
                        item.function.addProperty("function","minecraft:set_components");
                    }
                } catch (ReflectiveOperationException e) {
                    throw new IOException("Item migration failed for "+item.item+" from "+table.path,e);
                }
                item.function.add("components",JsonParser.parseString(components));
                count++;
            }
            table.files.put(table.path,encode(table.data));
        }
        Main.log("migrated %d loot functions with the game item data fixer",count);
        deferred.clear();
        if (!functions.isEmpty()) {
            Method summon=fix.getDeclaringClass().getMethod("summon",String.class,String.class,int.class);
            int upgraded=0;
            for (Map.Entry<Map<String,byte[]>,List<String>> source:functions.entrySet()) {
                Map<String,byte[]> files=source.getKey();
                for (String path:source.getValue()) {
                    try {
                        files.put(path,Data2612.function(IO.utf8(files.get(path)),summon).getBytes(StandardCharsets.UTF_8));
                        upgraded++;
                    } catch (Exception e) {
                        throw new IOException("Equipment conversion failed in "+path,e);
                    }
                }
            }
            Main.log("migrated equipment in %d functions",upgraded);
            functions.clear();
        }
    }
}
