package io.layerport;

import java.nio.file.*;
import java.util.*;

final class Options {
    final String command, version;
    final Map<String,String> opts = new LinkedHashMap<>();
    final List<String> args = new ArrayList<>();
    final Path self, cache, dir, mods;
    final boolean client;

    Options(String[] tokens, Path self, Path cache) {
        this.self = self;
        this.cache = cache;
        List<String> raw = new ArrayList<>(Arrays.asList(tokens));
        // A launcher can put arguments inherited from vanilla before or after our marker.
        int marker = raw.indexOf("--layerportTarget");
        if (marker >= 0) {
            command = "client";
            raw.remove(marker);
            opts.put("target", raw.remove(marker));
            if (raw.remove("--layerportNeoApi")) opts.put("neo-api","auto");
            if (raw.remove("--layerportPortable")) {
                if (raw.contains("--layerportPortable") || !opts.containsKey("neo-api") || !"1.21.1".equals(opts.get("target")))
                    throw new IllegalArgumentException("整合包启动标记需要 1.21.1 API121");
                opts.put("portable","true");
            }
            args.addAll(raw);
            int gameDir = raw.indexOf("--gameDir");
            if (gameDir >= 0) opts.put("dir", raw.get(gameDir + 1));
        } else {
            command = raw.isEmpty() ? "help" : raw.remove(0);
            while (!raw.isEmpty()) {
                String opt = raw.remove(0);
                if (opt.equals("--")) { args.addAll(raw); break; }
                if (opt.equals("--offline")) { System.setProperty("layerport.offline", "true"); continue; }
                if (opt.equals("--verify-content")) { opts.put("verify-content","true"); continue; }
                if (opt.equals("--portable")) { opts.put("portable","true"); continue; }
                if (!opt.matches("--(target|dir|jar|mods|side|report|classpath|sources|neo-api|client-probe)") || raw.isEmpty())
                    throw new IllegalArgumentException("未知或缺值的选项 " + opt + "，游戏参数请放在 -- 后");
                if (opts.put(opt.substring(2), raw.remove(0)) != null)
                    throw new IllegalArgumentException("重复选项 " + opt);
            }
        }
        version = opts.get("target");
        if (opts.containsKey("portable") && !(marker>=0 || command.startsWith("install-") &&
                "auto".equals(opts.get("neo-api")) && "1.21.1".equals(version)))
            throw new IllegalArgumentException("--portable 仅适用于 1.21.1 API121 整合包安装");
        if (opts.containsKey("client-probe") && !command.equals("verify-client"))
            throw new IllegalArgumentException("--client-probe 仅允许在 verify-client 中显式执行客户端测试代码");
        if (opts.containsKey("verify-content") && (!command.equals("verify-client") || !opts.containsKey("neo-api")))
            throw new IllegalArgumentException("--verify-content 需要 verify-client 和 --neo-api auto");
        if (opts.containsKey("neo-api") && (!"1.21.1".equals(version) ||
                !(command.equals("server") || command.equals("verify-client") || command.equals("client") ||
                  ((command.startsWith("install-") || command.equals("scan") || command.equals("check")) &&
                   "auto".equals(opts.get("neo-api"))))))
            throw new IllegalArgumentException("--neo-api auto 适用于 1.21.1 实例的扫描、静态检查、安装、运行和客户端类验证");
        String side = opts.getOrDefault("side", "server");
        if (!side.equals("client") && !side.equals("server")) throw new IllegalArgumentException("--side client|server");
        client = command.equals("client") || command.equals("verify-client") || command.equals("install-client") ||
                 ((command.equals("scan") || command.equals("check") || command.equals("prepare-api")) && side.equals("client"));
        if (command.equals("client")) {
            int i = args.indexOf("--gameDir");
            if (i != args.lastIndexOf("--gameDir") || i+1 >= args.size() || i < 0 ||
                    args.stream().anyMatch(a -> a.startsWith("--gameDir=") || a.startsWith("--quickPlaySingleplayer")))
                throw new IllegalArgumentException("客户端必须指定一个独立的 --gameDir，不能自动打开存档");
            Path launch = Paths.get(args.get(i+1)).toAbsolutePath().normalize();
            if (opts.containsKey("dir") && !path("dir",null).equals(launch))
                throw new IllegalArgumentException("--dir 与启动器的 --gameDir 不一致");
            if (opts.containsKey("portable")) {
                Path mc=cache.getParent().resolve(".minecraft");
                Path versionHome=mc.resolve("versions").resolve(System.getProperty("layerport.packId"));
                if (!launch.equals(mc) && !launch.equals(versionHome))
                    throw new IllegalArgumentException("整合包需使用本包 .minecraft 或版本隔离目录 "+versionHome);
                launch=versionHome;
                args.set(i+1,launch.toString());
            }
            opts.put("dir",launch.toString());
        }
        dir = path("dir", Paths.get("."));
        mods = path("mods", dir.resolve("mods"));
    }

    Path path(String key, Path fallback) {
        Path p = opts.containsKey(key) ? Paths.get(opts.get(key)) : fallback;
        return p == null ? null : p.toAbsolutePath().normalize();
    }

    String requireVersion() {
        if (version == null) throw new IllegalArgumentException("请传入 --target 游戏版本");
        return version;
    }
}
