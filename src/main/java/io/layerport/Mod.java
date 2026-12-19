package io.layerport;

import java.nio.file.*;
import java.util.*;

final class Mod {
    enum Kind { FABRIC, FORGE, NEOFORGE, LEGACY, LIBRARY }
    static final class Dependency {
        String id, range, type, order;
        Dependency(String id, String range, String type, String order) {
            this.id = id;
            this.range = range;
            this.type = type;
            this.order = order;
        }
    }

    static final class Entry {
        String phase, name, descriptor, method;
        Entry(String phase, String name) { this.phase = phase; this.name = name; }
        Entry(String phase, String name, String descriptor, String method) {
            this(phase, name);
            this.descriptor = descriptor;
            this.method = method;
        }
    }

    transient Path path;
    transient boolean named121;
    transient boolean templates;
    transient Path resourceView;
    transient boolean viewPending;
    transient String viewHash;
    transient String descriptorHash, forwardedDescriptor;
    transient final List<String> graphicsServices = new ArrayList<>();
    transient com.google.gson.JsonObject custom;
    transient com.google.gson.JsonElement icon;
    transient final Map<String,org.tomlj.TomlTable> config = new LinkedHashMap<>();
    String displayName;
    transient final Set<String> classes = new TreeSet<>();
    transient final List<String> nestedNames = new ArrayList<>();
    final String file, sha256;
    Kind kind;
    String id, version, source, sourceHint, parent, loader, loaderRange, aw;
    String coordinate, artifactVersion, artifactRange, languageProvider;
    String platformAdapter;
    String backport;
    String forgeAdapter;
    String minecraft = "*", environment = "*";
    int classCount, bytecode, data, assets, recipes;
    boolean skipped, lowCode;
    final Map<String,String> provided = new TreeMap<>();
    final List<Entry> entrypoints = new ArrayList<>();
    final List<String> mixins = new ArrayList<>(), accessTransformers = new ArrayList<>();
    final List<Dependency> dependencies = new ArrayList<>();
    final List<String> notes = new ArrayList<>(), errors = new ArrayList<>();
    final List<String> linkRisks = new ArrayList<>();
    final Set<String> mechanisms = new TreeSet<>();

    Mod(Path path, String hash, String display) {
        this.path = path; sha256 = hash; file = display;
    }

    boolean hasCode() { return classCount > 0; }
    boolean isFml() { return kind == Kind.FORGE || kind == Kind.NEOFORGE; }
    String key() { return id == null ? file : id; }
    void require(boolean valid, String why) { if (!valid) errors.add(why); }
    void depends(String name, String constraint, String type, String order) {
        if (name.equals("minecraft") && type.equals("required")) minecraft = constraint;
        dependencies.add(new Dependency(name, constraint, type, order));
    }
}
