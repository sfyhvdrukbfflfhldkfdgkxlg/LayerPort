package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;

/** Local assembly of the 1.21.1 API. Run the five processor tools against digest-locked inputs. */
final class NeoSetup {
    static JsonObject profile(boolean client) throws IOException {
        JsonObject lock = JsonParser.parseString(IO.resource("neo-api-1.21.1.json")).getAsJsonObject();
        if (client) {
            JsonObject side = JsonParser.parseString(IO.resource("neo-client-1.21.1.json")).getAsJsonObject();
            side.getAsJsonObject("overrides").entrySet().forEach(e -> lock.add(e.getKey(),e.getValue()));
        }
        return lock;
    }

    private static String resolve(Game game, String path) {
        if (!game.client) return path;
        return path.replace("libraries/net/minecraft/server/", "libraries/net/minecraft/client/")
            .replace("/server-1.21.1-", "/client-1.21.1-")
            .replace("neoforge-21.1.268-server.jar","neoforge-21.1.268-client.jar")
            .replace("tools/server.lzma","tools/client.lzma");
    }
    private static Path target(Path dir, JsonObject item) throws IOException {
        return IO.safe(dir,item.get("file").getAsString());
    }

    private static boolean ready(JsonObject profile, Path dir) throws IOException {
        for (JsonElement value : profile.asMap().values()) {
            JsonObject item = value.getAsJsonObject();
            if (!IO.valid(target(dir,item), item.get("sha256").getAsString())) return false;
        }
        return true;
    }

    static Path prepare(Game game) throws Exception {
        if (!game.version.equals("1.21.1") || Game.javaMajor() != 21)
            throw new IllegalArgumentException("21.1.268 游戏 API 生成器需使用 Java 21 和 1.21.1");
        Path dir = game.root.resolve("profiles/neo-21.1.268"+(game.client ? "-client" : "")).toAbsolutePath().normalize();
        JsonObject profile = profile(game.client);
        Files.createDirectories(dir);
        try (FileChannel mutex = FileChannel.open(dir.resolve("build.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                FileLock held = mutex.lock()) {
            if (ready(profile,dir)) return dir;
            JsonObject recipe = JsonParser.parseString(IO.resource("neo-tools-1.21.1.json")).getAsJsonObject();
            if (game.client) {
                JsonObject side = JsonParser.parseString(IO.resource("neo-client-1.21.1.json")).getAsJsonObject();
                for (JsonElement value : side.getAsJsonArray("dependencies")) {
                    JsonObject item = value.getAsJsonObject();
                    Path local = target(dir,item);
                    String hash = item.get("sha256").getAsString();
                    for (Path file : game.classpath) {
                        if (file.getFileName().equals(local.getFileName()) && IO.valid(file,hash)) {
                            copy(file,local);
                            break;
                        }
                    }
                    if (!IO.valid(local,hash)) recipe.getAsJsonArray("dependencies").add(item);
                }
            }
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                List<Future<Path>> pending = new ArrayList<>();
                for (JsonElement dep : recipe.getAsJsonArray("dependencies")) {
                    JsonObject item = dep.getAsJsonObject();
                    pending.add(pool.submit(() -> IO.download(target(dir,item),item.get("sha256").getAsString(),
                                  item.get("url").getAsString(),item.get("size").getAsLong())));
                }
                for (Future<Path> p : pending) p.get();
            } finally {
                pool.shutdownNow();
                if (!pool.awaitTermination(65,TimeUnit.SECONDS)) throw new IOException("依赖下载超时");
            }
            if (!game.client) for (JsonElement file : recipe.getAsJsonArray("extract")) {
                String relative = file.getAsString();
                copy(IO.safe(game.root.resolve("bundler"),relative),IO.safe(dir,relative));
            }
            String side = game.client ? "client" : "server";
            copy(game.gameJar,IO.safe(dir,resolve(game,recipe.get("unpacked").getAsString())));
            copy(game.file(side+"_mappings.txt"),IO.safe(dir,resolve(game,recipe.get("mappings").getAsString())));
            try (JarFile installer = new JarFile(dir.resolve("installer.jar").toFile())) {
                IO.write(dir.resolve("tools/"+side+".lzma"),IO.entry(installer,"data/"+side+".lzma",IO.NESTED_LIMIT));
            }
            int index=0;
            for (JsonElement stage : recipe.getAsJsonArray("tasks")) {
                JsonObject task = stage.getAsJsonObject();
                List<String> cp = new ArrayList<>();
                for (JsonElement path : task.getAsJsonArray("cp")) {
                    String rel = path.getAsString();
                    IO.safe(dir,rel);
                    cp.add(rel);
                }
                String main = task.get("main").getAsString();
                List<String> cmd = new ArrayList<>(Arrays.asList(
                    Paths.get(System.getProperty("java.home"),"bin","java").toString(),
                    "-Djava.awt.headless=true","-Dfile.encoding=UTF-8","-Xmx768m","-XX:ActiveProcessorCount=2",
                    "-cp",String.join(File.pathSeparator,cp),main));
                for (JsonElement arg : task.getAsJsonArray("args")) cmd.add(resolve(game,arg.getAsString()));
                Path log = dir.resolve("processor-" + (++index) + ".log");
                Main.log("API 1.21.1 %d/5 %s",index,main);
                Process run = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile()).start();
                try {
                    if (!run.waitFor(10,TimeUnit.MINUTES)) throw new IOException("处理器超时 " + log);
                    if (run.exitValue()!=0) throw new IOException("处理器失败 " + log);
                } finally {
                    if (run.isAlive()) run.destroyForcibly().waitFor();
                }
            }
            for (Map.Entry<String,JsonElement> row : profile.entrySet()) {
                JsonObject item=row.getValue().getAsJsonObject();
                Path file=target(dir,item);
                if (!IO.valid(file,item.get("sha256").getAsString()))
                    throw new IOException("API 组装的文件不匹配 " + file + " " + (Files.exists(file) ? IO.hash(file) : "missing"));
            }
            Main.log("API ready %s",dir);
            return dir;
        }
    }

    private static void copy(Path source, Path dest) throws IOException {
        String digest=IO.hash(source);
        if (!IO.valid(dest,digest)) IO.store(dest,digest,Files.newInputStream(source),IO.NESTED_LIMIT);
    }
}
