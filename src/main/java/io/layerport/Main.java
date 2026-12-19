package io.layerport;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

public final class Main {
    private static final PrintStream LOG = System.err;
    static final long started = System.nanoTime();
    static void log(String format, Object... args) {
        LOG.println("[LayerPort] " + String.format(Locale.ROOT, format, args));
    }

    static long ms(long time) { return (System.nanoTime() - time) / 1000000; }

    public static void run(String[] args, Path self, Path cache) throws Throwable {
        try {
            dispatch(new Options(args, self, cache));
        } catch (Throwable problem) {
            log("FAILED %s", problem.toString());
            throw problem;
        }
    }

    private static void dispatch(Options opt) throws Throwable {
        log("%s Java %d | %s", IO.resource("layerport.version"), Game.javaMajor(), opt.command);
        switch (opt.command) {
        case "versions":
            for (String v : Game.versions()) {
                Game game = new Game(v, opt.cache, false);
                log("%-7s Java %-2d  %s", v, game.java, Game.INDEX.getAsJsonObject(v).get("released").getAsString());
            }
            return;
        case "help": case "-h": case "--help":
            log("java -jar layerport.jar versions");
            log("  install-server|install-client --target VERSION --dir DIR");
            log("  install-server|install-client --target 1.21.1 --dir DIR --neo-api auto   (Create 6, experimental)");
            log("  scan|check --target VERSION [--mods DIR] [--side server|client] [--report FILE] [--neo-api auto]");
            log("  prepare|server --target VERSION [--jar VANILLA] [--mods DIR] [--offline] [-- nogui]");
            log("  prepare-api --target 1.21.1 | server --target 1.21.1 --neo-api auto -- nogui");
            log("  prepare-api --target 1.21.1 --side client --classpath VANILLA_CP");
            log("  client --target VERSION --classpath VANILLA_CP -- <launcher arguments>");
            log("  verify-client --target VERSION --classpath VANILLA_CP [--mods DIR] [--neo-api auto --verify-content]");
            log("原版文件仅从官方源获取。只在独立测试目录运行，模组拥有当前用户的代码执行权限。");
            return;
        case "prepare-api": case "scan": case "check": case "verify-client": case "server": case "client": case "prepare": case "install-client": case "install-server":
            break;
        default: throw new IllegalArgumentException("未知命令 " + opt.command);
        }
        final Game game = new Game(opt.requireVersion(), opt.cache, opt.client);
        if (opt.command.startsWith("install-")) { Install.run(opt, game); return; }
        if (opt.command.equals("scan")) { Plan.scan(opt, game); return; }
        boolean checking = opt.command.equals("check");
        if (!opt.command.equals("prepare") && (!checking || opt.opts.containsKey("neo-api"))) game.checkJava();
        if (game.client && checking) game.client(opt.self, game.file("client.jar").toString());
        else if (game.client) game.client(opt.self, opt.opts.getOrDefault("classpath", System.getProperty("java.class.path")));
        else game.server(opt.path("jar", null));
        log("verified %s %s, %d classpath entries, %d ms", game.version, game.main, game.classpath.size(), ms(started));
        if (opt.command.equals("prepare")) return;
        if (opt.command.equals("prepare-api")) {
            log("1.21.1 API prepared %s", NeoSetup.prepare(game));
            return;
        }
        Plan plan = Plan.scan(opt, game);
        if (opt.opts.containsKey("neo-api")) {
            game.api = new NeoProfile(game, opt, plan);
            plan.digest = IO.hash("LayerPort/neo-api-21.1.268/" + plan.digest);
        }
        if (!game.client && !checking) Install.guardServer(opt, game, plan.digest);
        if (opt.command.equals("client")) Install.guardClient(opt, game, plan.digest);
        RuntimeHost host = new RuntimeHost(game, plan);
        host.link(opt);
        if (checking) {
            host.loader.close();
            log("静态检查完成，未执行模组入口或 Mixin 插件，未启动游戏。");
            if (game.api!=null) log("21.1 API 原生模块仅校验依赖、资源和归档。下行转换模块额外预链接映射后的接口。");
            return;
        }
        if (opt.command.equals("verify-client")) {
            ClientVerifier.run(host);
            return;
        }
        final GameLoader loader = host.loader;
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
            log("exit after %d ms, inspected=%d modified=%d transform=%.2f ms", ms(started),
                loader.classes.get(), loader.changes.get(), loader.nanos.get() / 1e6), "LayerPort statistics"));
        try {
            Class<?> type = Class.forName(game.main, true, loader);
            if (type.getClassLoader() != loader) throw new IllegalStateException("Game isolation failed");
            log("launch %s in %d ms", game.main, ms(started));
            type.getMethod("main", String[].class).invoke(null, (Object)opt.args.toArray(new String[0]));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
