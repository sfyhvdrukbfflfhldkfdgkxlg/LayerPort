package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Read visible and invisible FML annotations without requiring the FML implementation on the class path. */
final class FmlMetadata {
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;
    private static boolean modAnnotation(String desc) {
        return desc.equals("Lcpw/mods/fml/common/Mod;") || desc.equals("Lnet/minecraftforge/fml/common/Mod;") ||
               desc.equals("Lnet/neoforged/fml/common/Mod;");
    }

    private static boolean subscriber(String desc) {
        return desc.endsWith("/Mod$EventBusSubscriber;") || desc.endsWith("/EventBusSubscriber;");
    }

    // Class annotations determine whether members can contribute an entry point.
    // Avoid building method/field trees for every unannotated class in large mod JARs.
    private static final class Header extends ClassVisitor {
        boolean relevant;
        Header() { super(Opcodes.ASM9); }
        @Override public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            relevant |= modAnnotation(desc) || subscriber(desc);
            return null;
        }
    }
    static Object value(AnnotationNode a, String key) {
        if (a == null || a.values == null) return null;
        for (int i = 0; i < a.values.size(); i += 2)
            if (key.equals(a.values.get(i))) return a.values.get(i + 1);
        return null;
    }

    static String string(AnnotationNode a, String key, String fallback) {
        Object v = value(a, key);
        return v == null ? fallback : v.toString();
    }

    static List<AnnotationNode> both(List<AnnotationNode> visible, List<AnnotationNode> invisible) {
        if (visible == null) return invisible == null ? Collections.emptyList() : invisible;
        if (invisible == null) return visible;
        List<AnnotationNode> r = new ArrayList<>(visible);
        r.addAll(invisible);
        return r;
    }

    static boolean side(Object dist, boolean client) {
        if (!(dist instanceof List)) return true;
        for (Object e : (List<?>) dist) {
            if (e instanceof String[] && ((String[])e)[1].equals(client ? "CLIENT" : "DEDICATED_SERVER")) return true;
        }
        return false;
    }

    static void visit(Mod m, String binary, byte[] bytes, boolean client) {
        ClassReader reader = new ClassReader(bytes);
        Header header = new Header();
        reader.accept(header, FLAGS);
        if (!header.relevant) return;
        ClassNode node = new ClassNode();
        reader.accept(node, FLAGS);
        for (AnnotationNode a : both(node.visibleAnnotations, node.invisibleAnnotations)) {
            // A multi-platform distribution can contain separate @Mod objects for both
            // runtimes. Their singleton initializers must only execute on the selected side.
            if (m.kind == Mod.Kind.NEOFORGE && a.desc.startsWith("Lnet/minecraftforge/")) continue;
            if (m.kind == Mod.Kind.FORGE && a.desc.startsWith("Lnet/neoforged/")) continue;
            if (subscriber(a.desc)) {
                if (side(value(a, "value"), client)) {
                    String[] bus = (String[])value(a, "bus");
                    m.entrypoints.add(new Mod.Entry("subscribe", binary, bus == null ? "GAME" : bus[1], null));
                    m.mechanisms.add("FML event bus");
                }
            }
            if (!modAnnotation(a.desc)) continue;
            boolean legacy = m.kind == Mod.Kind.LEGACY;
            String id = string(a, legacy ? "modid" : "value", null);
            if (legacy) {
                if (m.id != null && !m.id.equals(id)) m.notes.add("采用 @Mod(" + id + ")，mcmod.info 写作 " + m.id);
                m.id = id;
                m.version = string(a, "version", m.version);
                m.minecraft = string(a, "acceptedMinecraftVersions", "*");
                if (a.desc.startsWith("Lcpw/")) m.sourceHint = "1.7.10";
                else if (m.sourceHint == null || m.sourceHint.contains("{")) m.sourceHint = "1.12.2";
                String deps = string(a, "dependencies", "");
                for (String part : deps.split(";")) {
                    if (part.trim().isEmpty()) continue;
                    String[] pair = part.trim().split(":", 2);
                    if (pair.length != 2) { m.errors.add("未识别旧版依赖 " + part); continue; }
                    String[] spec = pair[1].split("@", 2);
                    m.depends(spec[0].toLowerCase(Locale.ROOT), spec.length > 1 ? spec[1] : "*",
                             pair[0].startsWith("required") ? "required" : "optional",
                             pair[0].endsWith("before") ? "BEFORE" : "AFTER");
                }
            } else if (id == null || !(id.equals(m.id) || m.provided.containsKey(id))) {
                m.errors.add("@Mod(" + id + ") 未声明在 TOML 中，类 " + binary);
                continue;
            }
            if (!side(value(a, "dist"), client)) {
                m.notes.add("按 @Mod.dist 排除此端构造器 " + binary);
                m.mechanisms.add("dist-filtered");
                continue;
            }
            List<String> constructors = new ArrayList<>();
            for (MethodNode method : node.methods) {
                if (method.name.equals("<init>") && (method.access & Opcodes.ACC_PUBLIC) != 0) constructors.add(method.desc);
            }
            boolean singleton = "kotlinforforge".equals(m.loader) && constructors.isEmpty() &&
                node.fields.stream().anyMatch(f -> f.name.equals("INSTANCE") && f.desc.equals("L"+node.name+";")
                    && (f.access & (Opcodes.ACC_PUBLIC|Opcodes.ACC_STATIC|Opcodes.ACC_FINAL)) ==
                       (Opcodes.ACC_PUBLIC|Opcodes.ACC_STATIC|Opcodes.ACC_FINAL));
            if (singleton) m.entrypoints.add(new Mod.Entry("singleton",binary,"INSTANCE",null));
            else if (constructors.size() != 1) m.errors.add("需要单一 public 构造器 " + binary + " " + constructors);
            else m.entrypoints.add(new Mod.Entry("construct", binary, constructors.get(0), null));
            if (!legacy) continue;
            for (FieldNode f : node.fields) {
                for (AnnotationNode field : both(f.visibleAnnotations, f.invisibleAnnotations))
                    if (field.desc.endsWith("/Mod$Instance;")) m.entrypoints.add(new Mod.Entry("instance", binary, f.desc, f.name));
            }
            for (MethodNode method : node.methods) {
                for (AnnotationNode ann : both(method.visibleAnnotations, method.invisibleAnnotations)) {
                    if (!ann.desc.endsWith("/Mod$EventHandler;")) continue;
                    Type[] ts = Type.getArgumentTypes(method.desc);
                    if (ts.length != 1) { m.errors.add("旧事件签名异常 " + method.name + method.desc); continue; }
                    String event = ts[0].getClassName();
                    m.entrypoints.add(new Mod.Entry(event.substring(event.lastIndexOf('.') + 1), binary, method.desc, method.name));
                }
            }
        }
    }
}
