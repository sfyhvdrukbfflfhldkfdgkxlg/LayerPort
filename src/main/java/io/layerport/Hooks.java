package io.layerport;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Small versioned host surface. Fail if a selector stops matching exactly one host routine. */
final class Hooks implements GameLoader.Pass, Opcodes {
    private final String bootstrap, init, folder, load, commands;
    private final String server;
    private final boolean orderedLogging;
    private static final String TARGET = "io/layerport/RuntimeHost";

    Hooks(Game game, GameLoader loader) {
        server="26.4".equals(game.version) ? "net.minecraft.server.MinecraftServer" : null;
        if (server!=null) loader.transform.add(server);
        orderedLogging = game.version.equals("1.7.10") && !game.client;
        if (orderedLogging) loader.transform.add("li");
        String[] names;
        switch (game.version) {
        case "1.7.10": names = new String[]{"kl", "b", "", "", ""}; break;
        case "1.12.2": names = new String[]{"ni", "c", "", "", ""}; break;
        case "1.16.5": names = new String[]{"vm", "a", "abt", "a", "dc"}; break;
        case "1.18.2": names = new String[]{"yv", "a", "afk", "a", "dn"}; break;
        case "1.19.2": names = new String[]{"abd", "a", "ahv", "a", "ds"}; break;
        case "1.20.1": names = new String[]{"acs", "a", "akf", "a", "dt"}; break;
        case "1.21.1": names = new String[]{"akt", "a", "atk", "loadPacks", "eu"}; break;
        case "26.4": names = new String[]{"net.minecraft.server.Bootstrap", "bootStrap",
            "net.minecraft.server.packs.repository.FolderRepositorySource", "loadPacks", "net.minecraft.commands.Commands"}; break;
        default: throw new IllegalArgumentException("Unbound target " + game.version);
        }
        bootstrap = names[0]; init = names[1]; folder = names[2]; load = names[3]; commands = names[4];
        loader.transform.add(bootstrap);
        if (!folder.isEmpty()) loader.transform.add(folder);
        if (!commands.isEmpty()) loader.transform.add(commands);
    }

    private static MethodInsnNode call(String name, String descriptor) {
        return new MethodInsnNode(INVOKESTATIC, TARGET, name, descriptor, false);
    }

    @Override public byte[] apply(String name, byte[] bytes) {
        boolean shutdown = orderedLogging && name.equals("li");
        if (!shutdown && !name.equals(bootstrap) && !name.equals(folder) && !name.equals(commands) && !name.equals(server)) return bytes;
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        int matched = 0;
        int ordering=0;
        int wireGuards=0;
        boolean classic=name.equals(server) && RuntimeHost.instance!=null && RuntimeHost.instance.classicWires;
        boolean discover=name.equals(server) && RuntimeHost.instance!=null && RuntimeHost.instance.archivePacks;
        for (MethodNode m : node.methods) {
            if (classic && m.name.equals("loadLevel") && m.desc.equals("()V") && (m.access&ACC_STATIC)==0) {
                String data="net/minecraft/world/level/storage/WorldData";
                String flags="net/minecraft/world/flag/FeatureFlag";
                InsnList guard=new InsnList();
                guard.add(new VarInsnNode(ALOAD,0));
                guard.add(new MethodInsnNode(INVOKEVIRTUAL,node.name,"getWorldData","()L"+data+";",false));
                guard.add(new MethodInsnNode(INVOKEINTERFACE,data,"enabledFeatures","()L"+flags+"Set;",true));
                guard.add(new FieldInsnNode(GETSTATIC,flags+"s","REDSTONE_EXPERIMENTS","L"+flags+";"));
                guard.add(new MethodInsnNode(INVOKEVIRTUAL,flags+"Set","contains","(L"+flags+";)Z",false));
                guard.add(call("requireClassicWires","(Z)V"));
                m.instructions.insert(guard);
                wireGuards++;
            }
            if (discover && m.name.equals("configurePackRepository") &&
                    m.desc.equals("(Lnet/minecraft/server/packs/repository/PackRepository;Lnet/minecraft/world/level/WorldDataConfiguration;ZZ)Lnet/minecraft/world/level/WorldDataConfiguration;")) {
                for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode c=(MethodInsnNode)n;
                    if (c.getOpcode()!=INVOKEVIRTUAL || !c.name.equals("getAvailablePacks") ||
                            !c.owner.equals("net/minecraft/server/packs/repository/PackRepository") ||
                            !c.desc.equals("()Ljava/util/Collection;")) continue;
                    m.instructions.insert(n,new MethodInsnNode(INVOKESTATIC,EngineAdapters.ARCHIVES.replace('.','/'),
                            "initialOrder","(Ljava/util/Collection;)Ljava/util/Collection;",false));
                    ordering++;
                }
            }
            if (name.equals(server) && m.name.equals("runServer") && m.desc.equals("()V")) {
                for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode invoke=(MethodInsnNode)n;
                    if (!invoke.name.equals("initServer") || !invoke.desc.equals("()Z") ||
                            !invoke.owner.equals(node.name) || invoke.getOpcode()!=INVOKEVIRTUAL) continue;
                    AbstractInsnNode jump=n.getNext();
                    if (jump==null || jump.getOpcode()!=IFEQ) throw new IllegalStateException("Unknown server init gate");
                    // initServer false or throwing must never trigger ServerStarting.
                    InsnList notification=new InsnList();
                    notification.add(new VarInsnNode(ALOAD,0));
                    notification.add(call("serverStarting","(Ljava/lang/Object;)V"));
                    m.instructions.insert(jump,notification);
                    matched++;
                }
            }
            if (shutdown && m.name.equals("run") && m.desc.equals("()V")) {
                for (AbstractInsnNode insn : m.instructions.toArray()) if (insn.getOpcode() == RETURN) {
                    InsnList close = new InsnList();
                    close.add(new InsnNode(ICONST_0));
                    close.add(new MethodInsnNode(INVOKESTATIC, "org/apache/logging/log4j/LogManager", "getContext",
                        "(Z)Lorg/apache/logging/log4j/spi/LoggerContext;", false));
                    close.add(new TypeInsnNode(CHECKCAST, "org/apache/logging/log4j/core/LoggerContext"));
                    close.add(new MethodInsnNode(INVOKEVIRTUAL, "org/apache/logging/log4j/core/LoggerContext", "stop", "()V", false));
                    m.instructions.insertBefore(insn, close);
                    matched++;
                }
            }
            if (name.equals(bootstrap) && m.name.equals(init) && m.desc.equals("()V") && (m.access & ACC_STATIC) != 0) {
                // Earlier returns are reentrancy guards in the vanilla bootstrap.
                AbstractInsnNode last = m.instructions.getLast();
                while (last != null && last.getOpcode() != RETURN) last = last.getPrevious();
                if (last == null) throw new IllegalStateException("Missing bootstrap return");
                m.instructions.insertBefore(last, call("initialize", "()V"));
                matched++;
            }
            if (name.equals(folder) && m.name.equals(load) && m.desc.startsWith("(Ljava/util/function/Consumer;")
                    && (m.access & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC) {
                InsnList list = new InsnList();
                list.add(new VarInsnNode(ALOAD, 0));
                list.add(new VarInsnNode(ALOAD, 1));
                if (org.objectweb.asm.Type.getArgumentCount(m.desc) == 1) list.add(new InsnNode(ACONST_NULL));
                else list.add(new VarInsnNode(ALOAD, 2));
                list.add(call("mount", "(Ljava/lang/Object;Ljava/util/function/Consumer;Ljava/lang/Object;)V"));
                m.instructions.insert(list);
                matched++;
            }
            boolean registration = commands.equals("net.minecraft.commands.Commands") ?
                    m.name.equals("registerVanillaCommands") && m.desc.startsWith("(Lcom/mojang/brigadier/CommandDispatcher;") :
                    m.name.equals("<init>");
            if (name.equals(commands) && registration && (m.access & ACC_PUBLIC) != 0) {
                for (AbstractInsnNode insn : m.instructions.toArray()) if (insn.getOpcode() == RETURN) {
                    InsnList list = new InsnList();
                    list.add(new VarInsnNode(ALOAD, 0));
                    list.add(call("commands", "(Ljava/lang/Object;)V"));
                    m.instructions.insertBefore(insn, list);
                }
                matched++;
            }
        }
        if (discover && ordering!=1) throw new IllegalStateException("Pack discovery gate matched "+ordering+" calls");
        if (classic && wireGuards!=1) throw new IllegalStateException("Redstone experiment guard matched "+wireGuards+" methods");
        if (matched != 1) throw new IllegalStateException("Host selector " + name + " matched " + matched + " methods");
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        Main.log("host hook %s", name);
        return writer.toByteArray();
    }

    private final ThreadLocal<Boolean> loading = new ThreadLocal<>();

    /** Reuse the game's own validator, pack factory and pack source. No data is written to the world. */
    void mount(Object original, Consumer<?> consume, Object factory, PackSet packs) throws Exception {
        if (Boolean.TRUE.equals(loading.get()) || (packs.serverDir == null && packs.clientDir == null &&
                !RuntimeHost.instance.archivePacks)) return;
        Class<?> source = original.getClass();
        if (!source.getName().equals(folder)) throw new IllegalArgumentException("Unexpected source " + source);
        Constructor<?> ctor = source.getConstructors()[0];
        Class<?>[] params = ctor.getParameterTypes();
        Object[] args = new Object[params.length];
        boolean resource = false;
        for (int i = 0; i < params.length; i++) {
            for (Field f : source.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != params[i]) continue;
                f.setAccessible(true);
                if (args[i] != null) throw new IllegalStateException("Ambiguous pack source parameter " + params[i]);
                args[i] = f.get(original);
            }
            if (args[i] == null) throw new IllegalStateException("Unbound pack source parameter " + params[i]);
            if (args[i] instanceof File) resource = ((File)args[i]).getName().equals("resourcepacks");
            if (args[i] instanceof Enum<?>) resource = ((Enum<?>)args[i]).name().equals("CLIENT_RESOURCES");
        }
        EngineAdapters.repositories(original,resource,consume);
        Path path = resource ? packs.clientDir : packs.serverDir;
        if (path == null) return;
        args[0] = params[0] == File.class ? path.toFile() : path;
        Object extra = ctor.newInstance(args);
        loading.set(true);
        try {
            for (Method m : source.getMethods()) {
                Class<?>[] types = m.getParameterTypes();
                if (!m.getName().equals(load) || types.length < 1 || types[0] != Consumer.class) continue;
                if (types.length == 1) m.invoke(extra, consume);
                else m.invoke(extra, consume, factory);
                Main.log("mounted %s with vanilla %s", resource ? "resources" : "data", folder);
                return;
            }
            throw new NoSuchMethodException(source.getName() + "." + load);
        } finally {
            loading.remove();
        }
    }
}
