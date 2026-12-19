package io.layerport;

import java.nio.file.Path;
import java.util.*;
import org.tomlj.*;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

/** Read-only FML metadata and well-known directories for the active instance. */
public final class Loading {
    public enum Paths {
        GAMEDIR, MODSDIR, CONFIGDIR;
        public Path get() {
            RuntimeHost host = RuntimeHost.instance;
            if (this == GAMEDIR) return host.view.getGameDir();
            if (this == MODSDIR) return host.options.mods;
            return host.view.getConfigDir();
        }
    }

    public static final class Info implements Archives.Descriptor {
        private final String id;
        private final TomlTable config;
        private final Archives.Group group;
        private final String version;
        Info(String id, String version, TomlTable config, Archives.Group group) {
            this.id=id;this.version=version;this.config=config;this.group=group;
        }
        public String getModId() { return id; }
        public String getDisplayName() {
            if (config!=null && config.getString("displayName")!=null) return config.getString("displayName");
            return group.original.displayName==null ? id : group.original.displayName;
        }
        public ArtifactVersion getVersion() { return new DefaultArtifactVersion(version); }
        public Archives.Group getOwningFile() { return group; }
        public Optional<Object> getConfigElement(String... keys) {
            if (config == null || keys.length == 0) return Optional.empty();
            return Optional.ofNullable(plain(config.get(Arrays.asList(keys))));
        }
        private static Object plain(Object value) {
            if (value instanceof TomlArray) {
                List<Object> out = new ArrayList<>();
                for (Object element : ((TomlArray)value).toList()) out.add(plain(element));
                return Collections.unmodifiableList(out);
            }
            if (value instanceof TomlTable) {
                Map<String,Object> out = new LinkedHashMap<>();
                ((TomlTable)value).toMap().forEach((key, item) -> out.put(key, plain(item)));
                return Collections.unmodifiableMap(out);
            }
            return value;
        }
    }

    private final Map<String,Info> mods = new LinkedHashMap<>();
    private final Map<String,Bridge.Container> instances=new LinkedHashMap<>();
    final Archives archives=new Archives(this);
    private void declare(Archives.Group group,String id,String version,Bridge.Container container) {
        Info info=new Info(id,version,group.original.config.get(id),group);
        group.mods.add(info);
        if (mods.put(id,info)!=null) throw new IllegalStateException("Duplicate active id "+id);
        if (container!=null) instances.put(id,container);
    }
    Loading(Plan plan) {
        Mod base=new Mod(plan.game.gameJar,null,"minecraft");
        base.id="minecraft";base.version=plan.target;base.displayName="Minecraft";
        declare(new Archives.Group(base),"minecraft",plan.target,new Bridge.Container(base));
        for (Mod m : plan.active) {
            if (m.kind == Mod.Kind.LIBRARY) continue;
            Archives.Group group=new Archives.Group(m);
            archives.groups.add(group);
            Bridge.Container container=RuntimeHost.instance.containers.get(m);
            declare(group,m.id,m.version,container);
            for (String id:m.config.keySet()) if (!m.id.equals(id))
                declare(group,id,m.provided.get(id),container==null?null:new Bridge.Container(m,id,container.bus));
        }
    }
    public Optional<Bridge.Container> getModContainerById(String id) { return Optional.ofNullable(instances.get(id)); }
    public List<Archives.Scan> getAllScanData() { return archives.scans(); }

    public static Loading getLoadingModList() { return RuntimeHost.instance.loading; }
    public static Loading get() { return getLoadingModList(); }
    public List<Info> getMods() { return Collections.unmodifiableList(new ArrayList<>(mods.values())); }
    public Info getModFileInfo(String id) { return mods.get(id); }
    public boolean isLoaded(String id) { return mods.containsKey(id); }
    public static boolean isProduction() { return RuntimeHost.instance.game.gameJar != null; }
}
