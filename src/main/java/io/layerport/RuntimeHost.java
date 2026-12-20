package io.layerport;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** The only crossing between transformed game code and the loader. One instance per launch. */
public final class RuntimeHost {
    static volatile RuntimeHost instance;
    static final ThreadLocal<Bridge.Container> active = new ThreadLocal<>();
    final Map<String,Map<String,Bridge.Subscription>> subscribers = new HashMap<>();
    final Map<String,Mod> classes = new HashMap<>();
    final Map<String,Object> entries = new HashMap<>();
    final Map<Mod,Bridge.Container> containers = new LinkedHashMap<>();
    final Map<Mod,Legacy.Context> legacy = new HashMap<>();
    final List<Mod> translated = new ArrayList<>();
    final Game game;
    final Plan plan;
    final PackSet packs;
    final GameLoader loader;
    final Hooks hooks;
    final RegistryHost registry;
    final RegistryPass registryPass;
    LoaderView view;
    Loading loading;
    Options options;
    private boolean started, ready;
    private boolean standaloneEditor;
    boolean archivePacks;
    boolean classicWires;
    private boolean contentStarted;
    private boolean clientStarted;

    RuntimeHost(Game game, Plan plan) throws Exception {
        this.game = game;
        this.plan = plan;
        packs = new PackSet(game);
        List<Path> cp = new ArrayList<>(game.classpath);
        for (Mod m : plan.active) {
            if (!IO.valid(m.path, m.sha256)) throw new IOException("扫描后文件发生变化 " + m.file);
            if (NeoProfile.worker(m)) continue; // Only the engine VM can see Java 25 classes.
            cp.add(game.api==null?m.path:game.api.classPath(m));
            for (String name : m.classes) {
                Mod prev = classes.putIfAbsent(name, m);
                if (prev != null && m.errors.size() < 12) {
                    String path = name.replace('.', '/') + ".class";
                    try (java.util.jar.JarFile a = new java.util.jar.JarFile(prev.path.toFile());
                         java.util.jar.JarFile b = new java.util.jar.JarFile(m.path.toFile())) {
                        if (prev.kind == m.kind && Objects.equals(prev.source, m.source) &&
                                Arrays.equals(IO.entry(a,path,IO.CLASS_LIMIT), IO.entry(b,path,IO.CLASS_LIMIT)))
                            m.notes.add("共享字节完全相同的类 " + name + " / " + prev.id);
                        else m.errors.add("类名冲突 " + name + " 同时属于 " + prev.file);
                    }
                }
            }
            if (game.api != null && game.api.handles(m)) continue;
            translated.add(m);
            containers.put(m, new Bridge.Container(m));
            legacy.put(m, new Legacy.Context(m, packs));
        }
        loader = new GameLoader(cp);
        if (game.client && (game.version.equals("1.21.1") || game.named26()))
            loader.passes.add(new BufferRules(this));
        registry = new RegistryHost(this);
        if (game.api != null) {
            registryPass = null;
            hooks = null;
            return;
        }
        if ((registry.current || registry.twenty || game.version.equals("1.21.1")) &&
                plan.active.stream().anyMatch(m -> m.hasCode() && m.kind != Mod.Kind.LEGACY)) {
            registryPass = new RegistryPass(registry);
            registryPass.install(loader);
        } else registryPass = null;
        hooks = new Hooks(game, loader);
        loader.passes.add(hooks);
    }

    private ClassicEditor classic;
    public static void classicCommands(Object manager) throws Exception { instance.classic.register(manager); }
    public static void classicServer(Object server) { instance.classic.running(server); }

    void link(Options opt) throws Exception {
        long time = System.nanoTime();
        instance = this;
        options = opt;
        loading = new Loading(plan);
        view = new LoaderView.Live(this, opt);
        Thread.currentThread().setContextClassLoader(loader);
        Symbols.Pool pool = new Symbols.Pool(game);
        AccessRules access = new AccessRules(loader);
        boolean checking = opt.command.equals("check");
        LinkAudit audit = new LinkAudit(loader, checking);
        if (game.api!=null) for (Mod m:plan.active) if (NeoBackport.bytecode(m))
            NeoBackport.audit(m,loader,game.client);
        if (game.api!=null) for (Mod m:plan.active) if (m.forgeAdapter!=null)
            ForgeUpgrade.audit(m,loader,game.client);
        Mod structures=null;
        boolean scattered=false,jigsaw=false;
        if (game.api==null) for (Mod m:translated) {
            if ("worldedit6".equals(m.platformAdapter)) {
                if (standaloneEditor) throw new IOException("重复的 WorldEdit 引擎");
                if (game.version.equals("1.7.10") || game.version.equals("1.12.2")) {
                    if (classic!=null) throw new IOException("重复的旧版编辑器");
                    classic=new ClassicEditor(loader,game.version);
                } else {
                    EngineAdapters.bindEditor(this,m);
                    standaloneEditor=true;
                }
            } else if ("structure12".equals(m.platformAdapter)) {
                if (scattered) throw new IOException("重复的旧版散布结构引擎");
                structures=m;
                scattered=true;
            } else if ("jigsaw16".equals(m.platformAdapter)) {
                if (jigsaw) throw new IOException("重复的旧版拼图结构引擎");
                structures=m;
                jigsaw=true;
            }
        }
        if (structures!=null) EngineAdapters.bindStructures(this,structures,scattered,jigsaw);
        if ("26.1.2".equals(game.version)) for (Mod m:translated) {
            if (!m.templates) continue;
            EngineAdapters.bindAnchor(this,m);
            AnchorRules.installEarly(loader);
            break;
        }
        for (Mod m : translated) {
            if ("kotlinforforge".equals(m.loader)) {
                m.errors.add("Kotlin for Forge 入口需要 1.21.1 的 --neo-api auto 运行环境");
                continue;
            }
            if (!knownSource(m)) continue;
            if (m.platformAdapter!=null) {
                if (!m.accessTransformers.isEmpty())
                    m.notes.add("原平台访问规则仅用于被替换的旧平台入口，新的引擎适配器使用目标游戏的公开接口");
                continue;
            }
            try {
                if (m.aw != null || !m.accessTransformers.isEmpty()) access.collect(m, pool.forMod(m));
            } catch (IOException | RuntimeException e) {
                m.errors.add("访问规则 " + m.file + " 失败 " + e);
                e.printStackTrace(System.err);
            }
        }
        if (!plan.blocked()) {
            try { access.prepare(); }
            catch (RuntimeException | IOException | ClassNotFoundException e) {
                plan.errors.add("访问规则准备失败 " + e);
                e.printStackTrace(System.err);
            }
        }
        for (Mod m : translated) {
            if (!knownSource(m)) {
                m.errors.add("缺少可验证的源版本，未转换");
                continue;
            }
            try {
                packs.collect(m);
                if (plan.byId.containsKey("fabric-resource-loader-v0") || plan.byId.containsKey("fabric-resource-loader-v1"))
                    packs.provideToResourceLoader(m);
            } catch (IOException | RuntimeException e) {
                m.errors.add("资源转换 " + m.file + " 失败 " + e);
                e.printStackTrace(System.err);
            }
            try {
                if (m.platformAdapter!=null) Main.log("platform adapter %s for %s",m.platformAdapter,m.file);
                else if (m.hasCode()) new ApiLinker(this, m).link(pool, audit);
            } catch (IOException | RuntimeException e) {
                m.errors.add("链接 " + m.file + " 失败 " + e);
                e.printStackTrace(System.err);
            }
        }
        plan.report(opt, checking ? "static-only" : "linked");
        if (checking) return;
        if (game.api != null) game.api.link(this);
        else MixinHost.enable(this);
        if (registryPass != null) loader.passes.add(registryPass::inspectFuel);
        Main.log("link %d classes in %d ms", loader.prepared.size(), Main.ms(time));
        phase("preLaunch");
    }

    private Object argument(Class<?> type, Bridge.Container c) {
        if (type == Bridge.Events.class) return c.bus;
        if (type == Bridge.Container.class) return c;
        throw new UnsupportedOperationException("没有对应的构造器注入 " + type.getName() + " in " + c.getModId());
    }

    private Object construct(Class<?> type, Bridge.Container c) throws Exception {
        Constructor<?>[] ctors = type.getConstructors();
        if (ctors.length != 1) throw new IllegalArgumentException("Expected one public constructor " + type);
        Constructor<?> ctor = ctors[0];
        Class<?>[] params = ctor.getParameterTypes();
        Object[] args = new Object[params.length];
        for (int i = 0; i < args.length; i++) args[i] = argument(params[i], c);
        return ctor.newInstance(args);
    }

    synchronized <T> T entrypoint(Mod.Entry entry, Class<T> type) throws ReflectiveOperationException {
        String[] parts = entry.name.split("::", 2);
        Class<?> owner = Class.forName(parts[0], true, loader);
        if (owner.getClassLoader() != loader) throw new IllegalStateException("Entrypoint isolation failed " + entry.name);
        String key = parts.length == 1 ? parts[0] : entry.name + "#" + type.getName();
        if (entries.containsKey(key)) return type.cast(entries.get(key));
        Object value;
        if (parts.length == 1) value = owner.getConstructor().newInstance();
        else {
            try {
                Field field = owner.getField(parts[1]);
                if (!Modifier.isStatic(field.getModifiers())) throw new IllegalArgumentException("非静态入口字段 " + entry.name);
                value = field.get(null);
            } catch (NoSuchFieldException notAField) {
                Method selected = null;
                for (Method method : owner.getMethods()) if (method.getName().equals(parts[1])) {
                    if (selected != null) throw new IllegalArgumentException("入口方法重载 " + entry.name);
                    selected = method;
                }
                if (selected == null) throw new NoSuchMethodException(entry.name);
                java.lang.invoke.MethodHandle handle = java.lang.invoke.MethodHandles.publicLookup().unreflect(selected);
                if (!Modifier.isStatic(selected.getModifiers())) handle = handle.bindTo(owner.getConstructor().newInstance());
                value = java.lang.invoke.MethodHandleProxies.asInterfaceInstance(type,handle);
            }
        }
        entries.put(key, type.cast(Objects.requireNonNull(value)));
        return type.cast(value);
    }

    private void runEntry(Mod m, Mod.Entry e) throws Exception {
        String[] parts = e.name.split("::", 2);
        Class<?> type = Class.forName(parts[0], true, loader);
        if (type.getClassLoader() != loader) throw new IllegalStateException("Entrypoint isolation failed " + e.name);
        Bridge.Container c = containers.get(m);
        switch (e.phase) {
        case "construct":
            entries.put(e.name, construct(type, c));
            break;
        case "instance":
            Field f = type.getDeclaredField(e.method);
            f.setAccessible(true);
            f.set(null, entries.get(e.name));
            break;
        case "subscribe":
            ("MOD".equals(e.descriptor) ? c.bus : Bridge.EVENT_BUS).register(type);
            break;
        case "preLaunch": case "main": case "client": case "server":
            String function = e.phase.equals("main") ? "onInitialize" : e.phase.equals("client") ? "onInitializeClient" :
                              e.phase.equals("server") ? "onInitializeServer" : "onPreLaunch";
            if (parts.length > 1) function = parts[1];
            Method call = type.getMethod(function);
            Object target = null;
            if (!Modifier.isStatic(call.getModifiers())) {
                if (!entries.containsKey(parts[0])) entries.put(parts[0], type.getConstructor().newInstance());
                target = entries.get(parts[0]);
            }
            call.invoke(target);
            break;
        default:
            if (m.kind != Mod.Kind.LEGACY) throw new IllegalArgumentException("Unknown phase " + e.phase);
            Method event = type.getDeclaredMethod(e.method, Legacy.Stage.class);
            event.setAccessible(true);
            event.invoke(entries.get(e.name), new Legacy.Stage(m.id, e.phase));
        }
        Main.log("entry %s %s %s", m.id, e.phase, e.name);
    }

    private void phase(String phase) throws Exception {
        for (Mod m : translated) {
            if (m.platformAdapter!=null) continue; // Checked engine has its own game hooks.
            active.set(containers.get(m));
            Legacy.context.set(legacy.get(m));
            try {
                for (Mod.Entry e : m.entrypoints) if (e.phase.equals(phase)) runEntry(m,e);
            } catch (ReflectiveOperationException | LinkageError problem) {
                throw new IllegalStateException("入口失败 " + m.file + " phase=" + phase, problem);
            } finally {
                active.remove();
                Legacy.context.remove();
            }
        }
    }

    private synchronized void content() throws Exception {
        if (contentStarted) throw new IllegalStateException("注册窗口重复进入");
        contentStarted = true;
        for (String p : Arrays.asList("construct","instance","subscribe","FMLPreInitializationEvent")) phase(p);
        registry.fire();
        // Fabric config discovery may enumerate every archive in main().
        // Publish fully upgraded roots after the item registry has its entries.
        packs.beforeEntrypoints(loader);
        phase("main");
        phase("FMLInitializationEvent");
        if (!Hooks.defersClient(hooks)) phase(game.client ? "client" : "server");
    }

    private synchronized void start() throws Exception {
        if (ready) return;
        if (started) throw new IllegalStateException("Recursive lifecycle");
        started = true;
        if (!contentStarted) {
            if (registryPass != null) {
                if (!registry.open()) throw new IllegalStateException("错过注册窗口，拒绝更改已冻结的注册表");
                Main.log("registry freeze deferred by game transforms, verified live registries at bootstrap return");
            }
            content();
        }
        lifecycle(Bridge.Setup::new);
        lifecycle(c -> game.client ? new Bridge.ClientSetup(c) : new Bridge.ServerSetup(c));
        lifecycle(Bridge.Enqueue::new);
        lifecycle(Bridge.Process::new);
        phase("FMLPostInitializationEvent");
        phase("FMLLoadCompleteEvent");
        lifecycle(Bridge.Complete::new);
        packs.finish(loader);
        ready = true;
        Main.log("translated lifecycle complete %d archives, uptime %d ms", translated.size(), Main.ms(Main.started));
    }

    private void lifecycle(Function<Bridge.Container,Bridge.Lifecycle> event) {
        for (Bridge.Container c : containers.values()) {
            active.set(c);
            try { c.bus.post(event.apply(c)); }
            finally { active.remove(); }
        }
    }

    private boolean knownSource(Mod m) {
        return m.source!=null && (Game.INDEX.has(m.source) || ("1.21".equals(m.source) &&
                m.kind==Mod.Kind.NEOFORGE && game.named26()));
    }

    public static void initialize() throws Exception { instance.start(); }

    public static void clientStarting() throws Exception {
        RuntimeHost host=instance;
        synchronized (host) {
            if (!Hooks.defersClient(host.hooks) || !host.ready || host.clientStarted)
                throw new IllegalStateException("Invalid client entrypoint phase");
            host.clientStarted=true;
            host.phase("client");
            Main.log("Client entrypoints complete before Options on %s",Thread.currentThread().getName());
        }
    }

    public static void requireClassicWires(boolean experimental) {
        if (experimental) throw new UnsupportedOperationException(
                "旧版红石注入无法保留实验性红石方向。请使用原生 26.4 模组或新建未开启 redstone_experiments 的世界");
    }
    public static void serverStarting(Object server) {
        if (!instance.ready || server.getClass().getClassLoader()!=instance.loader)
            throw new IllegalStateException("Wrong server or lifecycle state");
        Bridge.EVENT_BUS.post(new Bridge.ServerStarting(server));
        Main.log("ServerStarting delivered on %s",Thread.currentThread().getName());
    }
    public static void registerContent() throws Exception {
        RuntimeHost host = instance;
        if (!host.contentStarted) host.content();
    }

    public static void mount(Object source, Consumer<?> consumer, Object factory) throws Exception {
        RuntimeHost host = instance;
        host.hooks.mount(source, consumer, factory, host.packs);
    }

    public static void discoverPacks(Bridge.Event event) {
        RuntimeHost host=instance;
        if (!host.ready || !host.archivePacks || event.getClass().getClassLoader()!=host.loader ||
                !event.getClass().getName().equals(EngineAdapters.ARCHIVES+"$Event"))
            throw new IllegalStateException("Invalid repository event or lifecycle state");
        Bridge.Container old=active.get();
        try {
            for (Bridge.Container c:host.containers.values()) {
                active.set(c);
                c.bus.post(event);
            }
        } finally {
            if (old==null) active.remove(); else active.set(old);
        }
        Main.log("archive pack discovery dispatched");
    }

    public static void commands(Object source) throws Exception {
        if (source.getClass().getName().equals("com.mojang.brigadier.CommandDispatcher")) {
            if (instance.standaloneEditor) EngineAdapters.commands(instance.loader,source);
            Bridge.EVENT_BUS.post(new Bridge.RegisterCommands(source));
            return;
        }
        for (Field f : source.getClass().getDeclaredFields()) {
            if (f.getType().getName().equals("com.mojang.brigadier.CommandDispatcher")) {
                f.setAccessible(true);
                Object dispatcher=f.get(source);
                if (instance.standaloneEditor) EngineAdapters.commands(instance.loader,dispatcher);
                Bridge.EVENT_BUS.post(new Bridge.RegisterCommands(dispatcher));
                return;
            }
        }
        throw new IllegalStateException("No command dispatcher in " + source.getClass());
    }
}
