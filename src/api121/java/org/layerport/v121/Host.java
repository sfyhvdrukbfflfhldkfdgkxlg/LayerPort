package org.layerport.v121;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import com.electronwill.nightconfig.toml.TomlParser;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.*;
import net.neoforged.fml.*;
import net.neoforged.fml.config.*;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.fml.event.lifecycle.*;
import net.neoforged.fml.loading.*;
import net.neoforged.fml.loading.moddiscovery.*;
import net.neoforged.neoforgespi.language.*;
import net.neoforged.neoforgespi.locating.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.LogicalSidedProvider;
import net.neoforged.neoforge.internal.*;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.registries.*;
import net.neoforged.neoforge.server.LanguageHook;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Loader-owned graph and lifecycle. Upstream mod-facing interfaces stay in the game loader. */
public final class Host {
    private static final ClassLoader LOADER = Host.class.getClassLoader();
    private static final List<ModFile> files = new ArrayList<>();
    private static final List<ModInfo> infos = new ArrayList<>();
    private static final Map<String,Container> containers = new LinkedHashMap<>();
    private static Map<String,List<String[]>> entries;
    private static boolean started;
    private static Dist distribution;
    private static Callable<Void> registerTranslated;
    private static Callable<Path> setupTranslated;
    private static Supplier<Path> translatedAssets;
    private static Consumer<Object> commands;
    private static Consumer<Object> serverStarting;
    public static void starting(Consumer<Object> handler) { serverStarting=Objects.requireNonNull(handler); }
    private static Set<String> platforms=Set.of();
    private static Set<String> declarative=Set.of();
    public static void declarative(Set<String> ids) { declarative=Set.copyOf(ids); }
    private static Set<String> forge=Set.of();
    public static void forge(Set<String> ids) { forge=Set.copyOf(ids); }

    public static void chunkEngine(List<String> command) { ChunkService.bind(command); }

    public static void platforms(Set<String> selected) {
        for (String id : selected) if (!Set.of("worldedit6","structure12","jigsaw16","chunky25").contains(id))
            throw new IllegalArgumentException("Unknown platform "+id);
        platforms=Set.copyOf(selected);
    }

    private static void set(Class<?> target, String name, Object value) throws Exception {
        Field field = target.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null,value);
    }

    private static void message(String text) {
        System.err.println("[LayerPort/121] " + text);
    }

    private static final class Container extends ModContainer {
        final IEventBus bus = BusBuilder.builder().allowPerPhasePost().markerType(IModBusEvent.class).build();
        final List<Object> instances = new ArrayList<>();
        Container(IModInfo info) { super(info); }
        @Override public IEventBus getEventBus() { return bus; }

        private Object singleton(Class<?> type) throws ReflectiveOperationException {
            Field field = type.getField("INSTANCE");
            if (field.getType() != type || !Modifier.isStatic(field.getModifiers()) || !Modifier.isFinal(field.getModifiers()))
                throw new IllegalStateException("Invalid Kotlin object " + type);
            return Objects.requireNonNull(field.get(null));
        }

        private Object parameter(Class<?> type) {
            if (type == IEventBus.class) return bus;
            if (type == Dist.class) return distribution;
            if (type == ModContainer.class) return this;
            throw new IllegalArgumentException("Unimplemented injection " + type + " in " + getModId());
        }

        void instantiate() throws Exception {
            ModLoadingContext.get().setActiveContainer(this);
            List<String[]> events = entries.getOrDefault(getModId(),List.of());
            try {
                for (String[] row : events) {
                    if ("singleton".equals(row[0])) {
                        Class<?> type = Class.forName(row[1],true,LOADER);
                        message("Kotlin object " + getModId() + " " + type.getName());
                        instances.add(singleton(type));
                        continue;
                    }
                    if (!"construct".equals(row[0])) continue;
                    Class<?> type = Class.forName(row[1],true,LOADER);
                    Constructor<?>[] ctors = type.getConstructors();
                    if (ctors.length != 1) throw new IllegalArgumentException("Expected one Minecraft mod constructor for " + type);
                    Constructor<?> ctor = ctors[0];
                    message("construct " + getModId() + " " + type.getName());
                    instances.add(ctor.newInstance(Arrays.stream(ctor.getParameterTypes()).map(this::parameter).toArray()));
                }
                if (forge.contains(getModId()) && getModId().equals("create_mechanical_extruder"))
                    ForgeAccess.registerItemProvider(bus,net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            getModId(),"mechanical_extruder"));
                if (forge.contains(getModId()) && getModId().equals("createaddition"))
                    ForgePower.crafts(bus);
                if (forge.contains(getModId()) && getModId().equals("create_power_loader"))
                    ForgeTickets.register(bus,getModId(),"chunk_load_manager");
                if (forge.contains(getModId()) && getModId().equals("createendertransmission")) {
                    ForgeStorage.bind(instances.stream().filter(ForgeStorage.Session.class::isInstance)
                            .map(ForgeStorage.Session.class::cast).findFirst().orElseThrow());
                    ForgeChunks.register(bus);
                    ForgeAccess.registerItemProvider(bus,net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            getModId(),"item_transmitter"));
                    ForgeAccess.registerFluidProvider(bus,net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            getModId(),"fluid_transmitter"));
                }
                for (String[] row : events) {
                    if (!"subscribe".equals(row[0])) continue;
                    Class<?> eventClass = Class.forName(row[1],true,LOADER);
                    var ann = eventClass.getAnnotation(net.neoforged.fml.common.EventBusSubscriber.class);
                    if (ann != null && !ann.modid().isEmpty() && !ann.modid().equals(getModId())) continue;
                    Set<IEventBus> objects = new HashSet<>();
                    for (Method handler : eventClass.getDeclaredMethods()) {
                        if (!handler.isAnnotationPresent(SubscribeEvent.class)) continue;
                        if (handler.getParameterCount() != 1)
                            throw new IllegalArgumentException("Invalid subscriber " + handler);
                        Class<?> type = handler.getParameterTypes()[0];
                        IEventBus target = IModBusEvent.class.isAssignableFrom(type) ? bus : NeoForge.EVENT_BUS;
                        if (Modifier.isStatic(handler.getModifiers())) target.register(handler);
                        else if (objects.add(target)) target.register(singleton(eventClass));
                    }
                }
            } finally { ModLoadingContext.get().setActiveContainer(null); }
        }
    }

    private static ModFile register(String id, Path physical) throws Exception {
        ModFile file;
        if ("minecraft".equals(id)) {
            NightConfigWrapper metadata = new NightConfigWrapper(new TomlParser().parse(
                "modLoader=\"minecraft\"\nloaderVersion=\"[1,)\"\nlicense=\"Minecraft EULA\"\n" +
                "[[mods]]\nmodId=\"minecraft\"\nversion=\"1.21.1\"\ndisplayName=\"Minecraft\"\n"));
            file = new ModFile(new JarView(id,physical), source ->
                new ModFileInfo((ModFile)source,metadata,metadata::setFile,List.of()),
                IModFile.Type.MOD,ModFileDiscoveryAttributes.DEFAULT);
        } else if (forge.contains(id)) {
            // The resolver already checked the original Forge source, language
            // and dependency ranges. Present the same descriptor to ModFileInfo,
            // converting Forge's mandatory flag into the current dependency kind.
            JarView view=new JarView(id,physical);
            var raw=new TomlParser().parse(Files.readString(view.getPath("META-INF/mods.toml")));
            List<com.electronwill.nightconfig.core.Config> deps=raw.get("dependencies."+id);
            if (deps==null) throw new IllegalStateException("Missing source dependencies "+id);
            for (var dep:deps) {
                if (!dep.contains("mandatory") || dep.contains("type"))
                    throw new IllegalStateException("Ambiguous Forge dependency "+dep);
                boolean mandatory=dep.get("mandatory");
                dep.remove("mandatory");
                dep.set("type",mandatory?"required":"optional");
            }
            NightConfigWrapper metadata=new NightConfigWrapper(raw);
            file=new ModFile(view,source -> new ModFileInfo((ModFile)source,metadata,metadata::setFile,List.of()),
                    IModFile.Type.MOD,ModFileDiscoveryAttributes.DEFAULT);
        } else if (declarative.contains(id)) {
            // FML 13 permits a data-only descriptor without language fields.
            // FML 4 requires an explicit language even for a resource container.
            // Project the implicit code-free case into the target object model.
            // Do not change any original TOML bytes or dependency ranges.
            JarView view=new JarView(id,physical);
            var raw=new TomlParser().parse(Files.readString(view.getPath("META-INF/neoforge.mods.toml")));
            if (raw.contains("modLoader") || raw.contains("loaderVersion") || !entries.get(id).isEmpty())
                throw new IllegalStateException("Data-only descriptor unexpectedly declares code "+id);
            raw.set("modLoader","lowcodefml");
            raw.set("loaderVersion","[4,)");
            NightConfigWrapper metadata=new NightConfigWrapper(raw);
            file=new ModFile(view,source -> new ModFileInfo((ModFile)source,metadata,metadata::setFile,List.of()),
                    IModFile.Type.MOD,ModFileDiscoveryAttributes.DEFAULT);
        } else {
            file = new ModFile(new JarView(id,physical), ModFileParser::modsTomlParser,
                IModFile.Type.MOD, ModFileDiscoveryAttributes.DEFAULT);
        }
        if (!file.identifyMods()) throw new IllegalStateException("Cannot parse " + physical);
        if (!file.getModInfos().stream().anyMatch(x -> x.getModId().equals(id)))
            throw new IllegalStateException("API metadata disagrees with LayerPort for " + physical);
        files.add(file);
        for (IModInfo item : file.getModInfos()) infos.add((ModInfo)item);
        file.setScanResult(file.compileContent(),null);
        return file;
    }

    public static BiFunction<String,byte[],byte[]> prepare(Path home, Path resources,
            Map<String,Path> archives, Map<String,List<String[]>> entrypoints,
            Callable<Void> register, Callable<Path> setup, Supplier<Path> assets,
            Consumer<Object> commandEvent, boolean client) throws Exception {
        entries = entrypoints;
        registerTranslated = register;
        setupTranslated = setup;
        translatedAssets = assets;
        commands = commandEvent;
        distribution = client ? Dist.CLIENT : Dist.DEDICATED_SERVER;
        set(FMLLoader.class,"dist",distribution);
        set(FMLLoader.class,"gamePath",home);
        set(FMLLoader.class,"production",true);
        set(FMLLoader.class,"versionInfo",new VersionInfo("21.1.268","4.0.45","1.21.1","20240808.144430"));
        set(FMLLoader.class,"launchHandlerName",client ? "layerportclient" : "layerportserver");
        set(FMLLoader.class,"bindings",new NeoForgeBindings());
        FMLPaths.loadAbsolutePaths(home);
        register("minecraft",resources);
        for (var entry : archives.entrySet()) register(entry.getKey(),entry.getValue());
        Map<ModInfo,List<ModInfo>> deps = new LinkedHashMap<>();
        for (ModInfo m : infos) {
            Set<String> ids = new HashSet<>();
            for (var dependency : m.getDependencies()) ids.add(dependency.getModId());
            deps.put(m,infos.stream().filter(x -> ids.contains(x.getModId())).toList());
        }
        var sorted = LoadingModList.of(List.of(),files,infos,new ArrayList<>(),deps);
        set(FMLLoader.class,"loadingModList",sorted);
        ModList mods = ModList.of(files, infos);
        for (ModInfo info : infos) {
            Container container = new Container(info);
            if (containers.putIfAbsent(info.getModId(),container) != null)
                throw new IllegalArgumentException("Duplicate module " + info.getModId());
        }
        Method publish = ModList.class.getDeclaredMethod("setLoadedMods",List.class);
        publish.setAccessible(true);
        publish.invoke(mods,new ArrayList<>(containers.values()));
        message("Graph ready " + containers.keySet());
        var transforms=new Transforms(files,home,distribution);
        var launch=LaunchContext.current();
        launch.addLocated(resources);
        archives.values().forEach(launch::addLocated);
        var progress=net.neoforged.fml.loading.progress.StartupNotificationManager.addProgressBar("LayerPort services",1);
        set(ImmediateWindowHandler.class,"earlyProgress",progress);
        try {
            var ctor=LanguageProviderLoader.class.getDeclaredConstructor(net.neoforged.neoforgespi.ILaunchContext.class);
            ctor.setAccessible(true);
            LanguageProviderLoader languages=ctor.newInstance(launch);
            set(FMLLoader.class,"languageProviderLoader",languages);
            var providers=languages.applyForEach(p -> p.name()+"@"+p.version()).toList();
            if (providers.isEmpty() || FMLLoader.modLauncherModList().isEmpty())
                throw new IllegalStateException("Missing diagnostic providers");
            message("API "+FMLLoader.getLauncherInfo()+" services "+FMLLoader.modLauncherModList().size()+" languages "+providers);
        } finally { progress.complete(); }
        return transforms;
    }

    private static <T extends Event & IModBusEvent> void fire(String stage,
            BiFunction<ModContainer,DeferredWorkQueue,T> factory) {
        message(stage);
        DeferredWorkQueue work = new DeferredWorkQueue(stage);
        for (Container c : containers.values()) c.acceptEvent(factory.apply(c,work));
        work.runTasks();
    }

    private static void registerAll() throws Exception {
        if (started) throw new IllegalStateException("Repeated bootstrap");
        started = true;
        for (Container c : containers.values()) c.instantiate();
        fire("construct events", FMLConstructModEvent::new);
        message("open registries");
        RegistryManager.postNewRegistryEvent();
        GameData.unfreezeData();
        if (platforms.contains("structure12")) {
            LegacyStructure.bind();
            containers.get("neoforge").bus.addListener(RegisterEvent.class, event->event.register(
                    net.minecraft.core.registries.Registries.STRUCTURE_TYPE,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("layerport","legacy_templates"),
                    ()->LegacyStructure.TYPE));
        }
        if (platforms.contains("jigsaw16"))
            containers.get("neoforge").bus.addListener(RegisterEvent.class, event->event.register(
                    net.minecraft.core.registries.Registries.STRUCTURE_TYPE,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("layerport","historical_jigsaw"),
                    ()->LegacyJigsaw.TYPE));
        GameData.postRegisterEvents();
        registerTranslated.call();
        GameData.freezeData();
        set(CommonModLoader.class,"registriesLoaded",true);
        if (distribution == Dist.CLIENT)
            ConfigTracker.INSTANCE.loadConfigs(ModConfig.Type.CLIENT,FMLPaths.CONFIGDIR.get());
        ConfigTracker.INSTANCE.loadConfigs(ModConfig.Type.COMMON,FMLPaths.CONFIGDIR.get());
    }

    private static void packs() throws Exception {
        Path data = setupTranslated.call();
        Path assets = translatedAssets.get();
        if (data != null || assets != null) {
            containers.get("neoforge").bus.addListener(AddPackFindersEvent.class, event -> {
                Path root = event.getPackType() == PackType.SERVER_DATA ? data : assets;
                if (root == null) return;
                event.addRepositorySource(new FolderRepositorySource(root,event.getPackType(),
                    PackSource.BUILT_IN,new DirectoryValidator(path -> false)));
                message("mounted translated " + event.getPackType());
            });
        }
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> commands.accept(event.getDispatcher()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.server.ServerStartingEvent.class,
                event -> serverStarting.accept(event.getServer()));
        if (platforms.contains("worldedit6")) {
            WorldEdit6 platform=new WorldEdit6();
            NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class,event -> platform.commands(event.getDispatcher()));
            NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.server.ServerStoppedEvent.class,
                    event -> platform.clear());
            System.err.println("[LayerPort/121] WorldEdit 6 EditSession and history bound to we6");
        }
        if (platforms.contains("chunky25")) ChunkService.install();
    }

    private static void setup() throws Exception {
        fire("common setup",FMLCommonSetupEvent::new);
        if (distribution == Dist.CLIENT) fire("client setup",FMLClientSetupEvent::new);
        else {
            fire("dedicated server setup",FMLDedicatedServerSetupEvent::new);
            packs();
        }
        Method registration = RegistrationEvents.class.getDeclaredMethod("init");
        registration.setAccessible(true);
        registration.invoke(null);
    }

    private static void complete() {
        fire("enqueue IMC",InterModEnqueueEvent::new);
        fire("dispatch IMC",InterModProcessEvent::new);
        fire("load complete",FMLLoadCompleteEvent::new);
        NetworkRegistry.setup();
        if (distribution == Dist.DEDICATED_SERVER) NeoForge.EVENT_BUS.start();
        message("Lifecycle complete");
    }

    public static void initialize() throws Exception {
        if (distribution != Dist.DEDICATED_SERVER) throw new IllegalStateException("Wrong server side");
        LogicalSidedProvider.setServer(() -> { throw new IllegalStateException("Server has not started yet"); });
        LanguageHook.loadBuiltinLanguages();
        registerAll();
        setup();
        complete();
    }

    public static void clientBegin(Runnable progress, boolean dataGen) throws Exception {
        if (distribution != Dist.CLIENT || dataGen) throw new IllegalStateException("Wrong client side");
        registerAll();
        packs();
        progress.run();
    }

    public static void clientSetup(Executor sync, Executor parallel) {
        // ClientModLoader invokes this method from a background reload task. The actual
        // client executor owns registration, deferred work and access to render resources.
        CompletableFuture.runAsync(() -> {
            try { setup(); }
            catch (Exception e) { throw new IllegalStateException("Client setup failed",e); }
        },sync).join();
    }

    public static void clientFinish(Executor sync, Executor parallel) {
        CompletableFuture.runAsync(Host::complete,sync).join();
    }

    public static void bootstrapGraphics(Set<String> declared) throws Exception {
        if (distribution != Dist.CLIENT) throw new IllegalStateException("Client only");
        // The game owns our window. Report that fact before any early service
        // decides whether to apply workarounds for an additional splash context.
        // Use the upstream defaults in memory. Do not edit an installation's fml.toml.
        var defaults=com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Field schema=FMLConfig.class.getDeclaredField("configSpec");
        schema.setAccessible(true);
        ((com.electronwill.nightconfig.core.ConfigSpec)schema.get(null)).correct(defaults);
        defaults.set("earlyWindowControl",false);
        Field instance=FMLConfig.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        Field active=FMLConfig.class.getDeclaredField("configData");
        active.setAccessible(true);
        active.set(instance.get(null),defaults);
        if (FMLConfig.getBoolConfigValue(FMLConfig.ConfigValue.EARLY_WINDOW_CONTROL))
            throw new IllegalStateException("Incorrect window ownership");
        var type=net.neoforged.neoforgespi.earlywindow.GraphicsBootstrapper.class;
        var services=new LinkedHashMap<String,ServiceLoader.Provider<?>>();
        for (var service : ServiceLoader.load(type,LOADER).stream().toList()) {
            if (declared.contains(service.type().getName())) services.put(service.type().getName(),service);
        }
        if (!services.keySet().equals(declared)) throw new IllegalStateException("Missing graphics services "+declared);
        for (String id : declared) {
            var service=type.cast(services.get(id).get());
            service.bootstrap(new String[0]);
            message("graphics service "+service.name()+" ("+id+")");
        }
    }

    public static void bindWindow() throws Exception {
        if (distribution != Dist.CLIENT) throw new IllegalStateException("Client only");
        Class<?> handler = ImmediateWindowHandler.class;
        Class<?> fallback = Class.forName(handler.getName()+"$DummyProvider",true,LOADER);
        Constructor<?> ctor = fallback.getDeclaredConstructor();
        ctor.setAccessible(true);
        var window = (net.neoforged.neoforgespi.earlywindow.ImmediateWindowProvider)ctor.newInstance();
        Class<?> bridge = Class.forName("net.neoforged.neoforge.client.loading.NoVizFallback",false,LOADER);
        for (var entry : Map.of("NV_HANDOFF","windowHandoff","NV_OVERLAY","loadingOverlay",
                "NV_POSITION","windowPositioning","NV_VERSION","glVersion").entrySet()) {
            Method implementation = Arrays.stream(bridge.getDeclaredMethods())
                .filter(m -> m.getName().equals(entry.getValue())).findFirst().orElseThrow();
            set(fallback,entry.getKey(),implementation);
        }
        set(handler,"provider",window);
        // Client Main passes this callback to BackgroundWaiter during bootstrap.
        // Use the provider's own initialization contract even with the splash disabled.
        FMLLoader.progressWindowTick = Objects.requireNonNull(window.initialize(new String[0]));
        set(handler,"earlyProgress",net.neoforged.fml.loading.progress.StartupNotificationManager.addProgressBar("LayerPort", 4));
        message("bound native client window handoff");
    }
}
