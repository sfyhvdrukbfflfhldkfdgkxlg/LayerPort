package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Remap only Mixin selectors and refmap values. Never rewrite arbitrary user strings or the source JAR. */
final class InjectionNames implements Opcodes {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/";
    final Symbols symbols;
    final Map<String,Map<String,String>> selectors = new HashMap<>();
    private final Map<String,String> methods = new HashMap<>(), fields = new HashMap<>();
    private String current;

    String method(String owner, String name, String desc) {
        return owner.equals(current) ? methods.getOrDefault(name + desc, name) : name;
    }

    String field(String owner, String name) {
        return owner.equals(current) ? fields.getOrDefault(name, name) : name;
    }

    InjectionNames(Symbols symbols) { this.symbols = symbols; }

    void resources(Mod m, JarFile jar, GameLoader loader) throws IOException {
        for (String config : m.mixins) {
            JsonObject obj = IO.object(jar, config);
            boolean changed = false;
            if (obj.has("compatibilityLevel") && obj.get("compatibilityLevel").getAsString().equals("$" + "{java_compatibility_level}")) {
                int level = m.bytecode - 44;
                if (level < 8 || level > Game.javaMajor()) throw new IOException("无法推断 Mixin 字节码等级 " + level);
                obj.addProperty("compatibilityLevel", "JAVA_" + level);
                Main.log("resolved unexpanded Mixin compatibilityLevel via class major %d (JAVA_%d)", m.bytecode, level);
                changed = true;
            }
            if (changed) loader.resources.put(config, obj.toString().getBytes(StandardCharsets.UTF_8));
            if (!obj.has("refmap")) continue;
            String name = obj.get("refmap").getAsString();
            if (jar.getEntry(name) == null) {
                // Post-1.20.4 NeoForge uses official names. The referenced refmap can be a
                // shared build setting and is unnecessary if all selectors still resolve.
                m.notes.add("没有提供 " + name + "，直接转换生产命名空间中的选择器，必须由 Mixin 验证注入点");
                Main.log("NOTICE %s is absent in %s, verifying production selectors", name, m.file);
                continue;
            }
            byte[] updated = referenceMap(IO.object(jar, name));
            byte[] previous = loader.resources.putIfAbsent(name, updated);
            if (previous != null && !Arrays.equals(previous, updated)) throw new IOException("refmap 冲突 " + name);
        }
    }

    byte[] referenceMap(JsonObject ref) {
        if (ref.has("mappings")) remapRef(ref.getAsJsonObject("mappings"));
        if (ref.has("data")) for (JsonElement ds : ref.getAsJsonObject("data").asMap().values())
            remapRef(ds.getAsJsonObject());
        return ref.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void remapRef(JsonObject all) {
        for (Map.Entry<String,JsonElement> mixin : all.entrySet()) {
            Map<String,String> mappings = selectors.computeIfAbsent(mixin.getKey().replace('.', '/'), key -> new HashMap<>());
            for (Map.Entry<String,JsonElement> row : mixin.getValue().getAsJsonObject().entrySet()) {
                String selector = symbols.selector(row.getValue().getAsString(), "");
                mappings.putIfAbsent(row.getKey(), selector);
                row.setValue(new JsonPrimitive(selector));
            }
        }
    }

    private static String target(ClassNode node) {
        for (AnnotationNode a : FmlMetadata.both(node.visibleAnnotations, node.invisibleAnnotations)) {
            if (!a.desc.equals(MIXIN + "Mixin;")) continue;
            Object annotated = FmlMetadata.value(a,"value");
            if (annotated instanceof List && !((List<?>)annotated).isEmpty())
                return ((Type)((List<?>)annotated).get(0)).getInternalName();
            Object classes = FmlMetadata.value(a,"targets");
            if (classes instanceof List && !((List<?>)classes).isEmpty())
                return ((List<?>)classes).get(0).toString().replace('.', '/');
            return "";
        }
        return null;
    }

    void rewrite(ClassNode node) {
        current = node.name;
        methods.clear();
        fields.clear();
        String owner = target(node);
        if (owner == null) return;
        if (!owner.isEmpty()) {
            String name = symbols.map(owner).replace('/', '.');
            if (name.startsWith("com.mojang.") && !name.startsWith("com.mojang.authlib."))
                RuntimeHost.instance.loader.transform.add(name);
        }
        Map<String,String> refs = selectors.getOrDefault(node.name, Collections.emptyMap());
        for (AnnotationNode a : FmlMetadata.both(node.visibleAnnotations, node.invisibleAnnotations))
            update(a, owner, refs);
        for (FieldNode field : node.fields) {
            for (AnnotationNode a : FmlMetadata.both(field.visibleAnnotations, field.invisibleAnnotations)) {
                if (a.desc.equals(MIXIN + "Shadow;") && !Boolean.FALSE.equals(FmlMetadata.value(a,"remap")))
                    fields.put(field.name, symbols.mapFieldName(owner, field.name, field.desc));
            }
        }
        for (MethodNode handler : node.methods) {
            for (AnnotationNode a : FmlMetadata.both(handler.visibleAnnotations, handler.invisibleAnnotations)) {
                if (!a.desc.startsWith(MIXIN) && !a.desc.startsWith("Lcom/llamalad7/mixinextras/")) continue;
                if (!Boolean.FALSE.equals(FmlMetadata.value(a,"remap")) && FmlMetadata.value(a,"value") == null &&
                        (a.desc.equals(MIXIN + "gen/Accessor;") || a.desc.equals(MIXIN + "gen/Invoker;"))) {
                    boolean invoke = a.desc.endsWith("/Invoker;");
                    String prefix = invoke ? "^(call|invoke)" : "^(get|set|is)";
                    String tail = handler.name.replaceFirst(prefix, "");
                    if (!tail.isEmpty() && !tail.equals(handler.name)) {
                        String inferred = tail.toUpperCase(Locale.ROOT).equals(tail) ? tail :
                            Character.toLowerCase(tail.charAt(0)) + tail.substring(1);
                        a.visit("value", inferred);
                    }
                }
                if ((a.desc.equals(MIXIN + "Shadow;") || a.desc.equals(MIXIN + "Overwrite;")) &&
                        !Boolean.FALSE.equals(FmlMetadata.value(a, "remap"))) {
                    String prefix = (String)FmlMetadata.value(a, "prefix");
                    if (prefix == null) prefix = "shadow$";
                    String name = handler.name;
                    if (!name.startsWith(prefix)) prefix = "";
                    String raw = symbols.mapMethodName(owner, name.substring(prefix.length()), handler.desc);
                    methods.put(name + handler.desc, prefix + raw);
                }
                update(a, owner, refs);
                PatchedSelectors.apply(symbols,owner,handler,a,refs);
                if (a.desc.equals(MIXIN + "injection/Inject;") && (handler.access & ACC_STATIC) != 0 &&
                        symbols.map(owner).equals("net/minecraft/world/level/block/FarmlandBlock") &&
                        String.valueOf(FmlMetadata.value(a, "method")).contains("turnToBaseBlock")) {
                    instanceCallback(node, handler);
                    Main.log("adapt static farmland callback to instance %s.%s", node.name, handler.name);
                }
            }
        }
    }

    private void update(AnnotationNode a, String owner, Map<String,String> refs) {
        if (a.values == null) return;
        if (Boolean.FALSE.equals(FmlMetadata.value(a, "remap"))) {
            // remap=false disables annotation processing by the author's toolchain. A
            // literal production intermediary id still belongs to the source JVM namespace.
            if (!symbols.fabric || !a.desc.contains("/injection/")) return;
            Object value = FmlMetadata.value(a, "method");
            if (value instanceof List) {
                List<Object> out = new ArrayList<>();
                for (Object x : (List<?>)value)
                    out.add(x.toString().matches("method_[0-9]+(\\(.*)?") ? symbols.selector(x.toString(), owner) : x);
                a.values.set(a.values.indexOf("method") + 1, out);
            }
            return;
        }
        for (int i = 0; i < a.values.size(); i += 2) {
            String key = (String)a.values.get(i);
            Object value = a.values.get(i+1);
            a.values.set(i+1, element(key, value, owner, a.desc, refs));
        }
    }

    private Object element(String key, Object v, String owner, String ann, Map<String,String> refs) {
        if (v instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object x : (List<?>)v) out.add(element(key, x, owner, ann, refs));
            return out;
        }
        if (v instanceof AnnotationNode) { update((AnnotationNode)v, owner, refs); return v; }
        if (!(v instanceof String)) return v;
        String s = (String)v;
        if (refs.containsKey(s)) return s;
        if (key.equals("value") && ann.endsWith("/Invoker;")) return symbols.mapMethodName(owner, s, null);
        if (key.equals("method") || key.equals("target"))
            return symbols.selector(s, owner);
        if (key.equals("targets") && ann.endsWith("/Mixin;")) return symbols.map(s.replace('.','/')).replace('/','.');
        if (key.equals("value") && ann.endsWith("/Accessor;")) return symbols.mapFieldName(owner, s, null);
        return v;
    }

    /** Vanilla moved the same state transition from a static helper to its owning block instance.
     * Mixin requires the callback's staticness to agree. Preserve the handler body and locals. */
    private static void instanceCallback(ClassNode node, MethodNode handler) {
        if ((handler.access & ACC_PRIVATE) == 0) throw new UnsupportedOperationException("Non-private static callback ABI");
        for (MethodNode m : node.methods) for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)insn;
                if (call.owner.equals(node.name) && call.name.equals(handler.name) && call.desc.equals(handler.desc))
                    throw new UnsupportedOperationException("Direct call to static callback " + call.name);
            }
        }
        handler.access &= ~ACC_STATIC;
        handler.maxLocals++;
        for (AbstractInsnNode insn : handler.instructions) {
            if (insn instanceof VarInsnNode) ((VarInsnNode)insn).var++;
            if (insn instanceof IincInsnNode) ((IincInsnNode)insn).var++;
            if (insn instanceof FrameNode) {
                FrameNode frame = (FrameNode)insn;
                if (frame.type != F_NEW) throw new IllegalStateException("Frame expansion required");
                frame.local.add(0, node.name);
            }
        }
        if (handler.localVariables != null) for (LocalVariableNode local : handler.localVariables) local.index++;
    }
}
