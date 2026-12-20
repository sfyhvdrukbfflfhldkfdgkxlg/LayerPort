package io.layerport;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Game libraries have their own namespace. Loader dependencies never replace the game's Gson or Guava. */
final class GameLoader extends URLClassLoader {
    static { registerAsParallelCapable(); }
    private final ClassLoader core = GameLoader.class.getClassLoader();
    final Set<String> transform = new HashSet<>();
    final Map<String,String> widened = new HashMap<>();
    String widenedMethod(String owner, String name, String desc) {
        if (widened.isEmpty()) return name;
        return widened.getOrDefault(owner + "." + name + desc, name);
    }
    private final Set<String> libraries = new LinkedHashSet<>();
    final Map<String,byte[]> prepared = new HashMap<>();
    private final Map<String,byte[]> engines = new HashMap<>();
    void engine(String name,byte[] content) throws IOException {
        String path=name.replace('.','/')+".class";
        if (findResource(path)!=null || engines.containsKey(name) || prepared.containsKey(name))
            throw new IOException("Ambiguous engine class "+name);
        engines.put(name,content);
        prepared.put(name,content);
    }
    final Map<String,byte[]> resources = new HashMap<>();
    final List<Pass> passes = new ArrayList<>();
    final AtomicInteger classes = new AtomicInteger(), changes = new AtomicInteger();
    final AtomicLong nanos = new AtomicLong();
    volatile boolean transformGame;
    boolean archiveVersioning;
    volatile org.spongepowered.asm.mixin.transformer.IMixinTransformer mixin;
    final Set<String> invalid = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    interface Pass {
        byte[] apply(String binaryName, byte[] bytes) throws Exception;
    }

    GameLoader(List<Path> cp) throws IOException {
        super(new URL[0], ClassLoader.getSystemClassLoader().getParent());
        for (Path path : cp) addURL(path.toUri().toURL());
    }

    boolean loaded(String name) { return findLoadedClass(name) != null; }

    void library(Game game, String coordinate) throws IOException {
        if (libraries.contains(coordinate)) return;
        com.google.gson.JsonObject entry = com.google.gson.JsonParser.parseString(IO.resource("runtime-libraries.json"))
            .getAsJsonObject().getAsJsonObject(coordinate);
        if (entry == null) throw new IOException("未锁定的运行库 " + coordinate);
        Path jar = IO.download(game.root.resolve("libraries").resolve(entry.get("file").getAsString()),
            entry.get("sha256").getAsString(), entry.get("url").getAsString(), entry.get("size").getAsLong());
        addURL(jar.toUri().toURL());
        libraries.add(coordinate);
        Main.log("runtime library %s", coordinate);
    }

    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (archiveVersioning && name.startsWith("org.apache.maven.artifact.versioning.")) return core.loadClass(name);
        if (name.startsWith("org.spongepowered.asm.synthetic.") ||
                name.startsWith("com.llamalad7.mixinextras.platform.")) return super.loadClass(name, resolve);
        if (name.startsWith("io.layerport.") || name.startsWith("org.objectweb.asm.") ||
                name.startsWith("org.spongepowered.asm.") || name.startsWith("org.spongepowered.include.") ||
                name.startsWith("com.llamalad7.mixinextras.")) return core.loadClass(name);
        return super.loadClass(name, resolve);
    }

    private boolean gameType(String name) {
        return name.startsWith("net.minecraft.") || name.startsWith("com.mojang.blaze3d.") || name.indexOf('.') < 0;
    }

    byte[] read(String internalName) throws IOException, ClassNotFoundException {
        byte[] ready = prepared.get(internalName.replace('/', '.'));
        if (ready != null) return ready;
        String resource = internalName.replace('.', '/') + ".class";
        InputStream input = getResourceAsStream(resource);
        if (input == null) input = core.getResourceAsStream(resource);
        if (input == null) throw new ClassNotFoundException(internalName);
        return IO.read(input, IO.CLASS_LIMIT);
    }

    @Override public InputStream getResourceAsStream(String name) {
        byte[] cached = resources.get(name);
        if (cached != null) return new ByteArrayInputStream(cached);
        if (name.endsWith(".class")) {
            byte[] cls = prepared.get(name.substring(0, name.length() - 6).replace('/', '.'));
            if (cls != null) return new ByteArrayInputStream(cls);
        }
        return super.getResourceAsStream(name);
    }

    @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (invalid.contains(name)) throw new ClassNotFoundException("Illegal direct Mixin class reference " + name);
        byte[] engine=engines.get(name);
        if (engine!=null) {
            ensurePackage(name.substring(0,name.lastIndexOf('.')));
            if (name.equals(EngineAdapters.ARCHIVES+"$Pack") && mixin!=null)
                engine=Objects.requireNonNull(mixin.transformClass(
                        org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment(),name,engine));
            return defineClass(name,engine,0,engine.length,GameLoader.class.getProtectionDomain().getCodeSource());
        }
        boolean minecraft = gameType(name);
        // A signed vanilla package cannot mix the URLClassLoader path with classes defined
        // from modified bytes. Treat the whole verified game namespace consistently. Retain
        // the original URL but never attribute a Mojang signature to transformed bytecode.
        if (!transform.contains(name) && !minecraft && mixin == null) return super.findClass(name);
        URL url = findResource(name.replace('.', '/') + ".class");
        if (url == null) {
            if (mixin != null && (minecraft || name.contains("$") || name.startsWith("org.spongepowered.asm.synthetic."))) {
                byte[] generated = mixin.generateClass(org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment(), name);
                if (generated != null) return defineClass(name, generated, 0, generated.length);
            }
            throw new ClassNotFoundException(name);
        }
        if (!transform.contains(name) && !minecraft) return super.findClass(name);
        try {
            URLConnection conn = url.openConnection();
            URL source = conn instanceof JarURLConnection ? ((JarURLConnection)conn).getJarFileURL() : url;
            byte[] bytes = prepared.get(name);
            byte[] original = null;
            if (bytes == null) {
                long length = conn.getContentLengthLong();
                bytes = IO.sized(conn.getInputStream(), length, IO.CLASS_LIMIT);
                original = bytes;
            }
            int dot = name.lastIndexOf('.');
            if (dot > 0) ensurePackage(name.substring(0, dot));
            if (transformGame || transform.contains(name)) {
                long start = System.nanoTime();
                for (Pass pass : passes) {
                    try {
                        bytes = Objects.requireNonNull(pass.apply(name, bytes), "Null transform " + name);
                    } catch (Exception | org.spongepowered.asm.mixin.throwables.MixinError | LinkageError ex) {
                        // Late class loads may happen inside a command. The game
                        // reports only a generic command failure to the console.
                        Main.log("FAILED transform %s in %s: %s",name,pass.getClass().getName(),ex);
                        if (ex.getCause()!=null) Main.log("Transform cause: %s",ex.getCause());
                        throw ex;
                    }
                }
                nanos.addAndGet(System.nanoTime() - start);
                classes.incrementAndGet();
                if (bytes != original) changes.incrementAndGet();
            }
            return defineClass(name, bytes, 0, bytes.length, new CodeSource(source, (Certificate[]) null));
        } catch (Exception ex) {
            throw new IllegalStateException("转换失败 " + name + " (" + url + ")", ex);
        }
    }

    private synchronized void ensurePackage(String name) {
        if (getPackage(name) == null) definePackage(name, null, null, null, null, null, null, null);
    }
}
