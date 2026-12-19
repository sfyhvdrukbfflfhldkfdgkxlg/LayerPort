package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.Pattern;

/** Vanilla is never redistributed or patched on disk. A Mojang bundler is its own dependency lock. */
final class Game {
    static final JsonObject INDEX;
    static {
        try {
            INDEX = JsonParser.parseString(IO.resource("games.json")).getAsJsonObject();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    final String version;
    final Path root;
    final boolean client;
    final int java;
    final List<Path> classpath = new ArrayList<>();
    String main;
    Path gameJar;
    NeoProfile api;

    Game(String version, Path root, boolean client) {
        if (!INDEX.has(version)) throw new IllegalArgumentException("未知游戏版本 " + version + "，请使用 versions 查看目录");
        this.version = version;
        this.root = root;
        this.client = client;
        this.java = INDEX.getAsJsonObject(version).get("java").getAsInt();
    }

    /** These two releases ship with readable names on both sides. Class and data
     * schemas still differ, so this is deliberately not a version comparison. */
    static boolean named26(String id) { return "26.1.2".equals(id) || "26.4".equals(id); }
    boolean named26() { return named26(version); }

    static int javaMajor() {
        String value = System.getProperty("java.specification.version");
        return Integer.parseInt(value.startsWith("1.") ? value.substring(2) : value);
    }

    void checkJava() {
        if (javaMajor() < java || (java == 8 && javaMajor() != 8))
            throw new IllegalArgumentException(version + " 请使用 Java " + java + "，当前为 Java " + javaMajor());
        if (javaMajor() != java) Main.log("WARNING %s 建议使用 Java %d，当前 %d", version, java, javaMajor());
    }

    JsonObject artifact(String name) {
        JsonObject files = INDEX.getAsJsonObject(version).getAsJsonObject("files");
        if (!files.has(name)) throw new IllegalArgumentException(version + " 没有发布 " + name);
        return files.getAsJsonObject(name);
    }

    Path file(String name) throws IOException {
        JsonObject a = artifact(name);
        return IO.download(root.resolve("game").resolve(version).resolve(name), a.get("sha256").getAsString(),
                a.get("url").getAsString(), a.get("size").getAsLong());
    }

    void server(Path local) throws IOException {
        Path jar;
        if (local == null) jar = file("server.jar");
        else {
            if (!IO.valid(local, artifact("server.jar").get("sha256").getAsString()))
                throw new IOException("服务端 JAR 与 Mojang 正式版 " + version + " 的哈希不一致 " + local);
            jar = local;
        }
        if (java == 8) {
            Path config = file("log4j.xml");
            // These server jars register QueueLogAppender by package scanning. The hardened
            // Mojang override omits that one attribute. Preserve the filters and layouts.
            if (version.equals("1.7.10")) {
                // li.run is the server's shutdown thread. Stop this old Log4j context at
                // its tail, avoiding concurrent closure during the final world save.
                String xml = IO.utf8(Files.readAllBytes(config)).replace("<Configuration status=",
                        "<Configuration shutdownHook=\"disable\" status=");
                config = config.resolveSibling("server-log4j.xml");
                IO.write(config, xml);
            } else {
                String xml = IO.utf8(Files.readAllBytes(config)).replace("<Configuration status=\"WARN\">",
                        "<Configuration status=\"WARN\" packages=\"com.mojang.util\">");
                config = config.resolveSibling("server-log4j.xml");
                IO.write(config, xml);
            }
            System.setProperty("log4j.configurationFile", config.toUri().toASCIIString());
            System.setProperty("log4j2.formatMsgNoLookups", "true");
        }
        try (JarFile jf = new JarFile(jar.toFile())) {
            if (jf.getEntry("META-INF/versions.list") == null) {
                main = jf.getManifest().getMainAttributes().getValue("Main-Class");
                classpath.add(jar);
            } else {
                main = IO.text(jf, "META-INF/main-class").trim();
                extract(jf, "versions");
                if (classpath.size() != 1) throw new IOException("Ambiguous game jar in " + jar);
                extract(jf, "libraries");
            }
        }
        gameJar = classpath.get(0);
    }

    private void extract(JarFile jar, String kind) throws IOException {
        String list = IO.text(jar, "META-INF/" + kind + ".list");
        for (String line : list.split("\\r?\\n")) {
            if (line.trim().isEmpty()) continue;
            String[] v = line.split("\t");
            if (v.length != 3 || !v[0].matches("[0-9a-f]{64}")) throw new IOException("Invalid " + kind + ".list");
            Path to = IO.safe(root.resolve("bundler").resolve(kind), v[2]);
            if (!IO.valid(to, v[0])) {
                JarEntry ent = jar.getJarEntry("META-INF/" + kind + "/" + v[2]);
                if (ent == null) throw new IOException("Missing bundled library " + v[2]);
                IO.store(to, v[0], jar.getInputStream(ent), IO.NESTED_LIMIT);
            }
            classpath.add(to);
        }
    }

    void client(Path self, String cp) throws IOException {
        main = "net.minecraft.client.main.Main";
        JsonObject info = artifact("client.jar");
        for (String part : cp.split(Pattern.quote(File.pathSeparator))) {
            Path p = Paths.get(part).toAbsolutePath().normalize();
            if (!Files.isRegularFile(p) || Files.isSameFile(p, self)) continue;
            if (Files.size(p) == info.get("size").getAsLong() && IO.valid(p, info.get("sha256").getAsString())) {
                gameJar = p;
                classpath.add(0, p);
            } else classpath.add(p);
        }
        if (gameJar == null) throw new IOException("启动器类路径中没有经校验的原版客户端 " + version + "，请先安装对应原版");
    }

    static List<String> versions() {
        return new ArrayList<>(INDEX.keySet());
    }
}
