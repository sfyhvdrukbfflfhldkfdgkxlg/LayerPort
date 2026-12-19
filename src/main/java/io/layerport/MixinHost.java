package io.layerport;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.*;
import org.spongepowered.asm.logging.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.*;
import org.spongepowered.asm.service.*;
import com.llamalad7.mixinextras.MixinExtrasBootstrap;

/** Independent Mixin service. The bytecode view already contains namespace and access changes. */
public abstract class MixinHost extends MixinServiceAbstract implements IClassProvider, IClassBytecodeProvider,
        IClassTracker, IMixinAuditTrail, ITransformerProvider {
    private final Set<String> exclusions = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final AtomicInteger applied = new AtomicInteger();

    private GameLoader loader() { return RuntimeHost.instance.loader; }
    public String getName() { return "LayerPort"; }
    public boolean isValid() { return RuntimeHost.instance != null; }
    public IClassProvider getClassProvider() { return this; }
    public IClassBytecodeProvider getBytecodeProvider() { return this; }
    public IClassTracker getClassTracker() { return this; }
    public IMixinAuditTrail getAuditTrail() { return this; }
    public ITransformerProvider getTransformerProvider() { return this; }
    public Collection<String> getPlatformAgents() { return Collections.emptyList(); }
    public IContainerHandle getPrimaryContainer() {
        try {
            return new ContainerHandleURI(MixinHost.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) { throw new IllegalStateException(e); }
    }
    @Override public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.PREINIT; }
    @Override protected ILogger createLogger(String name) {
        LoggerAdapterConsole logger = new LoggerAdapterConsole(name);
        if (Boolean.getBoolean("layerport.debug")) logger.setDebugStream(System.err);
        return logger;
    }
    public InputStream getResourceAsStream(String path) {
        InputStream input = loader().getResourceAsStream(path);
        return input == null ? MixinHost.class.getClassLoader().getResourceAsStream(path) : input;
    }

    @Deprecated public URL[] getClassPath() { return loader().getURLs(); }
    public Class<?> findClass(String name) throws ClassNotFoundException { return findClass(name, false); }
    public Class<?> findClass(String name, boolean init) throws ClassNotFoundException {
        return Class.forName(name.replace('/', '.'), init, loader());
    }
    public Class<?> findAgentClass(String name, boolean init) throws ClassNotFoundException {
        return Class.forName(name, init, MixinHost.class.getClassLoader());
    }
    public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException { return getClassNode(name, true); }
    public ClassNode getClassNode(String name, boolean run) throws ClassNotFoundException, IOException {
        return getClassNode(name, run, ClassReader.EXPAND_FRAMES);
    }
    public ClassNode getClassNode(String name, boolean run, int flags) throws ClassNotFoundException, IOException {
        byte[] bytes = loader().read(name);
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, flags);
        return node;
    }
    public void registerInvalidClass(String name) { loader().invalid.add(name.replace('/', '.')); }
    public boolean isClassLoaded(String name) { return loader().loaded(name.replace('/', '.')); }
    public String getClassRestrictions(String name) {
        for (String prefix : exclusions) if (name.startsWith(prefix)) return "PACKAGE_TRANSFORMER_EXCLUSION";
        return "";
    }
    public Collection<ITransformer> getTransformers() { return Collections.emptyList(); }
    public Collection<ITransformer> getDelegatedTransformers() { return Collections.emptyList(); }
    public void addTransformerExclusion(String name) { exclusions.add(name); }
    public void onApply(String target, String mixin) {
        applied.incrementAndGet();
        Main.log("mixin %s -> %s", mixin, target);
    }
    public void onPostProcess(String name) {
        if (Boolean.getBoolean("layerport.debug")) Main.log("mixin post-process %s", name);
    }
    public void onGenerate(String name, String generator) { Main.log("generate %s by %s", name, generator); }

    static void enable(RuntimeHost host) throws Exception {
        enable(host,host.plan.active);
    }

    static void enable(RuntimeHost host, List<Mod> modules) throws Exception {
        Set<String> configs = new LinkedHashSet<>();
        for (Mod m : modules) for (String config : m.mixins)
            if (!configs.add(config)) throw new IllegalArgumentException("Mixin 配置重名 " + config);
        if (configs.isEmpty()) return;
        MixinBootstrap.init();
        MixinEnvironment.Side side = host.game.client ? MixinEnvironment.Side.CLIENT : MixinEnvironment.Side.SERVER;
        MixinEnvironment.getCurrentEnvironment().setSide(side);
        MixinEnvironment.getDefaultEnvironment().setSide(side);
        MixinHost service = (MixinHost)MixinService.getService();
        IMixinTransformerFactory factory = service.getInternal(IMixinTransformerFactory.class);
        if (factory == null) throw new IllegalStateException("缺少 Mixin transformer factory");
        IMixinTransformer transformer = factory.createTransformer();
        MixinExtrasBootstrap.init();
        for (Mod m : modules) for (String config : m.mixins) {
            Mixins.addConfiguration(config, new org.spongepowered.asm.mixin.extensibility.IMixinConfigSource() {
                public String getId() { return m.id; }
                public String getDescription() { return m.id + " " + m.version + " (" + m.file + ")"; }
            });
        }
        // Upstream exposes no public transition method for custom launch services.
        java.lang.reflect.Method transition = MixinEnvironment.class.getDeclaredMethod("gotoPhase", MixinEnvironment.Phase.class);
        transition.setAccessible(true);
        transition.invoke(null, MixinEnvironment.Phase.INIT);
        transition.invoke(null, MixinEnvironment.Phase.DEFAULT);
        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        env.setSide(side);
        host.loader.mixin = transformer;
        host.loader.transformGame = true;
        host.loader.passes.add((name, bytes) -> transformer.transformClass(env, name, bytes));
        Main.log("Mixin %s / %s / %s", env.getVersion(), env.getSide(), configs);
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
            Main.log("mixin audit applications=%d unvisited=%d", service.applied.get(), Mixins.getUnvisitedCount()),
            "LayerPort Mixin audit"));
    }
}
