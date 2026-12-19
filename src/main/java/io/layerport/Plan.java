package io.layerport;

import java.io.*;
import java.util.*;
import java.nio.file.*;

/** Resolve identity, ordering and side constraints before mutating class loading state. */
final class Plan {
    final String target, side;
    final List<Mod> archives;
    final List<String> errors = new ArrayList<>();
    final List<String> order = new ArrayList<>();
    final transient List<Mod> active = new ArrayList<>();
    final transient Map<String,Mod> byId = new TreeMap<>();
    final transient Map<Mod,Set<Mod>> edges = new LinkedHashMap<>();
    final transient Game game;
    String digest;
    long discoveryMs;
    String status;

    Plan(Game game, List<Mod> archives) {
        target = game.version;
        side = game.client ? "client" : "server";
        this.archives = archives;
        this.game = game;
        new NestedResolver().resolve(archives, errors);
        for (Mod m : archives) {
            if (m.skipped || m.id == null || m.kind == null) continue;
            Mod existing = byId.get(m.id);
            if (existing != null && (m.parent != null || existing.parent != null) && sameContent(existing, m)) {
                m.skipped = true;
                m.notes.add("相同内嵌 JAR 已由 " + existing.file + " 提供");
                continue;
            }
            put(m.id, m);
            for (String alias : m.provided.keySet()) put(alias, m);
            edges.put(m, new LinkedHashSet<>());
        }
        for (Mod m : edges.keySet()) {
            try {
                if (m.forwardedDescriptor != null)
                    m.require(edges.keySet().stream().anyMatch(c -> c.kind == Mod.Kind.NEOFORGE
                            && m.forwardedDescriptor.equals(c.descriptorHash)), "分发包的同一模组描述在依赖解算后缺失");
                for (Mod.Dependency dep : m.dependencies) check(m, dep);
                if (m.isFml() && m.source != null) {
                    String baseline = fml(m.source, m.kind == Mod.Kind.NEOFORGE);
                    if (baseline == null) m.errors.add("该源版本未收录 " + m.kind + " 的 API 基线 " + m.source);
                    else {
                        String lang = m.kind == Mod.Kind.NEOFORGE ? (m.source.equals("26.4") ? "13.0.0" :
                                m.source.equals("26.1.2") ? "11.0.15" :
                                m.source.equals("1.21") ? "4.0.23" : "4.0.45") : baseline;
                        if ("kotlinforforge".equals(m.loader)) {
                            Mod language = byId.get("kotlinforforge");
                            if (language == null || !"1.21.1".equals(target) || !target.equals(m.source) ||
                                archives.stream().noneMatch(a -> !a.skipped && "thedarkcolour.kotlinforforge.neoforge.KotlinLanguageLoader".equals(a.languageProvider)
                                        && Objects.equals(a.version,language.version))) {
                                m.errors.add("缺少匹配的 1.21.1 Kotlin for Forge NeoForge 语言模块");
                                continue;
                            }
                            lang = language.version;
                            if (m != language) edges.get(language).add(m);
                        }
                        m.require(Versions.accepts(lang, m.loaderRange), "FML 语言版本约束 " + m.loaderRange + " 不匹配 " + lang);
                    }
                }
            } catch (IllegalArgumentException ex) { m.errors.add("依赖解析失败 " + ex.getMessage()); }
        }
        Map<Mod,Integer> incoming = new LinkedHashMap<>();
        for (Mod m : edges.keySet()) incoming.put(m, 0);
        for (Set<Mod> to : edges.values()) for (Mod dest : to) incoming.put(dest, incoming.get(dest) + 1);
        PriorityQueue<Mod> queue = new PriorityQueue<>(Comparator.comparing(Mod::key));
        incoming.forEach((m, n) -> { if (n == 0) queue.add(m); });
        while (!queue.isEmpty()) {
            Mod m = queue.remove();
            active.add(m);
            order.add(m.id);
            for (Mod child : edges.get(m)) if (incoming.merge(child, -1, Integer::sum) == 0) queue.add(child);
        }
        if (active.size() != edges.size()) {
            List<String> stuck = new ArrayList<>();
            incoming.forEach((m,n) -> { if (n > 0) stuck.add(m.key()); });
            errors.add("依赖排序存在环路 " + stuck);
        }
        StringBuilder key = new StringBuilder();
        for (Mod m : active) key.append(m.id).append('=').append(m.sha256).append('@').append(m.source).append('\n');
        digest = IO.hash(key.toString());
    }

    private void put(String key, Mod mod) {
        Mod prev = byId.putIfAbsent(key, mod);
        if (prev != null && prev != mod) errors.add("重复模组 ID " + key + " 属于 " + prev.file + " 和 " + mod.file);
    }

    // Loom emits this set in different traversal orders even for the same release.
    // Compare the set only for unsigned nested Fabric jars. Keep all other bytes,
    // including line endings, named sections, classes and resources, significant.
    private static String loomManifest(java.util.jar.JarFile jar, byte[] bytes) {
        if (bytes.length > 65536 || jar.stream().anyMatch(e -> {
            String path = e.getName().toUpperCase(Locale.ROOT);
            return path.startsWith("META-INF/") && (path.endsWith(".SF") || path.endsWith(".RSA")
                    || path.endsWith(".DSA") || path.endsWith(".EC") || path.startsWith("META-INF/SIG-"));
        })) return null;
        String raw = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
        String field = "\r\nFabric-Loom-Client-Only-Entries: ";
        int pos = raw.indexOf(field);
        int section = raw.indexOf("\r\n\r\n");
        if (pos < 0 || pos >= section || raw.toLowerCase(Locale.ROOT).lastIndexOf(
                "\r\nfabric-loom-client-only-entries:") != pos) return null;
        int start = pos + field.length(), end = raw.indexOf("\r\n", start);
        while (end >= 0 && raw.startsWith("\r\n ", end)) end = raw.indexOf("\r\n", end + 3);
        if (end < 0 || end > section) return null;
        SortedSet<String> paths = new TreeSet<>();
        for (String path : raw.substring(start,end).replace("\r\n ","").split(";",-1)) {
            if (path.isEmpty() || !paths.add(path) || jar.getEntry(path) == null || jar.getEntry(path).isDirectory())
                return null;
        }
        return raw.substring(0,start) + String.join(";",paths) + raw.substring(end);
    }

    // Nested jars can also be recompressed without changing any uncompressed files.
    private static boolean sameContent(Mod a, Mod b) {
        if (a.sha256.equals(b.sha256)) return true;
        if (!Objects.equals(a.version,b.version) || a.kind != b.kind) return false;
        try (java.util.jar.JarFile x = new java.util.jar.JarFile(a.path.toFile());
             java.util.jar.JarFile y = new java.util.jar.JarFile(b.path.toFile())) {
            if (x.stream().filter(e -> !e.isDirectory()).count() != y.stream().filter(e -> !e.isDirectory()).count())
                return false;
            long total = 0;
            for (Enumeration<java.util.jar.JarEntry> entries = x.entries(); entries.hasMoreElements();) {
                java.util.jar.JarEntry file = entries.nextElement();
                if (file.isDirectory()) continue;
                String name = file.getName();
                if (y.getEntry(name) == null || file.getSize() != y.getEntry(name).getSize() ||
                    (total += file.getSize()) > IO.NESTED_LIMIT) return false;
                byte[] left = IO.entry(x,name,IO.NESTED_LIMIT), right = IO.entry(y,name,IO.NESTED_LIMIT);
                if (Arrays.equals(left,right)) continue;
                if (a.kind != Mod.Kind.FABRIC || a.parent == null || b.parent == null ||
                        !Objects.equals(a.source,b.source) || !name.equals("META-INF/MANIFEST.MF")) return false;
                String normalized = loomManifest(x,left);
                if (normalized == null || !normalized.equals(loomManifest(y,right))) return false;
            }
            return true;
        } catch (IOException e) {
            b.errors.add("无法比对内嵌 JAR " + e);
            return false;
        }
    }

    static String fml(String v, boolean neo) {
        if (v == null) return null;
        if (neo) return v.equals("1.21.1") ? "21.1.268" : v.equals("26.4") ? "26.4.0.33-beta" :
                v.equals("26.1.2") ? "26.1.2.128" : v.equals("1.21") ? "21.0.166" : null;
        switch (v) {
            case "1.20.1": return "47.4.29";
            case "1.19.2": return "43.5.2";
            case "1.18.2": return "40.3.12";
            case "1.16.5": return "36.2.42";
            case "1.12.2": return "14.23.5.2864";
            case "1.7.10": return "10.13.4.1614";
            default: return null;
        }
    }

    private void check(Mod m, Mod.Dependency dep) {
        if (dep.id == null) throw new IllegalArgumentException("依赖 ID 为空");
        Mod provider = byId.get(dep.id);
        String version;
        switch (dep.id) {
        case "minecraft": version = m.source; break;
        case "java": version = Integer.toString(game.java); break;
        case "fabricloader": version = "0.20.1"; break;
        case "forge": case "fml": version = fml(m.source, false); break;
        case "neoforge": version = fml(m.source, true); break;
        default: version = provider == null ? null : provider.provided.getOrDefault(dep.id, provider.version);
        }
        boolean matches = version != null && Versions.accepts(version, dep.range);
        if (version != null && !matches) {
            String alias = NeoProfile.alias(m, target, dep.id, dep.range);
            if (alias != null) {
                matches = true;
                m.notes.add("FML 4.0.45 VersionSupportMatrix 允许 " + dep.id + " " + dep.range
                        + " 匹配 " + alias + "，当前版本 " + version);
            }
        }
        String message = dep.id + " " + dep.range + "，" + (version == null ? "未找到" : "解析到 " + version);
        switch (dep.type) {
        case "required": if (!matches) m.errors.add("必需依赖 " + message); break;
        case "incompatible": if (matches) m.errors.add("不兼容依赖 " + message); break;
        case "warning": if (matches) m.notes.add("冲突警告 " + message); break;
        case "recommended": if (!matches) m.notes.add("建议依赖 " + message); break;
        case "optional": if (version != null && !matches && m.isFml()) m.errors.add("可选依赖版本冲突 " + message); break;
        case "discouraged": if (matches) m.notes.add("不建议共存 " + message); break;
        default: m.errors.add("未知依赖类型 " + dep.type);
        }
        if (provider == null || provider == m || !matches) return;
        if ("BEFORE".equalsIgnoreCase(dep.order)) edges.get(m).add(provider);
        if ("AFTER".equalsIgnoreCase(dep.order) || ("required".equals(dep.type) && !m.isFml()))
            edges.get(provider).add(m);
    }

    boolean blocked() { return !errors.isEmpty() || archives.stream().anyMatch(m -> !m.errors.isEmpty()); }

    void report(Options opt, String stage) throws IOException {
        status = blocked() ? "blocked" : stage;
        Path out = opt.path("report", opt.dir.resolve(".layerport/report.json"));
        if (!out.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
            throw new IOException("诊断输出须为 .json");
        IO.write(out, IO.JSON.toJson(this) + "\n");
        Main.log("%s %s/%s archives=%d active=%d scan=%d ms report=%s", status, target, side, archives.size(),
                 active.size(), discoveryMs, out);
        for (Mod m : archives) {
            Main.log("  %s %s %s %s %s %s", m.key(), m.version, m.kind, m.source,
                    m.skipped ? "[inactive]" : m.mechanisms, m.file);
            for (String issue : m.errors) Main.log("  ! %s %s", m.key(), issue);
            if (!m.linkRisks.isEmpty()) {
                Main.log("  ? %s 有 %d 项需运行时核实的游戏符号（包括条件调用和动态注入）", m.key(), m.linkRisks.size());
                for (String risk : m.linkRisks.subList(0, Math.min(5, m.linkRisks.size())))
                    Main.log("  ? %s %s", m.key(), risk);
            }
        }
        for (String e : errors) Main.log("  ! %s", e);
        if (blocked() && !(stage.equals("metadata-resolved") && opt.command.equals("check")))
            throw new IllegalStateException("加载已阻止，详见 " + out);
    }

    static Plan scan(Options opt, Game game) throws IOException {
        long start = System.nanoTime();
        Plan plan = new Plan(game, new Discovery(game).scan(opt));
        plan.discoveryMs = Main.ms(start);
        plan.report(opt, "metadata-resolved");
        return plan;
    }
}
