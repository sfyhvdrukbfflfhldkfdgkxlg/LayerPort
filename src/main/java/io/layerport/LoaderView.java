package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** Object model backed by the resolved plan. No fake game versions or synthetic foreign mod containers. */
public interface LoaderView {
    enum Env { CLIENT, SERVER }
    enum ValueType { OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL }
    interface ValueArray extends Iterable<Value> {
        int size();
        Value get(int index);
    }
    interface ValueObject extends Iterable<Map.Entry<String,Value>> {
        int size();
        Value get(String key);
        boolean containsKey(String key);
    }
    interface Value {
        ValueType getType();
        boolean getAsBoolean();
        String getAsString();
        Number getAsNumber();
        ValueObject getAsObject();
        ValueArray getAsArray();
    }
    interface Version extends Comparable<Version> {
        int compareTo(Version other);
        String getFriendlyString();
        int getVersionComponent(int index);
        int getVersionComponentCount();
        static Version parse(String version) { return new V(version); }
    }
    interface Metadata {
        String getType();
        String getId();
        String getName();
        Version getVersion();
        Collection<Dependency> getDependencies();
        boolean containsCustomValue(String key);
        Value getCustomValue(String key);
        Optional<String> getIconPath(int size);
    }
    interface Dependency {
        enum Kind {
            DEPENDS(true,false), RECOMMENDS(true,true), SUGGESTS(true,true),
            CONFLICTS(false,true), BREAKS(false,false);
            private final boolean positive,soft;
            Kind(boolean positive,boolean soft) { this.positive=positive; this.soft=soft; }
            public boolean isPositive() { return positive; }
            public boolean isSoft() { return soft; }
            public String getKey() { return name().toLowerCase(Locale.ROOT); }
            public static Kind parse(String key) {
                for (Kind k:values()) if (k.getKey().equals(key)) return k;
                return null;
            }
        }
        Kind getKind();
        String getModId();
        boolean matches(Version version);
        Collection<Test> getVersionRequirements();
    }

    final class Requirement implements Dependency {
        private final String id,range;
        private final Kind kind;
        Requirement(Mod.Dependency edge) {
            id=edge.id;
            range=edge.range;
            switch (edge.type) {
                case "required": kind=Kind.DEPENDS; break;
                case "recommended": kind=Kind.RECOMMENDS; break;
                case "optional": kind=Kind.SUGGESTS; break;
                case "discouraged": case "warning": kind=Kind.CONFLICTS; break;
                case "incompatible": kind=Kind.BREAKS; break;
                default: throw new IllegalArgumentException("Unrepresentable dependency "+edge.type);
            }
        }
        public Kind getKind() { return kind; }
        public String getModId() { return id; }
        public boolean matches(Version version) { return Versions.accepts(version.getFriendlyString(),range); }
        public Collection<Test> getVersionRequirements() {
            List<Test> alternatives=new ArrayList<>();
            for (String part:range.split("\\s*\\|\\|\\s*")) alternatives.add(Test.parse(part));
            return Collections.unmodifiableList(alternatives);
        }
    }
    interface Container {
        Metadata getMetadata();
        Collection<Container> getContainedMods();
        Optional<Container> getContainingMod();
        List<Path> getRootPaths();
        default Optional<Path> findPath(String resource) {
            if (resource.indexOf('\\') >= 0 || Arrays.asList(resource.split("/")).contains(".."))
                throw new IllegalArgumentException("Invalid mod resource " + resource);
            for (Path root : getRootPaths()) {
                Path path = root.resolve(resource).normalize();
                if (path.startsWith(root) && Files.exists(path)) return Optional.of(path);
            }
            return Optional.empty();
        }
    }
    interface Entry<T> {
        Container getProvider();
        T getEntrypoint();
        String getDefinition();
    }
    interface Test extends Predicate<Version> {
        static Test parse(String rule) { return actual -> Versions.accepts(actual.getFriendlyString(), rule); }
    }
    final class PredicateParser {
        public static Test parse(String rule) { return Test.parse(rule); }
    }
    class VersionError extends IllegalArgumentException {
        public VersionError(String message) { super(message); }
    }
    interface Resolver {
        String getCurrentRuntimeNamespace();
        String mapClassName(String namespace, String name);
        String unmapClassName(String namespace, String name);
        String mapMethodName(String namespace, String owner, String name, String descriptor);
        String mapFieldName(String namespace, String owner, String name, String descriptor);
    }

    static LoaderView getInstance() { return RuntimeHost.instance.view; }
    boolean isModLoaded(String id);
    Path getConfigDir();
    Path getGameDir();
    Env getEnvironmentType();
    boolean isDevelopmentEnvironment();
    Collection<Container> getAllMods();
    Optional<Container> getModContainer(String id);
    <T> List<Entry<T>> getEntrypointContainers(String phase, Class<T> type);
    default <T> List<T> getEntrypoints(String phase, Class<T> type) {
        List<T> values = new ArrayList<>();
        for (Entry<T> e : getEntrypointContainers(phase,type)) values.add(e.getEntrypoint());
        return Collections.unmodifiableList(values);
    }
    String[] getLaunchArguments(boolean sanitize);
    Resolver getMappingResolver();

    final class V implements Version {
        final String s;
        private final String[] digits;
        V(String value) { s = value; digits = value.split("[+-]",2)[0].split("\\."); }
        public String getFriendlyString() { return s; }
        public String toString() { return s; }
        public int getVersionComponent(int index) {
            if (index >= digits.length) return 0;
            try { return Integer.parseInt(digits[index]); }
            catch (NumberFormatException e) { throw new VersionError(s); }
        }
        public int getVersionComponentCount() { return digits.length; }
        public int compareTo(Version other) { return Versions.compare(s,other.getFriendlyString()); }
    }

    final class Data implements Value, ValueObject {
        final JsonElement e;
        Data(JsonElement e) { this.e = e; }
        public ValueType getType() {
            if (e.isJsonObject()) return ValueType.OBJECT;
            if (e.isJsonArray()) return ValueType.ARRAY;
            if (e.isJsonNull()) return ValueType.NULL;
            if (e.getAsJsonPrimitive().isBoolean()) return ValueType.BOOLEAN;
            return e.getAsJsonPrimitive().isNumber() ? ValueType.NUMBER : ValueType.STRING;
        }
        public boolean getAsBoolean() { return e.getAsBoolean(); }
        public String getAsString() { return e.getAsString(); }
        public Number getAsNumber() { return e.getAsNumber(); }
        public ValueObject getAsObject() {
            if (!e.isJsonObject()) throw new IllegalStateException("Expected object");
            return this;
        }
        public ValueArray getAsArray() {
            JsonArray arr = e.getAsJsonArray();
            return new ValueArray() {
                public int size() { return arr.size(); }
                public Value get(int index) { return new Data(arr.get(index)); }
                public Iterator<Value> iterator() {
                    List<Value> copy = new ArrayList<>();
                    for (JsonElement value : arr) copy.add(new Data(value));
                    return Collections.unmodifiableList(copy).iterator();
                }
            };
        }
        public Iterator<Map.Entry<String,Value>> iterator() {
            Map<String,Value> values = new LinkedHashMap<>();
            e.getAsJsonObject().entrySet().forEach(x -> values.put(x.getKey(), new Data(x.getValue())));
            return Collections.unmodifiableMap(values).entrySet().iterator();
        }
        public int size() { return e.getAsJsonObject().size(); }
        public boolean containsKey(String key) { return e.getAsJsonObject().has(key); }
        public Value get(String key) { return containsKey(key) ? new Data(e.getAsJsonObject().get(key)) : null; }
    }

    final class Record implements Metadata, Container {
        final String id, name;
        final V version;
        final JsonObject custom;
        Mod archive;
        Path vanilla;
        Container parent;
        final List<Container> children = new ArrayList<>();
        private FileSystem fs;
        Record(String id, String name, String version, JsonObject custom) {
            this.id = id;
            this.name = name;
            this.version = new V(version);
            this.custom = custom;
        }
        public Metadata getMetadata() { return this; }
        public String getType() { return archive == null ? "builtin" : archive.kind == Mod.Kind.FABRIC ?
                "fabric" : archive.kind.name().toLowerCase(Locale.ROOT); }
        public Collection<Container> getContainedMods() { return Collections.unmodifiableList(children); }
        public Optional<Container> getContainingMod() { return Optional.ofNullable(parent); }
        public synchronized List<Path> getRootPaths() {
            if (archive == null && vanilla == null) return Collections.emptyList();
            if (archive!=null && archive.viewPending)
                throw new IllegalStateException(id+" 的旧版物品需要等待目标游戏的物品数据修复器，禁止提前读取未转换的数据包");
            try {
                if (fs == null || !fs.isOpen()) {
                    if (archive != null && !IO.valid(archive.path, archive.sha256)) throw new IOException("模组文件已变化 " + id);
                    Path original = archive == null ? vanilla : archive.resourceView == null ? archive.path : archive.resourceView;
                    String hash = archive == null ? IO.hash(original) : archive.resourceView == null ? archive.sha256 : archive.viewHash;
                    Path snapshot = RuntimeHost.instance.game.root.resolve("view").resolve(hash + ".jar");
                    if (!IO.valid(snapshot,hash)) IO.store(snapshot,hash,Files.newInputStream(original),512L << 20);
                    // NIO zipfs takes its writability from the backing archive. Never
                    // expose the user's original jar to a mutable filesystem provider.
                    if (!snapshot.toFile().setReadOnly() && Files.isWritable(snapshot))
                        Main.log("NOTICE cannot enforce read-only flag for isolated resource snapshot %s", id);
                    fs = FileSystems.newFileSystem(snapshot, (ClassLoader)null);
                }
                return Collections.singletonList(fs.getPath("/"));
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        public Optional<String> getIconPath(int size) {
            if (archive == null || archive.icon == null) return Optional.empty();
            if (archive.icon.isJsonPrimitive()) return Optional.of(archive.icon.getAsString());
            TreeMap<Integer,String> choices = new TreeMap<>();
            for (Map.Entry<String,JsonElement> row : archive.icon.getAsJsonObject().entrySet())
                choices.put(Integer.valueOf(row.getKey()),row.getValue().getAsString());
            if (choices.isEmpty()) return Optional.empty();
            Integer best = choices.ceilingKey(size);
            return Optional.of(choices.get(best == null ? choices.lastKey() : best));
        }
        public String getId() { return id; }
        public String getName() { return name; }
        public Version getVersion() { return version; }
        public Collection<Dependency> getDependencies() {
            if (archive==null) return Collections.emptyList();
            List<Dependency> result=new ArrayList<>();
            for (Mod.Dependency edge:archive.dependencies) result.add(new Requirement(edge));
            return Collections.unmodifiableList(result);
        }
        public boolean containsCustomValue(String key) { return custom != null && custom.has(key); }
        public Value getCustomValue(String key) { return containsCustomValue(key) ? new Data(custom.get(key)) : null; }
    }

    final class Live implements LoaderView, Resolver {
        final Options options;
        final RuntimeHost host;
        final Map<String,Container> records = new LinkedHashMap<>();
        final Collection<Container> all;
        private Symbols symbols;
        Live(RuntimeHost host, Options options) throws IOException {
            this.host = host; this.options = options;
            Record game = new Record("minecraft","Minecraft", host.game.version, null);
            game.vanilla = host.game.gameJar;
            records.put("minecraft",game);
            records.put("java",new Record("java","Java",System.getProperty("java.version"),null));
            records.put("layerport",new Record("layerport","LayerPort",IO.resource("layerport.version"),null));
            for (Mod m : host.plan.active) {
                if (m.kind == Mod.Kind.LIBRARY) continue;
                Record entry = new Record(m.id, m.displayName == null ? m.id : m.displayName, m.version, m.custom);
                entry.archive = m;
                records.put(m.id,entry);
                for (String id : m.provided.keySet()) records.put(id,entry);
            }
            all = Collections.unmodifiableCollection(new LinkedHashSet<>(records.values()));
            for (Container container : all) {
                Record record = (Record)container;
                if (record.archive == null || record.archive.parent == null) continue;
                Record parent = (Record)records.get(record.archive.parent);
                if (parent != null) {
                    record.parent = parent;
                    parent.children.add(record);
                }
            }
        }
        public boolean isModLoaded(String id) { return records.containsKey(id); }
        public Path getConfigDir() {
            try { return Files.createDirectories(options.dir.resolve("config")); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        }
        public Path getGameDir() { return options.dir; }
        public Env getEnvironmentType() { return host.game.client ? Env.CLIENT : Env.SERVER; }
        public boolean isDevelopmentEnvironment() { return false; }
        public Collection<Container> getAllMods() { return all; }
        public Optional<Container> getModContainer(String id) { return Optional.ofNullable(records.get(id)); }
        public <T> List<Entry<T>> getEntrypointContainers(String phase, Class<T> type) {
            List<Entry<T>> result = new ArrayList<>();
            for (Mod mod : host.plan.active) if (mod.kind == Mod.Kind.FABRIC)
                for (Mod.Entry definition : mod.entrypoints) if (phase.equals(definition.phase))
                    result.add(new Entry<T>() {
                        public Container getProvider() { return records.get(mod.id); }
                        public String getDefinition() { return definition.name; }
                        public T getEntrypoint() {
                            try { return host.entrypoint(definition, type); }
                            catch (ReflectiveOperationException e) {
                                throw new IllegalStateException(mod.id + " " + phase + " " + definition.name, e);
                            }
                        }
                    });
            return Collections.unmodifiableList(result);
        }
        public String[] getLaunchArguments(boolean sanitize) {
            List<String> out = new ArrayList<>();
            for (int i = 0; i < options.args.size(); i++) {
                String s = options.args.get(i);
                if (sanitize && s.matches("(?i)--(?:accessToken|userProperties|username|uuid|xuid|clientId|session|proxyPass)(?:=.*)?")) {
                    if (!s.contains("=")) i++;
                } else out.add(s);
            }
            return out.toArray(new String[0]);
        }
        public Resolver getMappingResolver() { return this; }
        public String getCurrentRuntimeNamespace() { return "official"; }
        private synchronized Symbols table(String ns) {
            if (ns.equals("official")) return null;
            if (!ns.equals("intermediary") || host.game.version.equals("26.4"))
                throw new IllegalArgumentException("该目标没有运行时映射命名空间 " + ns);
            if (symbols == null) {
                try {
                    Mod coordinates = new Mod(null,"", "mapping resolver");
                    coordinates.source = host.game.version;
                    coordinates.kind = Mod.Kind.FABRIC;
                    symbols = new Symbols.Pool(host.game).forMod(coordinates);
                } catch (IOException e) { throw new UncheckedIOException(e); }
            }
            return symbols;
        }
        public String mapClassName(String ns, String name) {
            Symbols t = table(ns);
            return t == null ? name : t.map(name.replace('.', '/')).replace('/', '.');
        }
        public String unmapClassName(String ns, String name) {
            Symbols t = table(ns);
            return t == null ? name : t.reverseClass(name.replace('.', '/')).replace('/', '.');
        }
        public String mapMethodName(String ns, String owner, String name, String desc) {
            Symbols t = table(ns);
            return t == null ? name : t.mapMethodName(owner.replace('.', '/'),name,desc);
        }
        public String mapFieldName(String ns, String owner, String name, String desc) {
            Symbols t = table(ns);
            return t == null ? name : t.mapFieldName(owner.replace('.', '/'),name,desc);
        }
    }
}
