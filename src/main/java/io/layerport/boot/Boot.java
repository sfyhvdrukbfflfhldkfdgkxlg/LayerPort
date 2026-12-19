package io.layerport.boot;

import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;

/** Stays on the launcher's class path. No game, plugin or third-party classes are linked here. */
public final class Boot {
    private static final class Core extends URLClassLoader {
        Core(URL[] dependencies) { super(dependencies, ClassLoader.getSystemClassLoader().getParent()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (!name.equals("org.spongepowered.asm.mixin.transformer.MixinTargetContext")) return super.findClass(name);
            URL resource = findResource(name.replace('.','/') + ".class");
            if (resource == null) throw new ClassNotFoundException(name);
            try {
                JarURLConnection lib = (JarURLConnection) resource.openConnection();
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                try (InputStream input = lib.getInputStream()) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = input.read(buffer)) != -1;) data.write(buffer,0,n);
                }
                byte[] adapted = (byte[])loadClass("io.layerport.MixinArrays").getMethod("adapt", byte[].class)
                    .invoke(null, (Object)data.toByteArray());
                return defineClass(name, adapted, 0, adapted.length, new CodeSource(lib.getJarFileURL(), lib.getCertificates()));
            } catch (ReflectiveOperationException | IOException ex) {
                throw new ClassNotFoundException("Failed to adapt pinned Mixin array handling", ex);
            }
        }
    }

    private static String hash(Path file) throws IOException, NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[32768];
            for (int n; (n = in.read(buf)) >= 0;) md.update(buf, 0, n);
        }
        StringBuilder s = new StringBuilder();
        for (byte b : md.digest()) s.append(String.format(Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }

    private static URL[] libraries(Path self, Path cache, boolean named121) throws Exception {
        List<URL> libs = new ArrayList<>();
        Files.createDirectories(cache);
        try (JarFile jar = new JarFile(self.toFile());
             BufferedReader br = new BufferedReader(new InputStreamReader(
                 jar.getInputStream(jar.getJarEntry("lib/index")), StandardCharsets.US_ASCII))) {
            for (String line; (line = br.readLine()) != null;) {
                String[] pair = line.split(" ", 2);
                if (pair.length != 2 || !pair[0].matches("[0-9a-f]{64}") || !pair[1].matches("[a-zA-Z0-9.+_-]+\\.jar"))
                    throw new IOException("Malformed runtime index");
                if (pair[1].startsWith("sponge-mixin-") &&
                    pair[1].startsWith("sponge-mixin-0.16.4+") != named121) continue;
                if (pair[1].startsWith("layerport-spi-") &&
                    pair[1].equals("layerport-spi-121.jar") != named121) continue;
                Path file = cache.resolve(pair[0] + ".jar");
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !hash(file).equals(pair[0])) {
                    Path tmp = Files.createTempFile(cache, "runtime-", ".tmp");
                    try (InputStream source = jar.getInputStream(jar.getJarEntry("lib/" + pair[1]))) {
                        Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING);
                        if (!hash(tmp).equals(pair[0])) throw new IOException("Invalid embedded library " + pair[1]);
                        try {
                            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        } catch (FileAlreadyExistsException e) {
                            if (!hash(file).equals(pair[0])) throw e;
                        } catch (AtomicMoveNotSupportedException e) {
                            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                        }
                    } finally {
                        Files.deleteIfExists(tmp);
                    }
                }
                libs.add(file.toUri().toURL());
            }
        }
        return libs.toArray(new URL[0]);
    }

    public static void main(String[] args) throws Throwable {
        Path self = Paths.get(Boot.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
        Path cache = Paths.get(System.getProperty("layerport.cache", ".layerport/cache")).toAbsolutePath().normalize();
        List<String> options = Arrays.asList(args);
        if (options.contains("--layerportPortable") && options.contains("--layerportTarget")) {
            // The installer creates a separate instance with a single mod
            // directory, independent of the launcher's isolation preference.
            String build=Boot.class.getPackage().getImplementationVersion();
            String id="1.21.1-LayerPort-"+build+"-API121";
            Path mc=self.getParent();
            for (int i=0;i<5 && mc!=null;i++) mc=mc.getParent();
            if (mc==null || !mc.getFileName().toString().equals(".minecraft")
                    || !self.equals(mc.resolve("libraries/io/layerport/layerport/"+build+"/layerport-"+build+".jar"))
                    || !Files.isRegularFile(mc.resolve("versions/"+id+"/"+id+".json"))
                    || !Files.isRegularFile(mc.getParent().resolve("Gearwork.json")))
                throw new IOException("请使用本整合包安装器生成的独立实例目录");
            Path root=mc.getParent();
            cache=root.resolve("cache");
            System.setProperty("layerport.packId",id);
            System.setProperty("layerport.java25",root.resolve("runtime/25").toString());
        }
        boolean named121 = (options.contains("--layerportTarget") && options.contains("--layerportNeoApi"))
            || (args.length > 0 && (args[0].equals("server") || args[0].equals("client") || args[0].equals("verify-client")) &&
                options.contains("--neo-api"));
        URL[] cp = libraries(self, cache.resolve("runtime"),named121);
        // Use the unmodified Mixin release shipped with this game API for its named namespace.
        URLClassLoader core = named121 ? new URLClassLoader(cp, ClassLoader.getSystemClassLoader().getParent()) : new Core(cp);
        Thread.currentThread().setContextClassLoader(core);
        // Keep the loader open. The dedicated server's main() returns before its shutdown hooks.
        try {
            Class.forName("io.layerport.Main", true, core)
                .getMethod("run", String[].class, Path.class, Path.class).invoke(null, args, self, cache);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
