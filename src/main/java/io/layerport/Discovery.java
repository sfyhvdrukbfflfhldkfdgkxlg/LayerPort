package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.stream.*;
import org.objectweb.asm.*;
import org.tomlj.*;

/** Metadata-only pass. No class in a candidate archive is initialized while deciding whether to load it. */
final class Discovery {
    static final String FABRIC = "fabric.mod.json";
    static final String FORGE = "META-INF/mods.toml";
    static final String NEO = "META-INF/neoforge.mods.toml";
    static final String LOCATOR = "META-INF/services/net.neoforged.neoforgespi.locating.IModFileCandidateLocator";
    static final String GRAPHICS = "META-INF/services/net.neoforged.neoforgespi.earlywindow.GraphicsBootstrapper";
    private static final java.util.regex.Pattern RECIPE =
        java.util.regex.Pattern.compile("(data|assets)/[^/]+/recipes?/.+\\.json");
    final List<Mod> mods = new ArrayList<>();
    final Game game;
    private final Map<String, String> sources = new HashMap<>();
    private long unpacked;
    private boolean named121;

    Discovery(Game game) { this.game = game; }

    List<Mod> scan(Options opt) throws IOException {
        named121 = opt.opts.containsKey("neo-api") && "1.21.1".equals(game.version);
        Path origins = opt.path("sources", opt.dir.resolve("layerport-sources.json"));
        if (Files.exists(origins) || opt.opts.containsKey("sources")) {
            JsonObject config = JsonParser.parseString(IO.utf8(IO.read(Files.newInputStream(origins), IO.META_LIMIT))).getAsJsonObject();
            for (Map.Entry<String,JsonElement> row : config.entrySet()) {
                if (!row.getKey().matches("[a-f0-9]{64}") || !Game.INDEX.has(row.getValue().getAsString()))
                    throw new IOException("来源文件须为 SHA-256 到原版游戏版本的 JSON 映射 " + origins);
                sources.put(row.getKey(), row.getValue().getAsString());
            }
        }
        Files.createDirectories(opt.mods);
        try (Stream<Path> files = Files.list(opt.mods)) {
            for (Path path : files.filter(p -> Files.isRegularFile(p) &&
                    p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).sorted().collect(Collectors.toList()))
                scanJar(path, path.getFileName().toString(), null, 0);
        }
        return mods;
    }

    private void scanJar(Path path, String name, Mod parent, int depth) throws IOException {
        if (mods.size() >= 2048 || depth > 8) throw new IOException("嵌套 JAR 数量或层级超过限制 " + name);
        Mod mod = new Mod(path, IO.hash(path), name);
        mod.named121 = named121;
        if (parent != null) mod.parent = parent.id;
        mods.add(mod);
        try (JarFile jar = new JarFile(path.toFile(), true)) {
            if (jar.size() > 200000) throw new IOException("Too many entries");
            Attributes mf = jar.getManifest() == null ? new Attributes() : jar.getManifest().getMainAttributes();
            if (mf.getValue("FMLCorePlugin") != null || jar.getEntry("META-INF/coremods.json") != null ||
                    jar.getEntry("META-INF/services/cpw.mods.modlauncher.api.ITransformationService") != null) {
                mod.mechanisms.add("CoreMod");
                mod.errors.add("需要 CoreMod / ModLauncher 转换服务，未执行第三方转化脚本");
            }
            boolean fabric = jar.getEntry(FABRIC) != null;
            boolean forge = jar.getEntry(FORGE) != null;
            boolean neo = jar.getEntry(NEO) != null;
            String moduleType = mf.getValue("FMLModType");
            boolean distribution = ("LIBRARY".equals(moduleType) || "GAMELIBRARY".equals(moduleType))
                    && jar.getEntry("META-INF/jarjar/metadata.json") != null;
            // FML 4 reads neoforge.mods.toml. An explicitly embedded game
            // library can also carry mods.toml for Forge distributions.
            // In the named host preserve its classes, JarJar and mixins but
            // do not construct an extra Forge mod from that other descriptor.
            if (named121 && parent!=null && parent.kind==Mod.Kind.NEOFORGE &&
                    game.version.equals(parent.source) && forge && !neo && !fabric &&
                    "GAMELIBRARY".equals(moduleType)) {
                forge=false;
                mod.notes.add("FMLModType GAMELIBRARY，NeoForge 依赖按内嵌游戏库加载，保留清单中的 Mixin");
            }
            // Some library distributions advertise the inner mod's TOML on the
            // download, but their executable resources only exist in one JarJar child.
            if (neo) mod.descriptorHash = IO.hash(IO.entry(jar, NEO, IO.META_LIMIT));
            if (distribution && "LIBRARY".equals(moduleType) && neo && !forge && !fabric &&
                    jar.getEntry(LOCATOR) != null) {
                mod.forwardedDescriptor = mod.descriptorHash;
                neo = false;
                mod.notes.add("按库分发的候选包，要求唯一内嵌模块提供逐字节相同的 NeoForge 描述");
            }
            if (fabric && (forge || neo)) mod.notes.add("同一 JAR 含多生态描述，只激活一个入口");
            boolean wantNeo = game.version.equals("1.21.1") || game.named26();
            if (forge && neo && name.matches(".*1\\.(16|18|19|20)(\\.|[x_-]).*") && !name.contains("1.21")) wantNeo = false;
            if (fabric && (!forge && !neo || hasExecutableFabric(jar))) fabric(mod, jar, mf);
            else if (neo && (wantNeo || !forge)) fml(mod, jar, mf, true);
            else if (forge) fml(mod, jar, mf, false);
            else if (!distribution && (jar.getEntry("mcmod.info") != null || parent == null))
                legacy(mod, jar);
            else {
                mod.kind = Mod.Kind.LIBRARY;
                if (distribution) mod.notes.add("FMLModType " + moduleType + "，按 JarJar 声明发现内嵌模块");
                mod.id = "embedded-" + mod.sha256.substring(0, 20);
                mod.version = first(mf.getValue("Implementation-Version"), "0");
                mod.sourceHint = parent == null ? game.version : parent.source;
                String service = "META-INF/services/net.neoforged.neoforgespi.language.IModLanguageLoader";
                if (jar.getEntry(service) != null) {
                    for (String line : IO.text(jar,service).split("\\R")) {
                        String provider = line.split("#",2)[0].trim();
                        if (provider.isEmpty()) continue;
                        if (mod.languageProvider != null || jar.getEntry(provider.replace('.','/')+".class") == null)
                            throw new IOException("语言入口无法唯一解析 " + provider);
                        mod.languageProvider = provider;
                        mod.mechanisms.add("IModLanguageLoader");
                    }
                }
            }
            if (mod.skipped) return;
            if (jar.getEntry(GRAPHICS) != null) {
                for (String line : IO.text(jar,GRAPHICS).split("\\R")) {
                    String provider = line.split("#",2)[0].trim();
                    if (provider.isEmpty()) continue;
                    if (!provider.matches("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*"
                            + "(\\.[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)*") ||
                            jar.getEntry(provider.replace('.','/')+".class") == null)
                        throw new IOException("找不到图形初始化服务 " + provider);
                    unique(mod.graphicsServices,provider);
                }
                mod.mechanisms.add("GraphicsBootstrapper");
                if (game.client && !named121 && !mod.graphicsServices.isEmpty())
                    mod.errors.add("图形初始化服务需要 1.21.1 的 --neo-api auto 运行环境");
            }
            String configs = mf.getValue("MixinConfigs");
            if (configs != null && mod.kind != Mod.Kind.FABRIC)
                for (String config : configs.split(",")) unique(mod.mixins, config.trim());
            if (mod.kind == Mod.Kind.FORGE && mod.mixins.isEmpty()) {
                List<String> configsInRoot = jar.stream().map(JarEntry::getName)
                    .filter(n -> n.endsWith(".mixins.json") && n.length()>12 && n.indexOf('/')<0).collect(Collectors.toList());
                if (configsInRoot.size() == 1) {
                    String config = configsInRoot.get(0);
                    JsonObject candidate = IO.object(jar, config);
                    if (candidate.has("required") && candidate.get("required").getAsBoolean() &&
                            candidate.has("package") && candidate.has("mixins") &&
                            config.replace('-', '_').equals(mod.id.replace('-', '_') + ".mixins.json")) {
                        unique(mod.mixins, config);
                        mod.notes.add("清单没有 MixinConfigs，使用与模组 ID 同名的唯一必需配置 " + config);
                    }
                }
                if (!configsInRoot.isEmpty() && mod.mixins.isEmpty())
                    mod.errors.add("发现未声明的 Mixin 资源，不能确定启用条件 " + configsInRoot);
            }
            if (jar.getEntry("META-INF/accesstransformer.cfg") != null)
                unique(mod.accessTransformers, "META-INF/accesstransformer.cfg");
            if (mf.getValue("FMLAT") != null)
                for (String at : mf.getValue("FMLAT").split("\\s+")) unique(mod.accessTransformers, "META-INF/" + at);
            Map<String,JsonObject> declarations = new HashMap<>();
            if ((mod.isFml() || mod.kind == Mod.Kind.LIBRARY) && jar.getEntry("META-INF/jarjar/metadata.json") != null) {
                for (JsonElement element : IO.object(jar, "META-INF/jarjar/metadata.json").getAsJsonArray("jars")) {
                    JsonObject entry = element.getAsJsonObject();
                    String nested = entry.get("path").getAsString();
                    if (declarations.put(nested,entry) != null) throw new IOException("重复的 JarJar 路径 " + nested);
                    mod.nestedNames.add(nested);
                    if (entry.has("version")) {
                        JsonObject v = entry.getAsJsonObject("version");
                        mod.require(Versions.accepts(v.get("artifactVersion").getAsString(), v.get("range").getAsString()),
                                    "JarJar 版本未满足内嵌声明 " + entry);
                    }
                }
                if (distribution && parent == null) mod.require(!declarations.isEmpty(), "空的 JarJar 分发声明");
            }

            profile(jar, mod);
            if (mod.kind == Mod.Kind.LEGACY) mod.require(!mod.entrypoints.isEmpty(), "没有检测到可执行的旧版 @Mod 类");
            if (mod.isFml() && !mod.lowCode && mod.hasCode() && mod.entrypoints.isEmpty()) {
                // FML 4 accepts zero constructors. Client renderer jars often still expose
                // shared types or resources. Check and link them, without invoking client code.
                if (mod.kind == Mod.Kind.NEOFORGE)
                    mod.notes.add("NeoForge 模块在本端没有构造入口，仍检查依赖、类、变换和资源");
                else mod.errors.add("声明 javafml 但未找到对应的 @Mod 入口");
            }
            if (mod.id == null || !mod.id.matches("[A-Za-z0-9_.-]{1,128}")) mod.errors.add("无效模组 ID " + mod.id);
            if (mod.version == null || mod.version.contains("$" + "{")) mod.errors.add("无法解析模组版本 " + mod.version);
            if (!mod.mixins.isEmpty()) mod.mechanisms.add("Mixin");
            if (!mod.nestedNames.isEmpty()) mod.mechanisms.add("Jar-in-Jar");
            if (mod.aw != null) mod.mechanisms.add("AccessWidener");
            if (!mod.accessTransformers.isEmpty()) mod.mechanisms.add("AccessTransformer");
            if (mod.recipes > 0) mod.mechanisms.add("recipes");
            for (String mixin : mod.mixins)
                mod.require(jar.getEntry(mixin) != null, "找不到 Mixin 配置 " + mixin);
            if (mod.aw != null) mod.require(jar.getEntry(mod.aw) != null, "找不到 AccessWidener " + mod.aw);
            for (String at : mod.accessTransformers)
                mod.require(jar.getEntry(at) != null, "找不到 AccessTransformer " + at);

            String pinned = sources.get(mod.sha256);
            String preferred = mod.kind == Mod.Kind.LEGACY ? (mod.sourceHint == null ? "1.12.2" : null) :
                    (parent == null ? null : parent.source);
            if (preferred == null && !mod.hasCode() && jar.getEntry("pack.mcmeta") != null) {
                JsonObject pack = IO.object(jar, "pack.mcmeta").getAsJsonObject("pack");
                if (pack != null && pack.has("pack_format")) {
                    switch (pack.get("pack_format").getAsInt()) {
                    case 6: preferred = "1.16.5"; break;
                    case 9: preferred = "1.18.2"; break;
                    case 10: preferred = "1.19.2"; break;
                    case 15: preferred = "1.20.1"; break;
                    case 48: preferred = "1.21.1"; break;
                    case 101: preferred = "26.1.2"; break;
                    case 129: preferred = "26.4"; break;
                    }
                }
            }
            mod.source = pinned == null ? Versions.infer(game.version, mod.minecraft, mod.sourceHint, name, preferred) : pinned;
            boolean matrix = NeoProfile.alias(mod, game.version, "minecraft", mod.minecraft) != null;
            if (mod.source == null && matrix) mod.source = game.version;
            // 1.21.0 named NeoForge JARs have a distinct, verifiable build line. A
            // 26.4 host does not inherit the 1.21.1 FML version-support exception.
            if (mod.source==null && game.named26() && mod.kind==Mod.Kind.NEOFORGE &&
                    Versions.accepts("1.21",mod.minecraft) && !Versions.accepts("1.21.1",mod.minecraft) &&
                    (mod.sourceHint==null || "1.21".equals(mod.sourceHint))) mod.source="1.21";
            if (mod.source == null || !(matrix || Versions.accepts(mod.source, mod.minecraft)))
                mod.errors.add("无法在已收录版本内满足游戏约束 " + mod.minecraft + "，编译线索 " + mod.sourceHint);
            else {
                if (mod.sourceHint != null && !Versions.accepts(mod.sourceHint, mod.minecraft)
                        && Versions.train(mod.sourceHint, mod.minecraft) == null)
                    mod.errors.add("构建版本 " + mod.sourceHint + " 与原声明 " + mod.minecraft + " 冲突");
                if (!mod.source.equals(game.version)) {
                    mod.notes.add("跨版本链接 " + mod.source + " → " + game.version + "，原约束 " + mod.minecraft);
                }
            }
            NeoProfile.selectAdapter(mod);
            ForgeUpgrade.select(mod);
            EngineAdapters.select(mod,game.version);
            NeoBackport.select(mod,parent,game.version);
            if (mod.source!=null && !mod.source.equals(game.version) && !NeoProfile.worker(mod) && mod.backport==null)
                mod.require(Versions.compare(mod.source, game.version) < 0, "尚未支持向低版本移植");
            if (mod.bytecode > 44 + (NeoProfile.worker(mod) || NeoBackport.bytecode(mod)?25:game.java))
                mod.errors.add("字节码需要 Java " + (mod.bytecode - 44));
            for (String entry : mod.nestedNames) {
                byte[] bytes = IO.entry(jar, entry, IO.NESTED_LIMIT);
                if ((unpacked += bytes.length) > 512L << 20) throw new IOException("嵌套 JAR 总量超过限制");
                String hash = IO.hash(bytes);
                Path out = game.root.resolve("nested").resolve(hash + ".jar");
                if (!IO.valid(out, hash)) IO.write(out, bytes);
                int child = mods.size();
                scanJar(out, name + "!/" + entry, mod, depth + 1);
                JsonObject declaration = declarations.get(entry);
                if (declaration != null && declaration.has("identifier") && declaration.has("version")) {
                    Mod dep = mods.get(child);
                    JsonObject identity = declaration.getAsJsonObject("identifier");
                    JsonObject v = declaration.getAsJsonObject("version");
                    dep.coordinate = identity.get("group").getAsString() + ":" + identity.get("artifact").getAsString();
                    dep.artifactVersion = v.get("artifactVersion").getAsString();
                    dep.artifactRange = v.get("range").getAsString();
                }
            }
            if (mod.forwardedDescriptor != null) {
                long matches = mods.stream().filter(c -> mod.id.equals(c.parent) && c.kind == Mod.Kind.NEOFORGE
                        && mod.forwardedDescriptor.equals(c.descriptorHash)).count();
                mod.require(matches == 1, "库分发描述与内嵌模组不一致，匹配数量 " + matches);
            }
        } catch (IOException | RuntimeException e) {
            mod.errors.add("读取 " + name + " 出错 " + e);
        }
    }

    private static boolean hasExecutableFabric(JarFile jar) throws IOException {
        JsonObject obj = IO.object(jar, FABRIC);
        return (obj.has("entrypoints") && obj.getAsJsonObject("entrypoints").size() > 0)
            || (obj.has("mixins") && obj.getAsJsonArray("mixins").size() > 0);
    }

    private static String first(String value, String fallback) { return value == null ? fallback : value; }
    private static String str(JsonObject obj, String key, String fallback) {
        return obj.has(key) ? obj.get(key).getAsString() : fallback;
    }
    private static void unique(List<String> list, String value) { if (!list.contains(value)) list.add(value); }
    private boolean side(String side) {
        return "*".equals(side) || "both".equalsIgnoreCase(side) || (game.client ? "client" : "server").equalsIgnoreCase(side);
    }
    private static String alternatives(JsonElement el) {
        if (el.isJsonPrimitive()) return el.getAsString();
        List<String> all = new ArrayList<>();
        for (JsonElement part : el.getAsJsonArray()) all.add(part.getAsString());
        if (all.isEmpty()) throw new IllegalArgumentException("Empty dependency constraint");
        return String.join(" || ", all);
    }

    private void fabric(Mod m, JarFile jar, Attributes mf) throws IOException {
        m.kind = Mod.Kind.FABRIC;
        m.loader = "fabricloader";
        JsonObject obj = IO.object(jar, FABRIC);
        m.id = obj.get("id").getAsString();
        m.version = obj.get("version").getAsString();
        m.displayName = str(obj, "name", m.id);
        m.custom = obj.getAsJsonObject("custom");
        m.icon = obj.get("icon");
        m.sourceHint = mf.getValue("Fabric-Minecraft-Version");
        m.environment = str(obj, "environment", "*");
        if (!side(m.environment)) { m.skipped = true; return; }
        m.require(obj.has("schemaVersion") && obj.get("schemaVersion").getAsInt() == 1, "仅识别 Fabric schemaVersion 1");
        if (obj.has("provides"))
            for (JsonElement id : obj.getAsJsonArray("provides")) m.provided.put(id.getAsString(), m.version);
        String[][] keys = {{"depends","required"},{"breaks","incompatible"},{"conflicts","warning"},
                           {"suggests","optional"},{"recommends","recommended"}};
        for (String[] key : keys) if (obj.has(key[0])) {
            for (Map.Entry<String,JsonElement> dep : obj.getAsJsonObject(key[0]).entrySet())
                m.depends(dep.getKey(), alternatives(dep.getValue()), key[1], "NONE");
        }
        if (obj.has("entrypoints")) {
            JsonObject entries = obj.getAsJsonObject("entrypoints");
            for (String phase : entries.keySet()) {
                if ((!game.client && phase.equals("client")) || (game.client && phase.equals("server"))) continue;
                for (JsonElement el : entries.getAsJsonArray(phase)) {
                    if (el.isJsonPrimitive()) m.entrypoints.add(new Mod.Entry(phase, el.getAsString()));
                    else {
                        String adapter = str(el.getAsJsonObject(), "adapter", "default");
                        m.require(adapter.equals("default"), "缺少语言适配器 " + adapter);
                        m.entrypoints.add(new Mod.Entry(phase, el.getAsJsonObject().get("value").getAsString()));
                    }
                }
            }
        }
        if (obj.has("mixins")) for (JsonElement mixin : obj.getAsJsonArray("mixins")) {
            if (mixin.isJsonPrimitive()) unique(m.mixins, mixin.getAsString());
            else if (side(str(mixin.getAsJsonObject(), "environment", "*")))
                unique(m.mixins, mixin.getAsJsonObject().get("config").getAsString());
        }
        m.aw = str(obj, "accessWidener", null);
        if (obj.has("jars")) for (JsonElement nested : obj.getAsJsonArray("jars"))
            m.nestedNames.add(nested.getAsJsonObject().get("file").getAsString());
    }

    private void fml(Mod m, JarFile jar, Attributes mf, boolean neo) throws IOException {
        m.kind = neo ? Mod.Kind.NEOFORGE : Mod.Kind.FORGE;
        TomlParseResult toml = Toml.parse(IO.text(jar, neo ? NEO : FORGE));
        if (toml.hasErrors()) throw new IOException("TOML " + toml.errors());
        m.loader = first(toml.getString("modLoader"), "javafml");
        m.loaderRange = first(toml.getString("loaderVersion"), "*");
        m.lowCode = m.loader.equals("lowcodefml");
        m.require(m.lowCode || m.loader.equals("javafml") || (neo && m.loader.equals("kotlinforforge")),
            "未接入语言提供者 " + m.loader);
        TomlArray ids = Objects.requireNonNull(toml.getArray("mods"), "missing [[mods]]");
        for (int i = 0; i < ids.size(); i++) {
            TomlTable t = ids.getTable(i);
            String id = t.getString("modId");
            m.config.put(id, t);
            String ver = first(t.getString("version"), "1").replace("$" + "{file.jarVersion}",
                        first(mf.getValue("Implementation-Version"), "unversioned"));
            if (i == 0) { m.id = id; m.version = ver; m.displayName = t.getString("displayName"); }
            else m.provided.put(id, ver);
            TomlArray deps = toml.getArray(Arrays.asList("dependencies", id));
            if (deps == null && ids.size() == 1 && toml.getTable("dependencies") != null) {
                TomlTable tables = toml.getTable("dependencies");
                if (tables.keySet().size() == 1) {
                    String orphan = tables.keySet().iterator().next();
                    deps = tables.getArray(orphan);
                    m.notes.add("依赖表 " + orphan + " 与唯一声明 " + id + " 不同，按其完整约束保守检查");
                } else m.errors.add("找不到唯一匹配的依赖表 " + id);
            }
            if (deps == null) continue;
            for (int j = 0; j < deps.size(); j++) {
                TomlTable d = deps.getTable(j);
                if (!side(first(d.getString("side"), "BOTH"))) continue;
                String type = first(d.getString("type"), Boolean.FALSE.equals(d.getBoolean("mandatory")) ? "optional" : "required");
                m.depends(d.getString("modId"), first(d.getString("versionRange"), "*"),
                           type.toLowerCase(Locale.ROOT), first(d.getString("ordering"), "NONE"));
            }
        }
        TomlArray mixins = toml.getArray("mixins");
        if (mixins != null) for (int i = 0; i < mixins.size(); i++)
            unique(m.mixins, mixins.getTable(i).getString("config"));
        TomlArray ats = toml.getArray("accessTransformers");
        if (ats != null) for (int i = 0; i < ats.size(); i++)
            unique(m.accessTransformers, ats.getTable(i).getString("file"));
    }

    private void legacy(Mod m, JarFile jar) throws IOException {
        m.kind = Mod.Kind.LEGACY;
        m.loader = "fml";
        if (jar.getEntry("mcmod.info") == null) return;
        JsonElement element = JsonParser.parseString(IO.text(jar, "mcmod.info"));
        JsonArray list = element.isJsonArray() ? element.getAsJsonArray() : element.getAsJsonObject().getAsJsonArray("modList");
        if (list == null || list.size() == 0) return;
        JsonObject meta = list.get(0).getAsJsonObject();
        m.id = str(meta, "modid", null);
        m.version = str(meta, "version", null);
        m.sourceHint = str(meta, "mcversion", null);
    }

    private void profile(JarFile jar, Mod m) throws IOException {
        long total = 0;
        Set<String> seen = new HashSet<>();
        for (Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements();) {
            JarEntry e = entries.nextElement();
            if (e.isDirectory()) continue;
            String n = e.getName();
            if (!seen.add(n)) throw new IOException("Duplicate entry " + n);
            if (n.startsWith("data/")) m.data++;
            if (n.endsWith(".nbt") && (n.contains("/structure/") || n.contains("/structures/")))
                m.templates=true;
            if (n.startsWith("assets/")) m.assets++;
            if (n.endsWith(".json") && RECIPE.matcher(n).matches()) m.recipes++;
            if (!n.endsWith(".class") || n.startsWith("META-INF/") || n.equals("module-info.class")) continue;
            if (e.getSize()<0 || (total += e.getSize()) > 512L << 20) throw new IOException("Class data limit");
            String binary = n.substring(0, n.length() - 6).replace('/', '.');
            if (binary.startsWith("io.layerport.") || binary.startsWith("java."))
                throw new IOException("Reserved class " + binary);
            m.classes.add(binary);
            m.classCount++;
            byte[] cls = IO.sized(jar.getInputStream(e),e.getSize(),IO.CLASS_LIMIT);
            if (cls.length < 8) throw new IOException("Class file truncated " + n);
            m.bytecode = Math.max(m.bytecode, ((cls[6] & 255) << 8) | (cls[7] & 255));
            if (m.kind == Mod.Kind.LEGACY || m.isFml()) FmlMetadata.visit(m, binary, cls, game.client);
        }
    }
}
