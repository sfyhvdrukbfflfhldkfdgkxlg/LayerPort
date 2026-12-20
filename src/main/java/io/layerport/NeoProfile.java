package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import java.util.concurrent.Callable;
import java.util.jar.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;

/**
 * Opt-in named game interface for the upstream 1.21.1 patches and API. LayerPort still
 * selects the graph, controls the class loader, applies transformations and runs the phases.
 * No bootstrap launcher, ModLauncher launch service, FML discovery or server mod loader.
 */
final class NeoProfile {
    // FML 4.0.45 VersionSupportMatrix installs just these two mod dependencies on
    // MC 1.21.1. Never extend the match to language versions, JarJar or other APIs.
    static String alias(Mod m, String target, String dependency, String range) {
        if (!m.named121 || m.kind != Mod.Kind.NEOFORGE || !"1.21.1".equals(target)
                || (m.source != null && !target.equals(m.source))) return null;
        String version = "minecraft".equals(dependency) ? "1.21" :
                         "neoforge".equals(dependency) ? "21.0.166" : null;
        return version != null && Versions.accepts(version, range) ? version : null;
    }

    private final Map<String,Path> components = new LinkedHashMap<>();
    private final Mod api;
    boolean requiresPistonOperations;
    boolean declares(String internalName) {
        return api.classes.contains(internalName.replace('/','.'));
    }
    private final List<Mod> modules = new ArrayList<>();
    private final Map<String,Path> archives = new LinkedHashMap<>();
    private final Map<Mod,Path> lowered = new IdentityHashMap<>();
    Path classPath(Mod mod) { return lowered.getOrDefault(mod,mod.path); }
    private final Map<String,List<String[]>> entrypoints = new LinkedHashMap<>();
    private final Set<String> adapters = new LinkedHashSet<>();
    private List<String> workerCommand;

    static boolean worker(Mod m) { return "chunky25".equals(m.platformAdapter); }

    // Platform-specific entry points and portable engines have different
    // contracts. Bind only an explicitly checked release to its real engine.
    static void selectAdapter(Mod m) {
        if (!m.named121 || m.source==null || !m.errors.isEmpty()) return;
        if (m.kind==Mod.Kind.NEOFORGE && "chunky".equals(m.id) && "26.4".equals(m.source)
                && "05201daee5eae40567080a52685592aa92b694fb3f3bbe218ac233552049ecdb".equals(m.sha256)
                && m.bytecode==69 && m.classes.contains("org.popcraft.chunky.GenerationTask")
                && m.classes.contains("org.popcraft.chunky.Selection$Builder")) {
            m.platformAdapter="chunky25";
            m.notes.add("通过 Java 25 子进程运行 Chunky 原版选区与预生成引擎。原 26.4 平台入口与 Mixin 留在隔离边界外");
        }
    }

    boolean handles(Mod m) {
        return m.kind == Mod.Kind.LIBRARY || m.forgeAdapter!=null || (m.kind == Mod.Kind.NEOFORGE &&
                ("1.21.1".equals(m.source) || m.backport!=null));
    }

    private static Path derive(Game game, String name, byte[] bytes) throws IOException {
        String digest = IO.hash(bytes);
        Path dest = IO.safe(game.root.resolve("api121").resolve(digest),name);
        if (!IO.valid(dest,digest)) IO.write(dest,bytes);
        return dest;
    }

    private static Path snapshot(Game game, String id, Path path) throws IOException {
        String hash = IO.hash(path);
        Path snap = game.root.resolve("api121").resolve(hash).resolve("read-" + path.getFileName());
        if (!IO.valid(snap,hash)) IO.store(snap,hash,Files.newInputStream(path),512L<<20);
        try (JarFile jf = new JarFile(snap.toFile())) {
            if (jf.getJarEntry("pack.mcmeta") != null) {
                String raw = IO.text(jf,"pack.mcmeta");
                if (raw.contains("$" + "{pack_format_number}")) {
                    if (jf.stream().anyMatch(e -> e.getName().matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)")))
                        throw new IOException("签名 JAR 含未展开的资源模板 " + id);
                    String target = raw.replace("$" + "{pack_format_number}","48").replace("$" + "{mod_id}",id);
                    JsonParser.parseString(target).getAsJsonObject();
                    ByteArrayOutputStream data = new ByteArrayOutputStream();
                    long total = 0;
                    try (ZipOutputStream zip = new ZipOutputStream(data)) {
                        for (Enumeration<JarEntry> list=jf.entries();list.hasMoreElements();) {
                            JarEntry file = list.nextElement();
                            if (file.isDirectory()) continue;
                            if (file.getSize()<0 || (total += file.getSize()) > 256L<<20)
                                throw new IOException("API 资源视图过大 " + id);
                            ZipEntry next = new ZipEntry(file.getName());
                            next.setTime(0L);
                            zip.putNextEntry(next);
                            if (file.getName().equals("pack.mcmeta")) zip.write(target.getBytes(StandardCharsets.UTF_8));
                            else try (InputStream input=jf.getInputStream(file)) { IO.transfer(input,zip,IO.NESTED_LIMIT); }
                            zip.closeEntry();
                        }
                    }
                    Main.log("resolved pack format template %s 1.21.1 on local resource snapshot",id);
                    snap = derive(game,"view-" + path.getFileName(),data.toByteArray());
                }
            }
        }
        if (Files.isWritable(snap) && !snap.toFile().setReadOnly()) throw new IOException("资源快照无法保护 " + snap);
        return snap;
    }

    NeoProfile(Game game, Options opt, Plan plan) throws Exception {
        Path dir = "auto".equals(opt.opts.get("neo-api")) ? NeoSetup.prepare(game) : opt.path("neo-api",null);
        JsonObject lock = NeoSetup.profile(game.client);
        for (Map.Entry<String,JsonElement> row : lock.entrySet()) {
            JsonObject spec = row.getValue().getAsJsonObject();
            Path p = IO.safe(dir,spec.get("file").getAsString());
            if (!IO.valid(p,spec.get("sha256").getAsString())) throw new IOException("缺少或不匹配的 21.1.268 组件 " + p);
            components.put(row.getKey(),p);
        }
        InputStream adapter = NeoProfile.class.getResourceAsStream("/layerport-api121.jar");
        if (adapter == null) throw new IOException("此构建未包含 1.21.1 游戏 API 适配器，请使用带 --neo-api 编译的发行包");
        Path path = components.get("api");
        api = new Mod(path, IO.hash(path),path.getFileName().toString());
        api.kind = Mod.Kind.NEOFORGE;
        api.id = "neoforge";
        api.version = "21.1.268";
        api.source = game.version;
        api.mixins.add("neoforge.mixins.json");
        // Precedence is binary patch, named game, resources, then game API and libraries.
        List<Path> original = new ArrayList<>(game.classpath);
        game.classpath.clear();
        game.classpath.add(derive(game,"layerport-api121.jar",IO.read(adapter,IO.CLASS_LIMIT)));
        game.classpath.addAll(components.values());
        if (game.client) {
            Set<Path> installed = new HashSet<>();
            for (Path p : components.values()) installed.add(p.getFileName());
            for (Path p : original)
                if (!p.equals(game.gameJar) && installed.add(p.getFileName())) game.classpath.add(p);
        }
        try (JarFile jf = new JarFile(path.toFile())) {
            String name = "META-INF/jarjar/net.neoforged.neoforge-coremods-21.1.268.jar";
            game.classpath.add(derive(game,"neoforge-coremods.jar",IO.entry(jf,name,IO.NESTED_LIMIT)));
            for (Enumeration<JarEntry> list=jf.entries();list.hasMoreElements();) {
                JarEntry e = list.nextElement();
                if (!e.getName().endsWith(".class")) continue;
                String binary = e.getName().substring(0,e.getName().length()-6).replace('/','.');
                api.classes.add(binary);
                FmlMetadata.visit(api,binary,IO.entry(jf,e.getName(),IO.CLASS_LIMIT),game.client);
            }
        }
        if (!api.errors.isEmpty()) throw new IOException("NeoForge API 元数据 " + api.errors);
        modules.add(api);
        for (Mod mod:plan.active) {
            if (worker(mod)) {
                if (!adapters.add(mod.platformAdapter)) throw new IOException("重复的区块预生成引擎");
                workerCommand=workerLaunch(game,mod,game.classpath.get(0));
            } else modules.add(mod);
        }
        Symbols.Pool named=new Symbols.Pool(game,NeoProfile.class.getClassLoader());
        for (Mod mod : modules) {
            if (mod.platformAdapter != null && !adapters.add(mod.platformAdapter))
                throw new IOException("重复的平台适配器 " + mod.platformAdapter);
            if (!handles(mod) || mod.kind == Mod.Kind.LIBRARY) continue;
            Path origin = mod.path;
            if (mod.parent != null) {
                String filename = mod.file.substring(mod.file.lastIndexOf('/') + 1);
                origin = derive(game,filename,Files.readAllBytes(origin));
                if (!IO.valid(origin,mod.sha256)) throw new IOException("内嵌模块变更 " + mod.file);
            }
            if (mod.backport!=null) {
                if (!IO.valid(origin,mod.sha256)) throw new IOException("下行转换前原件变化 "+mod.file);
                byte[] data=NeoBackport.translate(mod);
                origin=derive(game,origin.getFileName().toString(),data);
            }
            if (mod.forgeAdapter!=null) {
                if (!IO.valid(origin,mod.sha256)) throw new IOException("上行转换前原件变化 "+mod.file);
                byte[] data=ForgeUpgrade.translate(mod,plan,named.forMod(mod));
                origin=derive(game,origin.getFileName().toString(),data);
            }
            Path archive=snapshot(game,mod.id,origin);
            archives.put(mod.id,archive);
            if (mod.backport!=null || mod.forgeAdapter!=null) lowered.put(mod,archive);
            List<String[]> events = new ArrayList<>();
            for (Mod.Entry e : mod.entrypoints) events.add(new String[]{e.phase,e.name,e.descriptor});
            entrypoints.put(mod.id,events);
        }
        Main.log("LayerPort named host, verified %d NeoForge API components, game %s, modules %s",
                 components.size(),game.version,archives.keySet());
    }

    private List<String> workerLaunch(Game game,Mod mod,Path adapter) throws Exception {
        String home=System.getProperty("layerport.java25", System.getenv("JAVA25_HOME"));
        if (home==null || !Paths.get(home).isAbsolute()) throw new IOException("Chunky 26.4 需要独立的 JAVA25_HOME");
        Path exe=Paths.get(home,"bin",File.separatorChar=='\\'?"java.exe":"java").toRealPath();
        if (!Files.isExecutable(exe)) throw new IOException("找不到 Java 25 "+exe);
        // Use the immutable, verified archive snapshot. A post-scan
        // replacement in mods/ cannot change later jobs in the same game.
        Path engine=snapshot(game,mod.id,mod.path);
        if (!IO.valid(engine,mod.sha256)) throw new IOException("区块引擎哈希变化");
        StringBuilder cp=new StringBuilder();
        for (Path file:Arrays.asList(adapter,engine,components.get("gson-2.10.1.jar"))) {
            String path=file.toRealPath().toString();
            if (path.indexOf(File.pathSeparatorChar)>=0) throw new IOException("无效 Java 类路径 "+path);
            if (cp.length()!=0) cp.append(File.pathSeparator);
            cp.append(path);
        }
        List<String> command=Arrays.asList(exe.toString(),"-Xms16m","-Xmx112m","-XX:ActiveProcessorCount=1",
                "-Dfile.encoding=UTF-8","-cp",cp.toString(),"org.layerport.v121.ChunkProcess");
        List<String> probe=new ArrayList<>(command);
        probe.add("verify");
        Process check=new ProcessBuilder(probe).redirectErrorStream(true).start();
        if (!check.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)) {
            check.destroyForcibly();
            throw new IOException("Java 25 引擎验证超时");
        }
        String response=IO.utf8(IO.read(check.getInputStream(),65536));
        if (check.exitValue()!=0 || !response.contains("LP25 VERIFIED"))
            throw new IOException("Java 25 引擎验证失败 "+response);
        Main.log("isolated 26.4 engine verified on Java 25: %s",mod.file);
        return command;
    }

    @SuppressWarnings("unchecked")
    void link(RuntimeHost host) throws Exception {
        GameLoader loader = host.loader;
        for (Mod m : modules) loader.transform.addAll(m.classes);
        if (modules.stream().anyMatch(NeoBackport::bytecode))
            loader.transform.add("org.layerport.v121.ArchiveAccess$Pack");
        // Both classes can be initialized before the game's transform pass exists.
        // The FML runtime queries launcher facts for diagnostics, even during startup.
        Class<?> context = Class.forName("org.layerport.v121.LaunchContext",false,loader);
        Method bind = context.getMethod("bindRuntime",byte[].class);
        for (String simple : Arrays.asList("FMLLoader","JarVersionLookupHandler")) {
            String name="net.neoforged.fml.loading."+simple;
            if (loader.loaded(name)) throw new IllegalStateException("运行环境绑定太迟 "+name);
            byte[] binary=loader.read(name);
            byte[] mapped=(byte[])bind.invoke(null,(Object)binary);
            loader.prepared.put(name,mapped);
            loader.transform.add(name);
        }
        Class<?> adapter = Class.forName("org.layerport.v121.Host",true,loader);
        if (adapter.getClassLoader() != loader) throw new IllegalStateException("API bridge isolation failed");
        try {
            adapter.getMethod("platforms",Set.class).invoke(null,adapters);
            Set<String> declarative=new HashSet<>();
            for (Mod m:modules) if ("structures26".equals(m.backport) && !m.hasCode())
                declarative.add(m.id);
            adapter.getMethod("declarative",Set.class).invoke(null,declarative);
            Set<String> forge=new LinkedHashSet<>();
            for (Mod m:modules) if (m.forgeAdapter!=null) forge.add(m.id);
            adapter.getMethod("forge",Set.class).invoke(null,forge);
            if (workerCommand!=null) adapter.getMethod("chunkEngine",List.class).invoke(null,workerCommand);
            Consumer<Object> starting=server -> Bridge.EVENT_BUS.post(new Bridge.ServerStarting(server));
            adapter.getMethod("starting",Consumer.class).invoke(null,starting);
            Callable<Void> register = () -> { RuntimeHost.registerContent(); return null; };
            Callable<Path> setup = () -> { RuntimeHost.initialize(); return host.packs.serverDir; };
            Consumer<Object> commands = dispatcher -> {
                try { RuntimeHost.commands(dispatcher); }
                catch (Exception e) { throw new IllegalStateException("命令注册失败",e); }
            };
            BiFunction<String,byte[],byte[]> transforms = (BiFunction<String,byte[],byte[]>) adapter
                .getMethod("prepare",Path.class,Path.class,Map.class,Map.class,Callable.class,Callable.class,
                        Supplier.class,Consumer.class,boolean.class)
                .invoke(null,host.options.dir,snapshot(host.game,"minecraft",components.get("resources")),
                        archives,entrypoints,register,setup,(Supplier<Path>)(() -> host.packs.clientDir),commands,host.game.client);
            if (host.game.client) loader.passes.add(new SessionRecipeCodec());
            loader.passes.add(transforms::apply);
            if (requiresPistonOperations) PistonRules.install(loader,modules);
            if (modules.stream().anyMatch(m -> m.templates)) AnchorRules.install(loader);
            loader.transformGame = true;
            if (host.game.client) {
                Set<String> graphics = new LinkedHashSet<>();
                for (Mod mod : modules) graphics.addAll(mod.graphicsServices);
                adapter.getMethod("bootstrapGraphics",Set.class).invoke(null,graphics);
            }
            MixinHost.enable(host,modules);
            if (host.game.client) adapter.getMethod("bindWindow").invoke(null);
            host.plan.report(host.options,"api121-linked");
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("初始化游戏 API 失败", e.getCause());
        }
    }
}
