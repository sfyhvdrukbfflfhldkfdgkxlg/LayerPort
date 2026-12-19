package io.layerport;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/** Platform-neutral engines keep their own algorithms. This class bridges only the
 * platform boundary and rejects unresolved target method descriptors. */
final class EngineAdapters {
    private static final String EDITOR="org.layerport.v121.WorldEdit6";
    private static final String ITEMS="org.layerport.v121.ItemUpgrade";
    static final String TERRAIN="org.layerport.v26.LegacyFeatures";
    static final String DENIED="org.layerport.v26.UnavailableCommand";
    static void denied(RuntimeHost host,Mod mod) throws IOException {
        if (!host.loader.prepared.containsKey(DENIED)) bind(host,mod,DENIED,Collections.singletonList(DENIED));
    }
    static final String ARCHIVES="org.layerport.v26.ArchivePacks";
    static final String STRUCTURES="org.layerport.v121.WorldAccess";
    static final String ATTACHMENT="org.layerport.v26.Attachment";

    static void bindAnchor(RuntimeHost host,Mod m) throws IOException {
        bind(host,m,ATTACHMENT,Collections.singletonList(ATTACHMENT));
    }

    static void select(Mod m,String target) {
        if (m.source==null || !m.errors.isEmpty()) return;
        boolean named=m.named121 || Game.named26(target);
        if (!(named || target.equals("1.7.10") || target.equals("1.12.2"))) return;
        if (m.kind==Mod.Kind.LEGACY && ("1.7.10".equals(m.source) || "1.12.2".equals(m.source))
                && m.classes.contains("com.sk89q.worldedit.EditSession")
                && m.classes.contains("com.sk89q.worldedit.forge.ForgeWorldEdit")
                && m.classes.contains("com.sk89q.worldedit.patterns.SingleBlockPattern")
                && m.classes.contains("com.sk89q.worldedit.world.World")
                && "worldedit".equalsIgnoreCase(m.id)) {
            m.platformAdapter="worldedit6";
            m.notes.add("WorldEdit 6 可移植编辑引擎。适配 "+target+" 世界与 we6 命令，未装载原 Forge 界面和事件外壳");
        } else if (!named) return;
        else if (m.kind==Mod.Kind.LEGACY && "additionalstructures".equals(m.id) && "1.12.2".equals(m.source)
                && "e67d245d68db8c8e292f08ee078ad1e5190ae292d014833784142849de499694".equals(m.sha256)
                && m.classes.contains("xxrexraptorxx.additionalstructures.world.WorldGenStructures")) {
            m.platformAdapter="structure12";
            m.notes.add("执行原版选型与概率逻辑，使用默认配置、目标群系标签和分区结构生成。未迁移旧版配置界面");
        } else if (m.kind==Mod.Kind.FORGE && "dungeons_arise".equals(m.id) && "1.16.5".equals(m.source)
                && "3036e82a142899ed123beb91dd4f290b88bc78b444cbcabbe6cd3970cf3c7343".equals(m.sha256)
                && m.classes.contains("net.aurelj.dungeons_arise.WDAStructures")) {
            m.platformAdapter="jigsaw16";
            m.notes.add("从原始类提取 35 组拼图结构、间距、群系条件和默认设置。未适配旧版配置界面和制图师交易");
        }
    }

    private static byte[] toCurrent(byte[] original,String target) throws IOException {
        ClassNode node=new ClassNode();
        new ClassReader(original).accept(new ClassRemapper(node,new Remapper(Opcodes.ASM9) {
            @Override public String map(String n) {
                if (n.startsWith("net/neoforged/") || n.startsWith("net/minecraftforge/"))
                    throw new IllegalStateException("Platform dependency inside portable engine: "+n);
                return Symbols.modernClass(n,target);
            }
        }),0);
        if ("26.4".equals(target)) CommandRules.predicates(node);
        for (MethodNode m:node.methods) {
            CommandRules.adapt(m,"26.4".equals(target));
            for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                MethodInsnNode c=(MethodInsnNode)n;
                if (c.owner.equals("net/minecraft/nbt/TagParser") && c.name.equals("parseTag")
                        && c.desc.equals("(Ljava/lang/String;)Lnet/minecraft/nbt/CompoundTag;"))
                    c.name="parseCompoundFully";
                if (c.owner.equals("net/minecraft/WorldVersion") && c.name.equals("getDataVersion")
                        && c.desc.equals("()Lnet/minecraft/world/level/storage/DataVersion;"))
                    c.name="dataVersion";
                if (c.owner.equals("net/minecraft/world/level/storage/DataVersion")
                        && c.name.equals("getVersion") && c.desc.equals("()I")) c.name="version";
            }
        }
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    static void bindEditor(RuntimeHost host,Mod m) throws IOException {
        bind(host,m,EDITOR,Arrays.asList(EDITOR,EDITOR+"$Access"));
    }

    static void bindArchives(RuntimeHost host,Mod mod) throws IOException {
        if (host.archivePacks) return;
        bind(host,mod,ARCHIVES,Arrays.asList(ARCHIVES,ARCHIVES+"$Pack",ARCHIVES+"$Event"));
        host.archivePacks=true;
    }

    static void repositories(Object folder,boolean resources,java.util.function.Consumer<?> sink) throws Exception {
        RuntimeHost host=RuntimeHost.instance;
        if (!host.archivePacks) return;
        Class<?> adapter=host.loader.loadClass(ARCHIVES);
        if (adapter.getClassLoader()!=host.loader) throw new IllegalStateException("Foreign pack provider");
        adapter.getMethod("load",folder.getClass(),boolean.class,java.util.function.Consumer.class)
                .invoke(null,folder,resources,sink);
    }

    static void bindItems(RuntimeHost host,Mod m) throws IOException {
        bind(host,m,ITEMS,Collections.singletonList(ITEMS));
    }

    static void bindTerrain(RuntimeHost host,Mod m) throws IOException {
        if ("26.1.2".equals(host.game.version)) {
            bind(host,m,TERRAIN,Arrays.asList(TERRAIN,TERRAIN+"$Scatter",TERRAIN+"$Patch",
                    TERRAIN+"$Carved",TERRAIN+"$LiquidSource",TERRAIN+"$LiquidPass"));
            TerrainHooks.installEarly(host.loader);
            return;
        }
        String nether="org.layerport.v26.NetherFeatures";
        bind(host,m,TERRAIN,Arrays.asList(TERRAIN,TERRAIN+"$Patch",TERRAIN+"$Nether",TERRAIN+"$Carved",
                TERRAIN+"$PhasedMask",TERRAIN+"$LiquidPass",TERRAIN+"$LiquidPass$1",
                nether,nether+"$Vines",nether+"$Weeping",nether+"$Glowstone",nether+"$Columns",nether+"$Columns$Substrate"));
        TerrainHooks.install(host.loader);
    }

    static void bindStructures(RuntimeHost host,Mod owner,boolean scattered,boolean jigsaw) throws IOException {
        String prefix="org.layerport.v121.";
        bind(host,owner,STRUCTURES,Arrays.asList(STRUCTURES,prefix+"TemplateUpgrade",prefix+"LegacyJigsaw",
                prefix+"LegacyStructure",prefix+"LegacyStructure$Session",prefix+"StructureSelector"));
        StructureHooks.install(host.loader,scattered,jigsaw);
    }

    private static void bind(RuntimeHost host,Mod m,String engine,List<String> required) throws IOException {
        if (!host.game.named26()) throw new IOException("Wrong standalone engine environment");
        boolean native26=engine.equals(TERRAIN) || engine.equals(STRUCTURES) || engine.equals(ARCHIVES)
                || engine.equals(DENIED) || engine.equals(ATTACHMENT);
        String backend="26.1.2".equals(host.game.version) ? "/layerport-api2612.jar" : "/layerport-api26.jar";
        InputStream input=EngineAdapters.class.getResourceAsStream(native26 ? backend : "/layerport-api121.jar");
        if (input==null) throw new IOException(engine+" 需要包含适配器的完整 LayerPort 构建");
        // Only the requested engine and its nest members are brought across.
        // Neither the 1.21.1 game nor its platform libraries enter this runtime.
        Map<String,byte[]> classes=new LinkedHashMap<>();
        try (ZipInputStream zip=new ZipInputStream(input)) {
            for (ZipEntry e;(e=zip.getNextEntry())!=null;) {
                if (!e.getName().endsWith(".class")) continue;
                String name=e.getName().substring(0,e.getName().length()-6).replace('/','.');
                int nest=name.indexOf('$');
                if (!required.contains(nest<0 ? name : name.substring(0,nest))) continue;
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                IO.transfer(zip,data,IO.CLASS_LIMIT);
                byte[] adapted=native26 ? data.toByteArray() : toCurrent(data.toByteArray(),host.game.version);
                if (!name.equals(new ClassReader(adapted).getClassName().replace('/','.')) || classes.put(name,adapted)!=null)
                    throw new IOException("Malformed engine class "+name);
            }
        }
        if (!classes.keySet().containsAll(required)) throw new IOException("Incomplete engine "+engine);
        for (Map.Entry<String,byte[]> cls:classes.entrySet()) host.loader.engine(cls.getKey(),cls.getValue());
        LinkAudit audit=new LinkAudit(host.loader,true);
        for (byte[] bytes:classes.values()) audit.inspect(m,bytes);
        if (!m.linkRisks.isEmpty()) m.errors.add(engine+" 不匹配目标游戏 "+String.join(" / ",m.linkRisks));
        Main.log("%s on %s bound %d platform classes, ABI risks=%d",engine,host.game.version,classes.size(),m.linkRisks.size());
    }

    static void commands(GameLoader loader,Object dispatcher) throws Exception {
        Class<?> type=loader.loadClass(EDITOR);
        if (type.getClassLoader()!=loader) throw new IllegalStateException("Foreign editor platform");
        // Each dispatcher owns a fresh history. No server or save is retained by the host.
        Object adapter=type.getConstructor().newInstance();
        type.getMethod("commands",loader.loadClass("com.mojang.brigadier.CommandDispatcher")).invoke(adapter,dispatcher);
        Main.log("WorldEdit 6 original EditSession bound to we6 in standalone game");
    }
}
