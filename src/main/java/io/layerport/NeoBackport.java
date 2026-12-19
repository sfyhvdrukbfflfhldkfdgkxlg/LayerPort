package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/** Content-bound 26.4 -> 1.21.1 and 26.4 -> 26.1.2 profiles. A declared lower version
 * alone never selects it. Original metadata remains authoritative, including
 * the dependency on Cristel Lib 3.1.13. Only the local class/resource view
 * contains any translated bytes.
 */
final class NeoBackport implements Opcodes {
    private static final String CODE="archive26";
    private static final String LIB="a53bda007b92ee949009d4202e608b0b7db79ec803fa301831bace2c879b1031";
    private static final String PACK="2336815d788efc2dfcd545986cfb507c4a9dc026da1c1aaf646305f58a74155c";
    private static final String JANKSON="7a71dd9c4ac20cea37ce19c35c4aeda15385a40f31836b0058ff18f9e9554aad";
    private static final String ARCHIVE="org/layerport/v121/ArchiveAccess";
    private static final String JAR="net/neoforged/fml/jarcontents/";
    private static final String METADATA="net/minecraft/server/packs/metadata/";
    private static final String PACKS="net/minecraft/server/packs/";
    private static final String FML="net/neoforged/fml/loading/";
    private static final String CHAT="net/minecraft/network/chat/";
    private static final String FILE="net/neoforged/neoforgespi/locating/IModFile";

    private NeoBackport() {}

    static void select(Mod m,Mod parent,String target) {
        if (!"26.4".equals(m.source) || !m.errors.isEmpty()) return;
        if ("26.1.2".equals(target) && m.kind==Mod.Kind.NEOFORGE && parent==null
                && "t_and_t".equals(m.id) && PACK.equals(m.sha256)
                && !m.hasCode() && m.data==1203 && m.assets==0) {
            m.backport="structures2612";
            m.notes.add("原包 26.4 → 26.1.2，保留 837 个模板，迁移结构、处理器、战利品和草丛分布至 101.1");
            return;
        }
        if (!m.named121) return;
        if (m.kind==Mod.Kind.NEOFORGE && parent==null && "cristellib".equals(m.id) && LIB.equals(m.sha256)
                && m.bytecode==69 && m.classCount==96 && m.mixins.size()==2) {
            m.backport=CODE;
            m.notes.add("原始 Java 25 类和两个 Mixin 配置转换到 Java 21，链接 21.1 资源包、模组查询、颜色与文本接口");
        } else if (m.kind==Mod.Kind.NEOFORGE && parent==null && "t_and_t".equals(m.id) && PACK.equals(m.sha256)
                && !m.hasCode()) {
            m.backport="structures26";
            m.notes.add("将 26.4 结构、处理器、战利品和草丛分布转换为 1.21.1 数据格式，保留原始结构模板");
        } else if (m.kind==Mod.Kind.LIBRARY && parent!=null && bytecode(parent) && JANKSON.equals(m.sha256)
                && m.bytecode<=65) {
            m.backport="portableLibrary";
            m.notes.add("解析父包声明的原版 Jankson 1.2.3，字节码可直接在 Java 21 执行");
        }
    }

    static boolean bytecode(Mod m) { return CODE.equals(m.backport); }

    static void audit(Mod m,GameLoader loader,boolean client) throws Exception {
        LinkAudit audit=new LinkAudit(loader,true).lowering(client);
        for (String name:m.classes) {
            byte[] data=loader.read(name);
            if (new ClassReader(data).readUnsignedShort(6)>65) throw new IOException("Java 25 类泄漏 "+name);
            audit.inspect(m,data);
        }
        m.notes.add("目标类路径预链接 "+m.classes.size()+" 个类，环境 "+(client?"client":"server"));
    }

    static byte[] translate(Mod mod) throws IOException {
        boolean code=bytecode(mod);
        if (!mod.sha256.equals(code?LIB:PACK)) throw new IOException("Unknown backport "+mod.file);
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        int classes=0,mixins=0,converted=0,templates=0;
        long total=0;
        try (JarFile jf=new JarFile(mod.path.toFile()); ZipOutputStream out=new ZipOutputStream(data)) {
            for (Enumeration<JarEntry> list=jf.entries();list.hasMoreElements();) {
                JarEntry entry=list.nextElement();
                String key=entry.getName();
                if (key.matches("(?i)META-INF/[^/]+\\.(RSA|SF|EC|DSA)") || key.startsWith("META-INF/versions/"))
                    throw new IOException("Cannot lower signed or versioned entry "+key);
                if (entry.getSize()<0 || (total+=entry.getSize())>128L<<20)
                    throw new IOException("Archive too large "+mod.file);
                ZipEntry next=new ZipEntry(key);
                next.setTime(0L);
                out.putNextEntry(next);
                if (!entry.isDirectory()) {
                    byte[] content=IO.entry(jf,key,IO.NESTED_LIMIT);
                    if (code && key.endsWith(".class")) {
                        content=lower(content);
                        classes++;
                    } else if (code && mod.mixins.contains(key)) {
                        JsonObject config=IO.object(jf,key);
                        if (!config.get("compatibilityLevel").getAsString().equals("JAVA_25"))
                            throw new IOException("Unexpected mixin requirements "+key);
                        config.addProperty("compatibilityLevel","JAVA_21");
                        content=config.toString().getBytes(StandardCharsets.UTF_8);
                        mixins++;
                    } else if (!code && key.startsWith("data/")) {
                        if (key.endsWith(".nbt")) templates++;
                        else if (key.endsWith(".json")) {
                            JsonObject resource=IO.object(jf,key);
                            if (DownData.convert(key,resource)) {
                                content=resource.toString().getBytes(StandardCharsets.UTF_8);
                                converted++;
                            }
                        }
                    }
                    out.write(content);
                }
                out.closeEntry();
            }
        }
        if (code && (classes!=mod.classCount || mixins!=mod.mixins.size()))
            throw new IOException("Incomplete archive translation "+classes+"/"+mixins);
        if (!code && (templates!=837 || converted==0))
            throw new IOException("Incomplete structure conversion "+templates+"/"+converted);
        String report="26.4 -> 1.21.1 "+mod.id+" classes="+classes+" mixins="+mixins+
                " convertedJson="+converted+" originalTemplates="+templates;
        Main.log("%s",report);
        mod.notes.add(report);
        return data.toByteArray();
    }

    private static final Remapper MAP=new Remapper(ASM9) {
        @Override public String map(String n) {
            switch(n) {
            case "net/minecraft/resources/Identifier":return "net/minecraft/resources/ResourceLocation";
            case "net/minecraft/IdentifierException":return "net/minecraft/ResourceLocationException";
            case "net/minecraft/util/Util":return "net/minecraft/Util";
            case "net/minecraft/util/ARGB":return "net/minecraft/util/FastColor$ARGB32";
            case METADATA+"MetadataSectionType":return METADATA+"MetadataSectionSerializer";
            case PACKS+"PackMetadataResources":return PACKS+"PackResources";
            case "net/minecraft/server/packs/OverlayedPackResources":return "net/minecraft/server/packs/CompositePackResources";
            case JAR+"JarContents":return ARCHIVE;
            case JAR+"JarResourceVisitor":return ARCHIVE+"$Visitor";
            case JAR+"JarResource":return "java/nio/file/Path";
            case "net/neoforged/neoforge/resource/JarContentsPackResources":return ARCHIVE+"$Pack";
            default:return n;
            }
        }
    };

    static byte[] lower(byte[] input) throws IOException {
        ClassNode node=new ClassNode();
        new ClassReader(input).accept(new ClassRemapper(node,MAP),0);
        if (node.version!=69) throw new IOException("Unrecognized JVM level in "+node.name);
        if (node.interfaces.contains(PACKS+"repository/Pack$ResourcesSupplier")) resources(node);
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode call=(MethodInsnNode)n;
            if (call.owner.equals("net/minecraft/WorldVersion") && call.name.equals("packVersion")) {
                MethodInsnNode major=following(call,METADATA+"pack/PackFormat","major","()I");
                m.instructions.remove(major);
                call.name="getPackVersion";
                call.desc="(Lnet/minecraft/server/packs/PackType;)I";
            } else if (call.owner.equals(FML+"FMLEnvironment") && call.name.equals("getDist")) {
                m.instructions.set(call,new FieldInsnNode(GETSTATIC,call.owner,"dist","Lnet/neoforged/api/distmarker/Dist;"));
            } else if (call.owner.equals(FML+"FMLLoader") && call.name.equals("getCurrent")) {
                if (!(call.getNext() instanceof MethodInsnNode)) throw new IOException("FMLLoader instance escapes");
                MethodInsnNode next=(MethodInsnNode)call.getNext();
                if (!next.owner.equals(call.owner) || next.getOpcode()!=INVOKEVIRTUAL ||
                        !(next.name.equals("getLoadingModList") || next.name.equals("isProduction")))
                    throw new IOException("Unmapped FML call "+next.name);
                next.setOpcode(INVOKESTATIC);
                m.instructions.remove(call);
            } else if (call.owner.equals(FILE) && call.name.equals("getContents") && call.desc.equals("()L"+ARCHIVE+";")) {
                m.instructions.set(call,new MethodInsnNode(INVOKESTATIC,ARCHIVE,"contents","(L"+FILE+";)L"+ARCHIVE+";",false));
            } else if (call.owner.equals(ARCHIVE)) {
                if (call.getOpcode()!=INVOKEINTERFACE || !(call.name.equals("visitContent") || call.name.equals("openFile")))
                    throw new IOException("Unmapped archive call "+call.name);
                call.setOpcode(INVOKEVIRTUAL);
                call.itf=false;
            } else if (call.owner.equals(CHAT+"ClickEvent$OpenUrl") && call.name.equals("<init>")) {
                AbstractInsnNode cur=call.getPrevious();
                while (cur!=null && !(cur instanceof TypeInsnNode)) cur=cur.getPrevious();
                if (cur==null || cur.getOpcode()!=NEW || !((TypeInsnNode)cur).desc.equals(call.owner) ||
                        cur.getNext().getOpcode()!=DUP || !call.desc.equals("(Ljava/net/URI;)V"))
                    throw new IOException("Unknown open-url construction");
                ((TypeInsnNode)cur).desc=CHAT+"ClickEvent";
                m.instructions.insert(cur.getNext(),new FieldInsnNode(GETSTATIC,CHAT+"ClickEvent$Action",
                        "OPEN_URL","L"+CHAT+"ClickEvent$Action;"));
                m.instructions.insertBefore(call,new MethodInsnNode(INVOKEVIRTUAL,"java/net/URI","toString","()Ljava/lang/String;",false));
                call.owner=CHAT+"ClickEvent";
                call.desc="(L"+CHAT+"ClickEvent$Action;Ljava/lang/String;)V";
            }
        }
        // Only these pinned, re-linked classes have a Java 21 representation.
        node.version=V21;
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    // Older Pack.ResourcesSupplier returns one PackResources. Collapse only a
    // provably singleton stream on every exit. The composite and its ordered
    // overlays are retained. Multi-pack streams need a different adapter.
    private static void resources(ClassNode node) throws IOException {
        int hits=0;
        String first="(L"+PACKS+"PackLocationInfo;";
        String resource="L"+PACKS+"PackResources;";
        String second=first+"L"+PACKS+"repository/Pack$Metadata;)";
        for (MethodNode m:node.methods) {
            if (m.name.equals("openMetadata") && m.desc.equals(first+")"+resource)) {
                m.name="openPrimary";
                hits|=1;
            } else if (m.name.equals("openResources") && m.desc.equals(second+"Ljava/util/stream/Stream;")) {
                for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==ARETURN) {
                    if (!(n.getPrevious() instanceof MethodInsnNode)) throw new IOException("Pack can have multiple roots");
                    MethodInsnNode op=(MethodInsnNode)n.getPrevious();
                    if (!op.owner.equals("java/util/stream/Stream") || !op.name.equals("of") ||
                        !op.desc.equals("(Ljava/lang/Object;)Ljava/util/stream/Stream;"))
                        throw new IOException("Expected singleton pack root");
                    m.instructions.remove(op);
                    hits|=2;
                }
                m.name="openFull";
                m.desc=second+resource;
                m.signature=null;
            }
        }
        if (hits!=3) throw new IOException("Incomplete pack supplier "+node.name);
    }

    private static MethodInsnNode following(MethodInsnNode at,String owner,String name,String desc) throws IOException {
        if (at.getNext() instanceof MethodInsnNode) {
            MethodInsnNode next=(MethodInsnNode)at.getNext();
            if (next.owner.equals(owner) && next.name.equals(name) && next.desc.equals(desc)) return next;
        }
        throw new IOException("Expected "+owner+"."+name+" immediately after "+at.name);
    }
}
