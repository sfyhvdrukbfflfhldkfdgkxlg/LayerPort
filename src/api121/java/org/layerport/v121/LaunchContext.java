package org.layerport.v121;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.jar.JarFile;
import cpw.mods.modlauncher.api.*;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import net.neoforged.fml.loading.targets.NeoForgeServerLaunchHandler;
import net.neoforged.fml.loading.targets.NeoForgeClientLaunchHandler;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforgespi.ILaunchContext;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/** The launch facts mods can query, without constructing a second launcher or handing over startup. */
public final class LaunchContext implements IEnvironment, ILaunchContext {
    private static final String LAUNCHER = "cpw/mods/modlauncher/Launcher";
    private static final String RAW = "cpw/mods/modlauncher/Environment";
    private static final String TARGET = "org/layerport/v121/LaunchContext";
    private static LaunchContext instance;
    private final TypesafeMap data;
    private final Map<String,ILaunchPluginService> plugins = new HashMap<>();
    private final ILaunchHandlerService target;
    private final Set<Path> located = java.util.concurrent.ConcurrentHashMap.newKeySet();

    LaunchContext(Path home, Dist dist, ILaunchPluginService... services) {
        if (instance != null) throw new IllegalStateException("Launch context already bound");
        target = dist == Dist.CLIENT ? new NeoForgeClientLaunchHandler() {
            @Override public String name() { return "layerportclient"; }
            @Override public ServiceRunner launchService(String[] args, ModuleLayer layer) {
                throw new IllegalStateException("The client launch is already owned by LayerPort");
            }
        } : new NeoForgeServerLaunchHandler() {
            @Override public String name() { return "layerportserver"; }
            @Override public ServiceRunner launchService(String[] args, ModuleLayer layer) {
                throw new IllegalStateException("The server launch is already owned by LayerPort");
            }
        };
        var key = Keys.LAUNCHTARGET;
        data = new TypesafeMap(IEnvironment.class);
        data.computeIfAbsent(key.get(), k -> target.name());
        data.computeIfAbsent(Keys.GAMEDIR.get(), k -> home);
        data.computeIfAbsent(Keys.VERSION.get(), k -> "1.21.1");
        Package api=IEnvironment.class.getPackage();
        data.computeIfAbsent(Keys.MLIMPL_VERSION.get(), k -> Objects.requireNonNull(api.getImplementationVersion()));
        data.computeIfAbsent(Keys.MLSPEC_VERSION.get(), k -> Objects.requireNonNull(api.getSpecificationVersion()));
        List<Map<String,String>> active=new ArrayList<>();
        for (var service : services) {
            plugins.put(service.name(),service);
            String file;
            try {
                file=Path.of(service.getClass().getProtectionDomain().getCodeSource().getLocation().toURI())
                        .getFileName().toString();
            } catch (java.net.URISyntaxException e) { throw new IllegalStateException(service.name(),e); }
            active.add(Map.of("name",service.name(),"file",file,"type","LayerPort transform",
                    "description",service.getClass().getName()));
        }
        data.computeIfAbsent(Keys.MODLIST.get(),k -> List.copyOf(active));
        instance = this;
    }
    public static LaunchContext current() { return Objects.requireNonNull(instance); }
    @Override public IEnvironment environment() { return this; }
    @Override public <T> Stream<ServiceLoader.Provider<T>> loadServices(Class<T> type) {
        return ServiceLoader.load(type,getClass().getClassLoader()).stream();
    }
    // These describe extra command-line roots and Maven lists, not discovered mod files.
    @Override public List<String> mods() { return List.of(); }
    @Override public List<String> modLists() { return List.of(); }
    @Override public List<String> mavenRoots() { return List.of(); }
    @Override public boolean isLocated(Path path) { return located.contains(path.toAbsolutePath().normalize()); }
    @Override public boolean addLocated(Path path) { return located.add(path.toAbsolutePath().normalize()); }

    /** A classpath build has no JPMS descriptor. Fall back to the actual jar's manifest. */
    public static Optional<String> manifestVersion(Class<?> type) {
        var source=type.getProtectionDomain().getCodeSource();
        if (source==null || !"file".equals(source.getLocation().getProtocol())) return Optional.empty();
        try {
            Path file=Path.of(source.getLocation().toURI());
            if (!java.nio.file.Files.isRegularFile(file)) return Optional.empty();
            try (JarFile jar=new JarFile(file.toFile())) {
                var manifest=jar.getManifest();
                if (manifest==null) return Optional.empty();
                var main=manifest.getMainAttributes();
                // FML 4.0.45 has a generic Implementation-Version of 4.0 and an exact build number.
                if ("fml_loader".equals(main.getValue("Automatic-Module-Name")) && main.getValue("Build-Number")!=null)
                    return Optional.of(main.getValue("Build-Number"));
                return Optional.ofNullable(type.getPackage().getImplementationVersion())
                        .or(() -> Optional.ofNullable(main.getValue("Implementation-Version")));
            }
        } catch (java.io.IOException | java.net.URISyntaxException e) {
            throw new IllegalStateException("Cannot read version of "+type,e);
        }
    }

    public static byte[] bindRuntime(byte[] bytes) {
        ClassNode node=new ClassNode();
        new ClassReader(bytes).accept(node,0);
        if (node.name.equals("net/neoforged/fml/loading/FMLLoader")) {
            ClassNode rebound=remap(node);
            if (rebound==node) throw new IllegalStateException("Missing FML launcher queries");
            node=rebound;
        } else if (node.name.equals("net/neoforged/fml/loading/JarVersionLookupHandler")) {
            int matches=0;
            for (MethodNode m : node.methods) {
                if (!m.name.equals("getVersion") || !m.desc.equals("(Ljava/lang/Class;)Ljava/util/Optional;")) continue;
                for (AbstractInsnNode n : m.instructions.toArray()) {
                    if (!(n instanceof MethodInsnNode c) || c.getOpcode()!=Opcodes.INVOKESTATIC ||
                        !c.owner.equals("java/util/Optional") || !c.name.equals("empty")) continue;
                    m.instructions.insertBefore(n,new VarInsnNode(Opcodes.ALOAD,0));
                    c.owner=TARGET;
                    c.name="manifestVersion";
                    c.desc=m.desc;
                    matches++;
                }
            }
            if (matches!=1) throw new IllegalStateException("Missing unique classpath version fallback");
        } else throw new IllegalArgumentException(node.name);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
    @Override public <T> Optional<T> getProperty(TypesafeMap.Key<T> key) { return data.get(key); }
    @Override public <T> T computePropertyIfAbsent(TypesafeMap.Key<T> key,
            Function<? super TypesafeMap.Key<T>,? extends T> factory) {
        return data.computeIfAbsent(key,factory);
    }
    @Override public Optional<ILaunchHandlerService> findLaunchHandler(String name) {
        return Optional.of(target).filter(h -> h.name().equals(name));
    }
    @Override public Optional<ILaunchPluginService> findLaunchPlugin(String name) {
        return Optional.ofNullable(plugins.get(name));
    }
    @Override public Optional<IModuleLayerManager> findModuleLayerManager() {
        // This profile defines all modules in the application loader's unnamed module.
        return Optional.empty();
    }

    /** Adapt the singleton -> environment expression and its concrete return type, including frames. */
    static ClassNode remap(ClassNode node) {
        if (node.name.startsWith("cpw/mods/") || node.name.startsWith("org/layerport/")) return node;
        boolean changed = false;
        for (var method : node.methods) for (var insn : method.instructions.toArray()) {
            if (!(insn instanceof FieldInsnNode field) || field.getOpcode()!=Opcodes.GETSTATIC ||
                    !field.owner.equals(LAUNCHER) || !field.name.equals("INSTANCE")) continue;
            if (!(field.getNext() instanceof MethodInsnNode call) || call.getOpcode()!=Opcodes.INVOKEVIRTUAL ||
                    !call.owner.equals(LAUNCHER) || !call.name.equals("environment") ||
                    !call.desc.equals("()L"+RAW+";")) continue;
            method.instructions.set(field,new MethodInsnNode(Opcodes.INVOKESTATIC,TARGET,"current","()L"+TARGET+";",false));
            method.instructions.remove(call);
            changed = true;
        }
        if (!changed) return node;
        ClassNode mapped = new ClassNode();
        node.accept(new ClassRemapper(mapped,new Remapper(Opcodes.ASM9) {
            @Override public String map(String type) { return RAW.equals(type) ? TARGET : type; }
        }));
        System.err.println("[LayerPort/121] mapped environment query in "+node.name);
        return mapped;
    }
}
