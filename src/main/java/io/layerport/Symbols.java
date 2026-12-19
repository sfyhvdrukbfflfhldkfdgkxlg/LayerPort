package io.layerport;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.format.MappingFormat;
import net.fabricmc.mappingio.tree.*;
import net.fabricmc.mappingio.tree.MappingTreeView.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;

/**
 * Joins per-release names via vanilla descriptors. All non-distributable tables are read from
 * original downloads on the end user's machine. No offsets are guessed from similar-looking code.
 */
final class Symbols extends Remapper {
    static final class Pool {
        final Game game;
        final Map<String,MemoryMappingTree> official = new HashMap<>();
        final Map<String,Symbols> names = new HashMap<>();
        final ClassLoader namedLookup;
        Pool(Game game) { this(game,null); }
        Pool(Game game,ClassLoader namedLookup) { this.game=game; this.namedLookup=namedLookup; }

        MemoryMappingTree vanilla(String v) throws IOException {
            if (Game.named26(v)) return null;
            MemoryMappingTree table = official.get(v);
            if (table != null) return table;
            // 1.21.0 supplies source-only mappings.
            Path file="1.21".equals(v) ? IO.download(game.root.resolve("game/1.21/client_mappings.txt"),
                    "127485d79248d4ae2955a7d061c3626d38853ecb054c4d008707732264b0aac1",
                    "https://piston-data.mojang.com/v1/objects/0530a206839eb1e9b35ec86acbbe394b07a2d9fb/client.txt",9597156L) :
                    new Game(v,game.root,false).file("client_mappings.txt");
            long start = System.nanoTime();
            table = new MemoryMappingTree(true);
            MappingReader.read(file, MappingFormat.PROGUARD_FILE, table);
            official.put(v, table);
            Main.log("symbols %s named %d classes in %d ms", v, table.getClasses().size(), Main.ms(start));
            return table;
        }

        Symbols forMod(Mod m) throws IOException {
            String key = m.kind + "/" + m.source;
            if (names.containsKey(key)) return names.get(key);
            Symbols out = new Symbols(this, m);
            names.put(key, out);
            return out;
        }
    }

    private static final class Alias {
        final String rawOwner, rawName, rawDesc;
        Alias(MemberMappingView member) {
            rawOwner = member.getOwner().getSrcName();
            rawName = member.getSrcName();
            rawDesc = member.getSrcDesc();
        }
    }

    final Game game;
    final String source;
    final boolean fabric, srg, rawClass, same;
    private final boolean direct;
    private final Map<String,String> aliases = new HashMap<>();
    private final Map<String,Alias> members = new HashMap<>();
    private final Map<String,List<Alias>> ambiguous = new HashMap<>();
    private final Map<String,String> mapped = new HashMap<>();
    private final Map<String,List<String>> parentCache = new HashMap<>();
    private final Map<String,List<String>> sourceParents = new HashMap<>();
    private final MemoryMappingTree from, to;
    private final ClassLoader loader;
    private static final String BLOCKS = "net/minecraft/world/level/block/";
    private static final String CHUNK = "net/minecraft/world/level/chunk/";
    private static final Map<String,String> UPDATED = new HashMap<>();
    static {
        UPDATED.put(BLOCKS + "FarmBlock", BLOCKS + "FarmlandBlock");
        UPDATED.put(BLOCKS + "RedStoneWireBlock", BLOCKS + "RedstoneWireBlock");
        UPDATED.put(BLOCKS + "SoundType", "net/minecraft/resources/ResourceKey");
        UPDATED.put("net/minecraft/resources/ResourceLocation", "net/minecraft/resources/Identifier");
        UPDATED.put("net/minecraft/commands/SharedSuggestionProvider","net/minecraft/commands/suggestions/SuggestionContext");
    }

    private Symbols(Pool pool, Mod mod) throws IOException {
        super(Opcodes.ASM9);
        game = pool.game;
        source = mod.source;
        loader = pool.namedLookup!=null ? pool.namedLookup : RuntimeHost.instance.loader;
        same = source.equals(game.version);
        fabric = mod.kind == Mod.Kind.FABRIC && !Game.named26(source);
        srg = mod.kind == Mod.Kind.FORGE;
        rawClass = fabric || (srg && source.equals("1.16.5"));
        // The API image and a stock server have the same version but different namespaces.
        direct = same && game.api == null && pool.namedLookup==null;
        from = direct && rawClass ? null : pool.vanilla(source);
        to = game.api != null || pool.namedLookup!=null || (direct && rawClass) ? null : pool.vanilla(game.version);
        if (!fabric && !srg) return;
        Game origin = new Game(source, game.root, false);
        Path path = origin.file(fabric ? "intermediary.jar" : "mcp.zip");
        long start = System.nanoTime();
        MemoryMappingTree aux = new MemoryMappingTree();
        String entry = fabric ? "mappings/mappings.tiny" : "config/joined.tsrg";
        MappingFormat format = fabric ? MappingFormat.TINY_2_FILE :
            source.equals("1.16.5") ? MappingFormat.TSRG_FILE : MappingFormat.TSRG_2_FILE;
        try (ZipFile jar = new ZipFile(path.toFile());
             Reader reader = new BufferedReader(new InputStreamReader(jar.getInputStream(jar.getEntry(entry)), StandardCharsets.UTF_8))) {
            MappingReader.read(reader, format, aux);
        }
        for (ClassMappingView c : aux.getClasses()) {
            String name = c.getDstName(0);
            if (rawClass && name != null) aliases.put(name, c.getSrcName());
            for (MethodMappingView method : c.getMethods()) record(method);
            for (FieldMappingView field : c.getFields()) record(field);
        }
        Main.log("symbols %s %s %d members in %d ms", source, fabric ? "intermediary" : "SRG",
                 members.size(), Main.ms(start));
    }

    private void record(MemberMappingView member) {
        String name = member.getDstName(0);
        if (name == null || name.startsWith("<")) return;
        // Joined tables contain ordinary JDK interface overrides (e.g. Predicate.test).
        // Only generated member ids are global. Renaming a SAM call site breaks the lambda.
        if (!(fabric ? name.startsWith("method_") || name.startsWith("field_") || name.startsWith("comp_")
                      : name.startsWith("m_") || name.startsWith("f_") || name.startsWith("func_") || name.startsWith("field_"))) return;
        // Intermediary uses the same comp_N for a record field and its accessor.
        // The JVM and obfuscator can give those members different names.
        if (member instanceof FieldMappingView) name = ":" + name;
        Alias next = new Alias(member);
        Alias prev = members.putIfAbsent(name, next);
        if (prev != null && (!prev.rawName.equals(next.rawName) || !Objects.equals(prev.rawDesc,next.rawDesc))) {
            List<Alias> list = ambiguous.computeIfAbsent(name, k -> new ArrayList<>(Collections.singletonList(prev)));
            list.add(next);
        }
    }

    private static String className(MappingTreeView v, String name, int direction) {
        if (v == null) return name;
        ClassMappingView c = v.getClass(name, direction == 0 ? -1 : 0);
        if (c == null) return name;
        String out = c.getName(direction);
        return out == null ? name : out;
    }

    private String toNamed(String original) {
        if (!rawClass) return original;
        String obf = aliases.get(original);
        return obf == null ? original : className(from, obf, -1);
    }

    private String update(String original) {
        if (!same && (game.version.equals("1.21.1") || game.named26()) &&
                (original.equals(CHUNK + "ChunkStatus") || original.startsWith(CHUNK + "ChunkStatus$")))
            return CHUNK + "status/" + original.substring(CHUNK.length());
        if (!game.named26() || same) return original;
        return modernClass(original,game.version);
    }

    static String modernClass(String name,String version) {
        if ("26.1.2".equals(version)) {
            String owner=name.indexOf('$')<0 ? name : name.substring(0,name.indexOf('$'));
            if (owner.equals(BLOCKS+"RedStoneWireBlock") || owner.equals(BLOCKS+"SoundType")
                    || owner.equals("net/minecraft/commands/SharedSuggestionProvider")) return name;
        }
        return modernClass(name);
    }

    static String modernClass(String original) {
        String renamed = UPDATED.get(original);
        if (renamed != null) return renamed;
        int idx = original.indexOf('$');
        if (idx > 0) {
            String parent = UPDATED.get(original.substring(0, idx));
            if (parent != null) return parent + original.substring(idx);
        }
        return original;
    }

    @Override public String map(String name) {
        if (direct && rawClass) return aliases.getOrDefault(name, name);
        return className(to, update(toNamed(name)), 0);
    }

    String reverseClass(String runtime) {
        if (!same) throw new IllegalArgumentException("跨版本名称反查必须选择目标的映射表");
        String raw = direct ? runtime : className(from,runtime,0);
        for (Map.Entry<String,String> alias : aliases.entrySet())
            if (raw.equals(alias.getValue())) return alias.getKey();
        return runtime;
    }

    private Alias alias(String name, String owner, String desc) {
        Alias fallback = members.get(name);
        if (fallback == null || !ambiguous.containsKey(name)) return fallback;
        String sourceOwner = rawClass ? aliases.get(owner) : className(from, owner, 0);
        for (Alias item : ambiguous.get(name)) if (item.rawOwner.equals(sourceOwner)) return item;
        if (desc != null && desc.startsWith("(")) {
            String raw = new Remapper(Opcodes.ASM9) {
                @Override public String map(String n) {
                    return rawClass ? aliases.getOrDefault(n, n) : className(from,n,0);
                }
            }.mapMethodDesc(desc);
            for (Alias item : ambiguous.get(name)) if (raw.equals(item.rawDesc)) return item;
        }
        return fallback;
    }

    private static MemberMappingView lookup(ClassMappingView c, String name, String desc, boolean field, int ns) {
        if (c == null) return null;
        if (field) return c.getField(name, null, ns);
        if (desc != null && desc.startsWith("(")) return c.getMethod(name, desc, ns);
        MemberMappingView unique = null;
        for (MethodMappingView method : c.getMethods()) {
            if (!name.equals(method.getName(ns))) continue;
            if (unique != null && !Objects.equals(unique.getName(ns == 0 ? -1 : 0), method.getName(ns == 0 ? -1 : 0)))
                return null;
            unique = method;
        }
        return unique;
    }

    private List<String> parents(String runtimeName) {
        if (parentCache.containsKey(runtimeName)) return parentCache.get(runtimeName);
        List<String> result = new ArrayList<>();
        try (InputStream stream = loader.getResourceAsStream(runtimeName + ".class")) {
            if (stream != null) {
                ClassReader reader = new ClassReader(stream);
                if (reader.getSuperName() != null) result.add(reader.getSuperName());
                Collections.addAll(result, reader.getInterfaces());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        parentCache.put(runtimeName, result);
        return result;
    }

    String hostClass(String named) {
        return className(to,named,0);
    }

    String hostDescriptor(String descriptor) {
        return new Remapper(Opcodes.ASM9) {
            @Override public String map(String n) { return hostClass(n); }
        }.mapMethodDesc(descriptor);
    }

    String targetMember(String runtimeOwner, String name, String namedDesc, boolean field) {
        if (to == null) return name;
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(runtimeOwner);
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            if (!visited.add(current) || current.startsWith("java/")) continue;
            ClassMappingView c = to.getClass(current, 0);
            MemberMappingView member = lookup(c, name, namedDesc, field, -1);
            if (member != null) return member.getDstName(0);
            if (c != null || current.startsWith("net/minecraft/")) pending.addAll(parents(current));
        }
        return name;
    }

    private String member(String owner, String name, String desc, boolean field) {
        if (name.startsWith("<") || name.isEmpty()) return name;
        if (owner == null) owner = "";
        Alias a = alias(field ? ":" + name : name, owner, desc);
        if (a == null && !owner.startsWith("net/minecraft/") && !owner.startsWith("com/mojang/")) {
            if (to == null || !sourceParents.containsKey(owner)) return name;
            // javac can emit an invokevirtual/GETFIELD whose owner is the mod's own
            // subclass. The defining game member still belongs to the source namespace.
            ArrayDeque<String> pending = new ArrayDeque<>(sourceParents.get(owner));
            Set<String> seen = new HashSet<>();
            seen.add(owner);
            while (!pending.isEmpty()) {
                String parent = pending.removeFirst();
                if (!seen.add(parent)) continue;
                if (parent.startsWith("net/minecraft/") || parent.startsWith("com/mojang/")) {
                    String inherited = targetMember(map(parent), name, desc, field);
                    if (!inherited.equals(name)) return inherited;
                } else if (sourceParents.containsKey(parent)) pending.addAll(sourceParents.get(parent));
            }
            return name;
        }
        if (direct && a != null) return a.rawName;
        if (direct && rawClass) return name;
        String key = owner + "." + name + (field ? ":" : "") + desc;
        String hit = mapped.get(key);
        if (hit != null) return hit;
        String namedOwner = toNamed(owner);
        String named = name;
        String namedDesc = desc;
        if (a != null) {
            ClassMappingView orig = from.getClass(a.rawOwner, 0);
            MemberMappingView mem = lookup(orig, a.rawName, a.rawDesc, field, 0);
            if (mem == null) return name;
            named = mem.getSrcName();
            namedDesc = mem.getSrcDesc();
            namedOwner = orig.getSrcName();
        }
        if (game.version.equals("26.4") && !same && namedOwner.equals(BLOCKS + "FarmBlock")
                && named.equals("turnToDirt")) named = "turnToBaseBlock";
        if ((game.version.equals("1.21.1") || game.named26()) && !same &&
                namedOwner.equals(BLOCKS + "state/BlockBehaviour$Properties") && named.equals("copy"))
            named = "ofFullCopy";
        if (!same && !field && !rawClass && desc != null && desc.startsWith("(") &&
                owner.startsWith("net/minecraft/")) {
            // A covariant override and its generated bridge can share the same SRG id.
            // The invoke descriptor, not the first entry in the joined table, selects it.
            namedOwner = owner;
            namedDesc = desc;
        }
        if (game.version.equals("1.21.1") && !same && named.equals("neighborChanged") &&
                (namedOwner.equals(BLOCKS+"state/BlockBehaviour$BlockStateBase") ||
                 namedOwner.equals(BLOCKS+"state/BlockState"))) named = "handleNeighborChanged";
        if (!field && !same && namedDesc != null && namedDesc.contains(CHUNK + "ChunkStatus")) {
            namedDesc = new Remapper(Opcodes.ASM9) {
                @Override public String map(String n) { return update(n); }
            }.mapMethodDesc(namedDesc);
        }
        String result = targetMember(className(to, update(namedOwner), 0), named, namedDesc, field);
        mapped.put(key, result);
        return result;
    }

    @Override public String mapFieldName(String owner, String name, String desc) {
        return member(owner, name, desc, true);
    }

    void hierarchy(ClassReader reader) {
        if (to == null) return;
        String base = reader.getSuperName();
        List<String> parents = new ArrayList<>();
        if (base != null && !base.startsWith("java/")) parents.add(base);
        for (String face : reader.getInterfaces()) if (!face.startsWith("java/")) parents.add(face);
        if (!parents.isEmpty()) sourceParents.put(reader.getClassName(), parents);
    }
    @Override public String mapMethodName(String owner, String name, String desc) {
        String out = member(owner, name, desc, false);
        if (loader instanceof GameLoader && !((GameLoader)loader).widened.isEmpty() && owner != null &&
                owner.startsWith("net/minecraft/")) {
            String descriptor = desc == null ? null : mapMethodDesc(desc);
            if (desc == null) {
                Alias item = alias(name, owner, null);
                if (item != null && same && item.rawDesc != null)
                    descriptor = direct ? item.rawDesc : from.mapDesc(item.rawDesc,0,-1);
            }
            if (descriptor != null) return ((GameLoader)loader).widenedMethod(map(owner), out, descriptor);
        }
        return out;
    }

    /** Mixin method, field and @At target descriptors, including owner-less selector strings. */
    String selector(String value, String defaultOwner) {
        String out=MendingRules.selector(this,sourceSelector(value,defaultOwner));
        return !same && game.named26() ? ValueRules.selector(out) : out;
    }

    private String sourceSelector(String value, String defaultOwner) {
        if (value.isEmpty() || value.startsWith("@")) return value;
        String owner = defaultOwner;
        String rest = value, prefix = "";
        if (value.startsWith("L") && value.indexOf(';') > 0 &&
                (value.indexOf('(') < 0 || value.indexOf(';') < value.indexOf('('))) {
            int end = value.indexOf(';');
            owner = value.substring(1, end);
            prefix = "L" + map(owner) + ";";
            rest = value.substring(end+1);
        } else {
            int cut = value.indexOf('(');
            if (cut < 0) cut = value.indexOf(':');
            int dot = value.lastIndexOf('.', cut < 0 ? value.length() : cut);
            if (dot > 0 && cut > dot) {
                owner = value.substring(0, dot).replace('.', '/');
                prefix = "L" + map(owner) + ";";
                rest = value.substring(dot+1);
            }
        }
        if (rest.startsWith("(")) return prefix + mapMethodDesc(rest);
        int colon = rest.indexOf(':'), paren = rest.indexOf('(');
        if (paren > 0) {
            String descriptor = rest.substring(paren);
            return prefix + mapMethodName(owner, rest.substring(0,paren), descriptor) + mapMethodDesc(descriptor);
        }
        if (colon > 0) {
            String descriptor = rest.substring(colon+1);
            return prefix + mapFieldName(owner, rest.substring(0,colon), descriptor) + ":" + mapDesc(descriptor);
        }
        if (rest.contains("/")) return map(rest);
        if (rest.isEmpty()) return prefix;
        Alias a = alias(rest, owner, null);
        String out = mapMethodName(owner, rest, null);
        // A unique intermediary name can turn into an overloaded single letter. Retain
        // the descriptor even when the author did not need one in the source namespace.
        if (a != null && a.rawDesc != null && a.rawDesc.startsWith("(")) {
            if (direct) return prefix + out + a.rawDesc;
            String named = from.mapDesc(a.rawDesc, 0, -1);
            String remapped = new Remapper(Opcodes.ASM9) {
                @Override public String map(String n) { return className(to, update(n), 0); }
            }.mapMethodDesc(named);
            return prefix + out + remapped;
        }
        if (to != null && !rest.startsWith("<") && !owner.isEmpty()) {
            MemberMappingView unique = null;
            ClassMappingView candidate = to.getClass(map(owner), 0);
            if (candidate != null) {
                for (MethodMappingView method : candidate.getMethods()) {
                    if (!method.getSrcName().equals(rest)) continue;
                    if (unique != null) return prefix + out;
                    unique = method;
                }
                if (unique != null) return prefix + out + unique.getDstDesc(0);
            }
        }
        return prefix + out;
    }
}
