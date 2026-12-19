package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;

/** A virtual extra folder source, backed by content-addressed, local-only derived ZIPs. */
final class PackSet {
    final Game game;
    final Recipes recipes;
    final Data121 resources121=new Data121();
    private final Set<Mod> delayedViews=new LinkedHashSet<>();
    private final Map<String,String> lootSources=new LinkedHashMap<>();
    private boolean itemsBound;
    private boolean featuresBound;
    private final Set<String> preFlattening=new LinkedHashSet<>();
    private final Set<String> oldForgeTemplates=new LinkedHashSet<>();
    final Map<String,JsonObject> legacy = new TreeMap<>();
    private final Map<String,Map<String,byte[]>> data = new LinkedHashMap<>(), assets = new LinkedHashMap<>();
    private final Map<String,String> owners = new HashMap<>();
    final boolean singular;
    final boolean old;
    private long size;
    private int converted;
    volatile Path serverDir, clientDir;

    PackSet(Game game) {
        this.game = game;
        recipes = new Recipes(game.version);
        singular = Versions.compare(game.version, "1.21") >= 0;
        old = Versions.compare(game.version, "1.16") < 0;
    }

    private static int format(String game, boolean resources) {
        switch (game) {
        case "1.16.5": return 6;
        case "1.18.2": return resources ? 8 : 9;
        case "1.19.2": return resources ? 9 : 10;
        case "1.20.1": return 15;
        case "1.21": case "1.21.1": return resources ? 34 : 48;
        case "26.1.2": return resources ? 84 : 101;
        case "26.4": return resources ? 104 : 129;
        default: throw new IllegalArgumentException("没有原生数据包接口 " + game);
        }
    }

    private static final Map<String,String> RENAMES = new LinkedHashMap<>();

    // Modern packs have separate data and resource format pairs. An integer
    // upper bound includes all minor releases of that major.
    static boolean covers(JsonObject meta,int major) {
        return covers(meta,major,0);
    }

    static boolean covers(JsonObject meta,int major,int minor) {
        if (major<0 || minor<0) return false;
        JsonElement element=meta.get("pack");
        if (element==null || !element.isJsonObject()) return false;
        JsonObject pack=element.getAsJsonObject();
        if (!pack.has("min_format") || !pack.has("max_format")) return false;
        try {
            long first=bound(pack.get("min_format"));
            JsonElement maximum=pack.get("max_format");
            long last=bound(maximum) | (maximum.isJsonArray()?0:Integer.MAX_VALUE);
            long exact=(((long)major)<<32) | minor;
            return first<=exact && last>=exact;
        } catch (IllegalArgumentException | ArithmeticException e) {
            return false;
        }
    }

    private boolean coversTarget(JsonObject meta,boolean resources) {
        int minor=!resources && game.version.equals("26.1.2") ? 1 : 0;
        return covers(meta,format(game.version,resources),minor);
    }

    private static long bound(JsonElement element) {
        int minor=0;
        if (element.isJsonArray()) {
            JsonArray pair=element.getAsJsonArray();
            if (pair.size()!=2) throw new IllegalArgumentException("Expected a version pair");
            minor=component(pair.get(1));
            element=pair.get(0);
        }
        return (((long)component(element))<<32) | minor;
    }

    static int component(JsonElement e) {
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected a format number");
        int n=e.getAsBigDecimal().intValueExact();
        if (n<0) throw new IllegalArgumentException("Invalid pack format");
        return n;
    }
    static {
        for (String id : Arrays.asList("advancement", "recipe", "function", "structure", "predicate", "item_modifier",
                "loot_table", "tags/block", "tags/item", "tags/fluid", "tags/game_event", "tags/function"))
            RENAMES.put(id + "s", id);
        RENAMES.put("tags/entity_types", "tags/entity_type");
    }

    String migrate(String name) {
        String[] parts = name.split("/", 3);
        if (parts.length != 3) throw new IllegalArgumentException("数据路径格式错误 " + name);
        String rest = parts[2];
        if (singular) for (Map.Entry<String,String> row : RENAMES.entrySet()) {
            if (rest.startsWith(row.getKey() + "/")) {
                rest = row.getValue() + rest.substring(row.getKey().length());
                break;
            }
        }
        return "data/" + parts[1] + "/" + rest;
    }

    private void put(Map<String,Map<String,byte[]>> packs, String id, String path, byte[] bytes) {
        if (path.contains("..") || path.indexOf('\\') >= 0 || !path.matches("[A-Za-z0-9._+/-]+"))
            throw new IllegalArgumentException("不安全的资源路径 " + path);
        if ((size += bytes.length) > 320L << 20) throw new IllegalArgumentException("模组数据包解压后超过 320 MiB");
        if (packs.computeIfAbsent(id, k -> new TreeMap<>()).putIfAbsent(path, bytes) != null)
            throw new IllegalArgumentException("转换后资源路径冲突 " + id + " " + path);
    }

    void register(String mod, String identifier, JsonObject recipe) {
        String id = identifier.contains(":") ? identifier : mod + ":" + identifier;
        String oldOwner = owners.putIfAbsent(id, mod);
        if (oldOwner != null) throw new IllegalArgumentException("配方 ID 冲突 " + oldOwner + " / " + mod + " " + id);
        JsonObject convertedRecipe = recipes.adapt(recipe);
        if (old) legacy.put(id, convertedRecipe);
        else {
            String[] parts = id.split(":", 2);
            String key = "data/" + parts[0] + (singular ? "/recipe/" : "/recipes/") + parts[1] + ".json";
            put(data, mod, key, convertedRecipe.toString().getBytes(StandardCharsets.UTF_8));
        }
        converted++;
    }

    private void legacyTemplates(Mod m) throws IOException {
        for (String id : Arrays.asList("landmarks","end_landmarks")) {
            String dimension = id.equals("landmarks") ? "overworld" : "end";
            String root="data/"+m.id+"/worldgen/";
            String definition="{\"type\":\"layerport:legacy_templates\",\"biomes\":\"#minecraft:is_"+dimension+
                    "\",\"step\":\"surface_structures\",\"spawn_overrides\":{}}";
            String placement="{\"structures\":[{\"structure\":\""+m.id+":"+id+"\",\"weight\":1}],"+
                    "\"placement\":{\"type\":\"minecraft:random_spread\",\"salt\":1271467,\"spacing\":1,\"separation\":0}}";
            put(data,m.id,root+"structure/"+id+".json",definition.getBytes(StandardCharsets.UTF_8));
            put(data,m.id,root+"structure_set/"+id+".json",placement.getBytes(StandardCharsets.UTF_8));
        }
    }

    void collect(Mod m) throws IOException {
        if (m.data + m.assets == 0) return;
        try (JarFile jar = new JarFile(m.path.toFile())) {
            boolean same = game.version.equals(m.source);
            boolean structures2612="structures2612".equals(m.backport);
            int converted2612=0,templates2612=0;
            boolean nativeData=false;
            boolean templates="structure12".equals(m.platformAdapter);
            if ("jigsaw16".equals(m.platformAdapter))
                for (Map.Entry<String,byte[]> file:Jigsaw16.generate(jar).entrySet())
                    put(data,m.id,file.getKey(),file.getValue());
            int imported=0;
            if (templates) {
                legacyTemplates(m);
                preFlattening.add(m.id);
            }
            boolean modern=!same && game.named26() && Data26.supports(m,jar);
            Features26 features=new Features26();
            boolean upgrading=!same && (Data121.supports(m) || modern);
            if (upgrading && (!modern || "jigsaw16".equals(m.platformAdapter)) && m.isFml() && m.data>0)
                oldForgeTemplates.add(m.id);
            Map<String,JarEntry> view=new LinkedHashMap<>();
            for (Enumeration<JarEntry> list=jar.entries();list.hasMoreElements();) {
                JarEntry e=list.nextElement();
                if (!e.isDirectory()) view.put(e.getName(),e);
            }
            if (jar.getEntry("pack.mcmeta") != null) {
                String rawMeta = IO.text(jar, "pack.mcmeta");
                if (m.isFml() && rawMeta.contains("$" + "{pack_format_number}")) {
                    // Some published FML jars still contain the build template. Only the exact
                    // known placeholder can be filled from the validated source game.
                    rawMeta = rawMeta.replace("$" + "{pack_format_number}", Integer.toString(format(m.source,false)))
                                     .replace("$" + "{mod_id}",m.id);
                    m.notes.add("按源版本填入未展开的 pack_format_number");
                    Main.log("resolved pack format template %s %s",m.id,m.source);
                }
                JsonObject meta = JsonParser.parseString(rawMeta).getAsJsonObject();
                if (same && !m.hasCode() && game.named26() && meta.has("pack") &&
                        meta.getAsJsonObject("pack").has("min_format")) {
                    // A content-only archive for the current game can use
                    // serializers beyond the cross-version recipe subset.
                    // Preserve its header, estimates, overlays and bytes and
                    // let the actual target codecs load or reject them.
                    nativeData=true;
                    m.notes.add("原生数据包由 "+game.version+" 游戏编解码器解析并验证，保留原始格式声明");
                    if (m.data>0 && !coversTarget(meta,false))
                        Main.log("NOTICE %s pack header outside target format, retaining original metadata",m.id);
                }
                if (!same && !m.hasCode() && game.named26() && !meta.has("filter") &&
                        (m.data==0 || coversTarget(meta,false)) &&
                        (!game.client || m.assets==0 || coversTarget(meta,true))) {
                    nativeData=true;
                    same=true;
                    modern=false;
                    upgrading=false;
                    m.notes.add("无字节码，作者声明的包格式区间包含目标格式，由游戏原生选择叠加层");
                }
                if (modern && ("1.21.1".equals(m.source) || "1.21".equals(m.source)) && !Data121.covers(meta,48))
                    throw new IOException("源数据包未声明支持 "+m.source+" 的格式 48");
                if (upgrading) Data121.select(jar,meta,view,m);
                else if (meta.has("overlays") || meta.has("filter") || nativeData) {
                    if (!same) throw new IOException("跨版本 overlays/filter 需要专用转换");
                    if (m.data > 0) put(data, m.id, "pack.mcmeta", rawMeta.getBytes(StandardCharsets.UTF_8));
                    if (game.client && m.assets > 0) put(assets, m.id, "pack.mcmeta", rawMeta.getBytes(StandardCharsets.UTF_8));
                    if (meta.has("overlays")) for (JsonElement entry : meta.getAsJsonObject("overlays").getAsJsonArray("entries")) {
                        String root = entry.getAsJsonObject().get("directory").getAsString() + "/";
                        for (Enumeration<JarEntry> list = jar.entries(); list.hasMoreElements();) {
                            JarEntry e = list.nextElement();
                            if (e.isDirectory()) continue;
                            if (e.getName().startsWith(root + "data/"))
                                put(data, m.id, e.getName(), IO.entry(jar, e.getName(), IO.NESTED_LIMIT));
                            if (game.client && e.getName().startsWith(root + "assets/"))
                                put(assets, m.id, e.getName(), IO.entry(jar, e.getName(), IO.NESTED_LIMIT));
                        }
                    }
                }
            }
            for (Map.Entry<String,JarEntry> current : view.entrySet()) {
                String n = current.getKey();
                String actual=current.getValue().getName();
                try {
                    if (structures2612 && n.startsWith("data/")) {
                        byte[] bytes=IO.entry(jar,actual,IO.NESTED_LIMIT);
                        if (n.endsWith(".nbt")) templates2612++;
                        else if (n.endsWith(".json")) {
                            JsonObject resource=JsonParser.parseString(IO.utf8(bytes)).getAsJsonObject();
                            if (DownData.convert(n,resource,true)) {
                                converted2612++;
                                bytes=Data26.encode(resource);
                            }
                        } else throw new IOException("Unexpected Towns resource "+n);
                        put(data,m.id,n,bytes);
                        continue;
                    }
                    if (nativeData && n.startsWith("data/")) {
                        put(data,m.id,n,IO.entry(jar,actual,IO.NESTED_LIMIT));
                        continue;
                    }
                    if (n.matches("data/[^/]+/recipes?/.+\\.json") ||
                            (m.kind == Mod.Kind.LEGACY && n.matches("assets/[^/]+/recipes/.+\\.json"))) {
                        String[] parts = n.split("/",4);
                        register(m.id, parts[1] + ":" + parts[3].substring(0, parts[3].length()-5), IO.object(jar, actual));
                    } else if (templates && n.startsWith("assets/"+m.id+"/structures/") && n.endsWith(".nbt")) {
                        String path="data/"+m.id+"/structure/"+n.split("/",4)[3];
                        put(data,m.id,path,IO.entry(jar,actual,IO.NESTED_LIMIT));
                        imported++;
                    } else if (n.startsWith("data/")) {
                        if (old) throw new IOException("旧版缺少该数据系统");
                        if (upgrading) {
                            String target=Data121.migratePath(migrate(n));
                            byte[] bytes=resources121.convert(m,n,IO.entry(jar,actual,IO.NESTED_LIMIT));
                            if (modern && "26.1.2".equals(game.version)) {
                                bytes=Data2612.convert(game,features,target,bytes);
                                if ("1.21.1".equals(m.source)) resources121.queueComponentPatches(target,bytes);
                            } else if (modern) {
                                target=Data26.path(target);
                                bytes=Data26.convert(game,features,target,bytes);
                            }
                            put(data,m.id,target,bytes);
                            if (modern && "26.1.2".equals(game.version) && "1.21.1".equals(m.source))
                                resources121.queueFunction(data.get(m.id),target);
                            resources121.queue(m,data.get(m.id),target);
                            continue;
                        }
                        if (!same && n.matches("data/[^/]+/loot_tables?/blocks/.+\\.json"))
                            verifyBlockDrop(IO.object(jar,n));
                        else if (!same && !n.matches("data/[^/]+/(tags/.*|structures?/.*\\.nbt)"))
                            throw new IOException("该类数据尚未经过跨版 schema 转换 " + n);
                        put(data, m.id, migrate(n), IO.entry(jar, n, IO.NESTED_LIMIT));
                    } else if (game.client && n.startsWith("assets/")) {
                        if (old) throw new IOException("旧版客户端资源系统未适配");
                        byte[] bytes = IO.entry(jar, n, IO.NESTED_LIMIT);
                        if (same) put(assets, m.id, n, bytes);
                        else for (Map.Entry<String,byte[]> asset : AssetRules.migrate(n, bytes,
                                game.named26()).entrySet()) put(assets,m.id,asset.getKey(),asset.getValue());
                    }
                } catch (RuntimeException | IOException ex) {
                    throw new IOException(m.file + "!" + n + " " + ex.getMessage(), ex);
                }
            }
            if (structures2612) {
                if (!"26.1.2".equals(game.version) || templates2612!=837 || converted2612==0 ||
                        data.get(m.id).size()!=m.data) throw new IOException("Incomplete format 101.1 translation");
                String result="26.4 -> 26.1.2 "+m.id+" convertedJson="+converted2612+" originalTemplates="+templates2612;
                m.notes.add(result);
                Main.log("%s",result);
            }
            if (templates && imported!=183) throw new IOException("结构模板数量异常 "+imported);
            if (modern && data.containsKey(m.id)) {
                if ("26.1.2".equals(game.version)) Data2612.advancementRoots(m,data.get(m.id));
                if (features.retainedColumns>0) m.notes.add(game.version+" 钟乳石簇保留已扫描的洞顶列，避免重复水平抽样跨越两区块，影响 "+features.retainedColumns+" 处");
                FeatureOrder.align(game,data.get(m.id));
                if ("26.4".equals(game.version)) Noise26.migrate(data.get(m.id),features.generated);
                for (Map.Entry<String,byte[]> row:features.generated.entrySet()) put(data,m.id,row.getKey(),row.getValue());
                if (features.codecs && !featuresBound) {
                    EngineAdapters.bindTerrain(RuntimeHost.instance,m);
                    featuresBound=true;
                }
                if (resources121.pending(data.get(m.id))) {
                    if (!itemsBound) EngineAdapters.bindItems(RuntimeHost.instance,m);
                    itemsBound=true;
                    lootSources.put(m.id,m.source);
                } else modernLoot(data.get(m.id),m.source);
                m.notes.add("按目标 "+game.version+" 的数据注册表迁移地形、结构与战利品，仍需实机验证");
            }
        }
    }

    private static void verifyBlockDrop(JsonObject table) throws IOException {
        if (!"minecraft:block".equals(table.get("type").getAsString()) || table.has("functions"))
            throw new IOException("仅转换简单方块掉落表");
        for (JsonElement value : table.getAsJsonArray("pools")) {
            JsonObject pool = value.getAsJsonObject();
            if (pool.has("functions") || !pool.get("rolls").isJsonPrimitive())
                throw new IOException("未适配的方块掉落池");
            for (JsonElement entry : pool.getAsJsonArray("entries")) {
                JsonObject item = entry.getAsJsonObject();
                if (!"minecraft:item".equals(item.get("type").getAsString()) ||
                        !item.has("name") || item.has("functions") || item.has("conditions"))
                    throw new IOException("未适配的掉落物品条件或函数");
            }
            if (pool.has("conditions")) for (JsonElement cond : pool.getAsJsonArray("conditions"))
                if (!"minecraft:survives_explosion".equals(cond.getAsJsonObject().get("condition").getAsString()))
                    throw new IOException("未适配的掉落条件");
        }
    }

    private void tags() {
        for (String tag : recipes.tags) {
            String[] parts = tag.split(":",2);
            JsonObject obj = new JsonObject();
            obj.addProperty("replace", false);
            JsonArray values = new JsonArray();
            values.add(Recipes.fallback(parts[1]));
            obj.add("values", values);
            put(data, "layerport-common", "data/" + parts[0] + "/tags/" +
                (singular ? "item/" : "items/") + parts[1] + ".json", obj.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private Path create(Map<String,Map<String,byte[]>> packs, boolean resources) throws IOException {
        if (packs.isEmpty()) return null;
        int format = format(game.version, resources);
        Map<String,byte[]> result = new LinkedHashMap<>();
        StringBuilder identity = new StringBuilder();
        int i = 0;
        for (Map.Entry<String,Map<String,byte[]>> group : packs.entrySet()) {
            String id = group.getKey();
            JsonObject header = new JsonObject(), meta = new JsonObject();
            header.addProperty("description", "LayerPort / " + id);
            if (game.named26()) {
                JsonArray pair=new JsonArray();
                pair.add(format);
                pair.add(!resources && game.version.equals("26.1.2") ? 1 : 0);
                header.add("min_format", pair);
                header.add("max_format", pair);
            } else header.addProperty("pack_format", format);
            meta.add("pack", header);
            group.getValue().putIfAbsent("pack.mcmeta", meta.toString().getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                for (Map.Entry<String,byte[]> resource : group.getValue().entrySet()) {
                    ZipEntry e = new ZipEntry(resource.getKey());
                    e.setTime(0L);
                    zip.putNextEntry(e);
                    zip.write(resource.getValue());
                    zip.closeEntry();
                }
            }
            String filename = String.format(Locale.ROOT, "layerport-%03d-%s.zip", i++, id.toLowerCase(Locale.ROOT));
            byte[] binary = bytes.toByteArray();
            result.put(filename, binary);
            identity.append(filename).append(IO.hash(binary));
        }
        Path path = game.root.resolve("packs").resolve(IO.hash(identity.toString()));
        for (Map.Entry<String,byte[]> group : result.entrySet()) {
            Path dest = path.resolve(group.getKey());
            if (!IO.valid(dest, IO.hash(group.getValue()))) IO.write(dest, group.getValue());
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(path)) {
            for (Path file : files)
                if (!result.containsKey(file.getFileName().toString())) throw new IOException("缓存目录出现额外文件 " + file);
        }
        return path;
    }

    // When the real Fabric resource loader is active it already enumerates containers.
    // Give it one target-version view and avoid mounting the same tags/loot twice.
    // The configuration phase can already use migrated worldgen JSON. The
    // pending item upgrades concern loot and templates, never structure sets.
    Set<String> pendingNames(Mod m) {
        if (!m.viewPending || !delayedViews.contains(m)) throw new IllegalStateException(m.id);
        Set<String> names=new TreeSet<>();
        names.addAll(assets.getOrDefault(m.id,Collections.emptyMap()).keySet());
        names.addAll(data.getOrDefault(m.id,Collections.emptyMap()).keySet());
        return names;
    }

    InputStream pendingJson(Mod m,String name) throws IOException {
        if (!m.viewPending || !delayedViews.contains(m) ||
                !name.matches("data/[a-z0-9._-]+/(?:worldgen/(?:structure|structure_set)|tags/worldgen/biome)/[a-z0-9._/-]+\\.json") ||
                Arrays.asList(name.split("/")).contains(".."))
            throw new IllegalStateException("数据升级尚未完成 "+m.id+"!"+name);
        byte[] file=data.getOrDefault(m.id,Collections.emptyMap()).get(name);
        if (file==null) throw new FileNotFoundException(m.id+"!"+name);
        return new ByteArrayInputStream(file);
    }

    void provideToResourceLoader(Mod m) throws IOException {
        if (m.kind == Mod.Kind.LIBRARY || m.kind == Mod.Kind.LEGACY) return;
        if (!assets.containsKey(m.id) && !data.containsKey(m.id)) return;
        if (!m.viewPending && (resources121.pending(data.get(m.id)) || oldForgeTemplates.contains(m.id))) {
            delayedViews.add(m);
            m.viewPending=true;
            return;
        }
        Map<String,byte[]> files = new TreeMap<>();
        if (assets.containsKey(m.id)) files.putAll(assets.get(m.id));
        if (data.containsKey(m.id)) files.putAll(data.get(m.id));
        if (m.kind != Mod.Kind.FABRIC || !game.version.equals(m.source)) {
            long total = 0;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (JarFile original = new JarFile(m.path.toFile()); ZipOutputStream zip = new ZipOutputStream(out)) {
                for (Enumeration<JarEntry> list = original.entries(); list.hasMoreElements();) {
                    JarEntry e = list.nextElement();
                    String path = e.getName();
                    if (e.isDirectory() || path.equals("pack.mcmeta") || path.startsWith("data/") ||
                            (game.client && path.startsWith("assets/")) || files.containsKey(path) ||
                            path.matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)")) continue;
                    if ((total += e.getSize()) > 256L << 20) throw new IOException("资源视图过大 " + m.file);
                    ZipEntry clone = new ZipEntry(path);
                    clone.setTime(0L);
                    zip.putNextEntry(clone);
                    try (InputStream in = original.getInputStream(e)) { IO.transfer(in,zip,IO.NESTED_LIMIT); }
                    zip.closeEntry();
                }
                for (Map.Entry<String,byte[]> row : files.entrySet()) {
                    ZipEntry converted = new ZipEntry(row.getKey());
                    converted.setTime(0L);
                    zip.putNextEntry(converted);
                    zip.write(row.getValue());
                    zip.closeEntry();
                }
            }
            byte[] binary = out.toByteArray();
            m.viewHash = IO.hash(binary);
            m.resourceView = game.root.resolve("view").resolve(m.viewHash + ".jar");
            if (!IO.valid(m.resourceView,m.viewHash)) IO.write(m.resourceView,binary);
        }
        data.remove(m.id);
        assets.remove(m.id);
        m.notes.add("使用 Fabric Resource Loader 挂载此模组的目标版本资源");
        Main.log("resources delegated to Fabric Resource Loader for %s",m.id);
    }

    private boolean upgraded;

    void beforeEntrypoints(GameLoader loader) throws Exception {
        if (!delayedViews.isEmpty()) upgrade(loader);
    }

    private void modernLoot(Map<String,byte[]> entries,String source) throws IOException {
        if ("26.1.2".equals(game.version)) Data2612.loot(entries,source);
        else Data26.loot(entries,source);
    }

    private void upgrade(GameLoader loader) throws Exception {
        if (upgraded) return;
        resources121.finish(loader);
        for (Map.Entry<String,String> source:lootSources.entrySet())
            modernLoot(data.get(source.getKey()),source.getValue());
        for (String id:preFlattening) Class.forName("org.layerport.v121.TemplateUpgrade",true,loader)
                .getMethod("upgrade",Map.class).invoke(null,data.get(id));
        if (!oldForgeTemplates.isEmpty()) {
            java.lang.reflect.Method fix=Class.forName("org.layerport.v121.TemplateUpgrade",true,loader)
                    .getMethod("attributes",Map.class);
            for (String id:oldForgeTemplates) if (data.containsKey(id)) {
                int count=(Integer)fix.invoke(null,data.get(id));
                if (count!=0) Main.log("migrated %d Forge entity gravity attributes in %s",count,id);
            }
        }
        // Mount the view only after all item and nested entity upgrades.
        for (Mod m:delayedViews) {
            provideToResourceLoader(m);
            m.viewPending=false;
        }
        delayedViews.clear();
        upgraded=true;
    }

    void finish(GameLoader loader) throws Exception {
        upgrade(loader);
        tags();
        if (old) {
            Legacy.install(game.version, loader, legacy);
        } else {
            serverDir = create(data, false);
            clientDir = create(assets, true);
        }
        Main.log("packs data=%d resources=%d convertedRecipes=%d", data.size(), assets.size(), converted);
        assets.clear();
        data.clear();
    }
}
