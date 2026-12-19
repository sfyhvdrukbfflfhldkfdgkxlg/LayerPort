package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class Install {
    private static void create(Path p, byte[] contents) throws IOException {
        Files.createDirectories(p.getParent());
        if (Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            if (IO.valid(p, IO.hash(contents))) return;
            throw new FileAlreadyExistsException("已存在不同文件，安装器不会覆盖 " + p);
        }
        Files.write(p, contents, StandardOpenOption.CREATE_NEW);
    }

    static void run(Options opt, Game game) throws IOException {
        if (!opt.opts.containsKey("dir")) throw new IllegalArgumentException("请通过 --dir 指定安装目录");
        String ver = IO.resource("layerport.version");
        byte[] binary = Files.readAllBytes(opt.self);
        boolean named = opt.opts.containsKey("neo-api");
        boolean portable = opt.opts.containsKey("portable");
        if (named && Install.class.getResource("/layerport-api121.jar") == null)
            throw new IOException("此构建未包含 1.21.1 游戏 API 适配器，请使用带 --neo-api 编译的发行包");
        if (game.client) {
            String id = game.version + "-LayerPort-" + ver + (named ? "-API121" : "");
            String rel = "io/layerport/layerport/" + ver + "/layerport-" + ver + ".jar";
            Path library = opt.dir.resolve("libraries").resolve(rel);
            Path profile = opt.dir.resolve("versions").resolve(id).resolve(id + ".json");
            JsonObject info = Game.INDEX.getAsJsonObject(game.version);
            JsonObject root = new JsonObject();
            root.addProperty("id", id);
            root.addProperty("inheritsFrom", game.version);
            root.addProperty("type", "release");
            root.addProperty("mainClass", "io.layerport.boot.Boot");
            root.addProperty("time", info.get("released").getAsString());
            root.addProperty("releaseTime", info.get("released").getAsString());
            if (info.has("legacyArgs")) {
                root.addProperty("minecraftArguments", info.get("legacyArgs").getAsString() + " --layerportTarget " + game.version);
            } else {
                JsonObject arguments = new JsonObject();
                JsonArray args = new JsonArray();
                if (named) args.add("--layerportNeoApi");
                if (portable) args.add("--layerportPortable");
                args.add("--layerportTarget");
                args.add(game.version);
                arguments.add("game", args);
                root.add("arguments", arguments);
            }
            JsonArray libraries = new JsonArray();
            JsonObject mod = new JsonObject();
            mod.addProperty("name", "io.layerport:layerport:" + ver);
            libraries.add(mod);
            root.add("libraries", libraries);
            create(library, binary);
            create(profile, (IO.JSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8));
            Main.log("已安装 %s。启动器中创建独立游戏目录并选择此版本，沿用启动器的原版登录流程。", id);
        } else {
            Files.createDirectories(opt.dir.resolve("mods"));
            String file = "layerport-" + ver + ".jar";
            String cmd = "java -jar " + file + " server --target " + game.version +
                (named ? " --neo-api auto" : "") + " -- nogui";
            String bat = "@echo off\r\ncd /d \"%~dp0\" || exit /b 1\r\n" + cmd + " %*\r\n";
            if (portable) {
                // cmd resolves a relative %0 again after cd. Use the new working
                // directory for all paths, including when started by another .cmd.
                bat="@echo off\r\nsetlocal DisableDelayedExpansion\r\ncd /d \"%~dp0\" || exit /b 1\r\n"+
                    "\"..\\runtime\\21\\bin\\java.exe\" -Xms384m -Xmx3072m \"-Dlayerport.cache=..\\cache\" "+
                    "\"-Dlayerport.java25=%CD%\\..\\runtime\\25\" -Dfile.encoding=UTF-8 -Dlayerport.offline=true"+
                    cmd.substring(4)+"\r\nif errorlevel 1 (\r\n  if /i not \"%~1\"==\"--no-pause\" pause\r\n  exit /b 1\r\n)\r\n";
            }
            String sh = "#!/bin/sh\nset -eu\ncd \"$(dirname \"$0\")\"\nexec " + cmd + " \"$@\"\n";
            create(opt.dir.resolve(file), binary);
            create(opt.dir.resolve("start-layerport.cmd"), bat.getBytes(StandardCharsets.US_ASCII));
            create(opt.dir.resolve("start-layerport.sh"), sh.getBytes(StandardCharsets.US_ASCII));
            Main.log("安装到 %s。使用 Java %d，启动脚本不会代替你同意 EULA。", opt.dir, game.java);
            if (named) Main.log("已选择 1.21.1 游戏补丁和 NeoForge 21.1.268 API，首次启动将下载并在本机生成运行环境。");
        }
    }

    static void guardClient(Options opt, Game game, String modDigest) throws IOException {
        Path saves = opt.dir.resolve("saves");
        Path guard = opt.dir.resolve(".layerport/client-worlds.lock");
        String identity = "client\n" + game.version + "\n" + modDigest + "\n";
        if (Files.isSymbolicLink(saves) || (Files.exists(saves) && (!Files.isDirectory(saves) ||
                !saves.toRealPath().getParent().equals(opt.dir.toRealPath()))))
            throw new IOException("请使用无目录链接的独立客户端测试实例 " + saves);
        if (Files.isDirectory(saves)) {
            try (DirectoryStream<Path> worlds = Files.newDirectoryStream(saves)) {
                for (Path world : worlds) {
                    if (!IO.valid(guard, IO.hash(identity)) || Files.isSymbolicLink(world) ||
                            !world.toRealPath().getParent().equals(saves.toRealPath()))
                        throw new IOException("客户端已有存档，或模组列表/游戏版本已改变，请使用新游戏目录 " + saves);
                }
            }
        }
        if (!IO.valid(guard,IO.hash(identity))) IO.write(guard,identity);
    }

    static void guardServer(Options opt, Game game, String modDigest) throws IOException {
        if (!Files.isSameFile(opt.dir, Paths.get(".")))
            throw new IOException("请在独立服务端目录中启动，--dir 不能重定向服务端工作目录");
        Properties props = new Properties();
        Path settings = opt.dir.resolve("server.properties");
        if (Files.isRegularFile(settings)) {
            try (InputStream in = Files.newInputStream(settings)) { props.load(in); }
        }
        String level = props.getProperty("level-name", "world");
        for (String arg : opt.args) {
            if (!arg.equals("nogui") && !arg.equals("--nogui") && !arg.equals("--initSettings"))
                throw new IOException("服务端仅接受 nogui 或 --initSettings，世界及端口通过隔离目录中的 server.properties 配置");
        }
        if (!level.matches("[\\p{L}\\p{N}_. -]+") || level.endsWith(".") || !level.equals(level.trim()))
            throw new IOException("level-name 必须是隔离实例中的单一目录名");
        Path world = opt.dir.resolve(level);
        Path guard = opt.dir.resolve(".layerport/worlds").resolve(IO.hash(level) + ".lock");
        String value = game.version + "\n" + modDigest + "\n";
        if (Files.isSymbolicLink(world) || (Files.exists(world) &&
                (!IO.valid(guard, IO.hash(value)) || !world.toRealPath().getParent().equals(opt.dir.toRealPath()))))
            throw new IOException("检测到非本实例创建的世界或模组集合已变化。请换用新测试目录，原存档未修改 " + world);
        if (!Files.exists(world)) IO.write(guard, value);
        if (!Files.exists(settings)) {
            Files.write(settings, ("server-ip=127.0.0.1\nonline-mode=true\nserver-port=25565\n")
                .getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
        } else if (game.java == 8 && !"127.0.0.1".equals(props.getProperty("server-ip")))
            throw new IOException("旧版测试服务端仅允许 server-ip=127.0.0.1");
    }
}
