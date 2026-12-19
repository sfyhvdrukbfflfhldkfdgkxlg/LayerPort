package io.layerport;

import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Structural migrations on already remapped class files. Every rule names its supported ABI. */
final class EraRules implements Opcodes {
    private static final String CALLBACK = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private final GameLoader loader;
    private final String target;
    private final Mod mod;
    private final LinkAudit audit;
    private final boolean modern;
    private final WireRules wires=new WireRules();
    private final RuntimeHost runtime;
    private final Map<String,String> constructors = new HashMap<>();
    private static final String CHAT = "net/minecraft/network/chat/";
    private static final String COMMANDS = "net/minecraft/commands/";

    EraRules(RuntimeHost host, Mod mod, LinkAudit audit) {
        this.runtime=host;
        this.audit = audit;
        this.loader = host.loader;
        this.mod = mod;
        this.target = host.game.version;
        this.modern = host.game.named26();
    }

    private String singleConstructor(String owner) {
        return constructors.computeIfAbsent(owner, key -> {
            try {
                ClassNode cls = new ClassNode();
                new ClassReader(loader.read(key)).accept(cls, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES | ClassReader.SKIP_CODE);
                String desc = null;
                for (MethodNode m : cls.methods) if (m.name.equals("<init>") && (m.access & ACC_PUBLIC) != 0) {
                    if (desc != null) return "";
                    desc = m.desc;
                }
                return desc == null ? "" : desc;
            } catch (ClassNotFoundException | IOException e) {
                throw new IllegalStateException("缺少宿主构造方法 " + key, e);
            }
        });
    }

    private static int slots(Type[] args, int count) {
        int n = 1;
        for (int i = 0; i < count; i++) n += args[i].getSize();
        return n;
    }

    // ServerLevel gained a random-sequence argument and changed its generation context.
    // Rebind a callback only if every local it actually uses is in the common prefix.
    // At registration time, 1.21 runs setConsumer where older versions ran findAmbiguities.
    private boolean constructorCallback(ClassNode node, MethodNode method, String owner, int requiredPrefix) {
        if ((method.access & (ACC_STATIC|ACC_PRIVATE)) != ACC_PRIVATE || !method.desc.endsWith(CALLBACK + ")V")) return false;
        AnnotationNode inject = null, anchor = null;
        for (AnnotationNode a : FmlMetadata.both(method.visibleAnnotations, method.invisibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")) continue;
            Object entries = FmlMetadata.value(a,"method");
            if (!(entries instanceof List) || ((List<?>)entries).size() != 1 ||
                    !((List<?>)entries).get(0).toString().contains("<init>")) continue;
            Object ats = FmlMetadata.value(a,"at");
            if (!(ats instanceof List) || ((List<?>)ats).size() != 1) continue;
            AnnotationNode at = (AnnotationNode)((List<?>)ats).get(0);
            Object location = FmlMetadata.value(at,"value");
            Object shift = FmlMetadata.value(at, "shift");
            boolean registration = target.equals("1.21.1") && requiredPrefix == 1 && "INVOKE".equals(location) &&
                shift instanceof String[] && "BEFORE".equals(((String[])shift)[1]) &&
                "Lcom/mojang/brigadier/CommandDispatcher;findAmbiguities(Lcom/mojang/brigadier/AmbiguityConsumer;)V"
                .equals(FmlMetadata.value(at, "target"));
            if (!registration && !"RETURN".equals(location) && !"TAIL".equals(location)) continue;
            if (registration) anchor = at;
            inject = a;
        }
        if (inject == null) return false;
        String descriptor = singleConstructor(owner);
        if (descriptor.isEmpty()) return false;
        Type[] actual = Type.getArgumentTypes(descriptor);
        Type[] source = Type.getArgumentTypes(method.desc);
        if (source.length < 2) return false;
        int n = 0;
        while (n < actual.length && n < source.length-1 && actual[n].equals(source[n])) n++;
        if (anchor == null && n == actual.length && n == source.length-1) return false;
        if (n < requiredPrefix) return false;
        int boundary = slots(source,n);
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FrameNode || insn instanceof IincInsnNode ||
                    (insn instanceof VarInsnNode && ((VarInsnNode)insn).var >= boundary)) return false;
        }
        for (MethodNode m : node.methods) for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)insn;
                if (call.owner.equals(node.name) && call.name.equals(method.name) && call.desc.equals(method.desc))
                    throw new UnsupportedOperationException("不支持直接调用的构造回调 " + method.name);
            }
        }
        if (anchor != null) anchor.values.set(anchor.values.indexOf("target")+1,
            "Lcom/mojang/brigadier/CommandDispatcher;setConsumer(Lcom/mojang/brigadier/ResultConsumer;)V");
        inject.values.set(inject.values.indexOf("method")+1,
            new ArrayList<>(Collections.singletonList("L" + owner + ";<init>" + descriptor)));
        method.desc = descriptor.substring(0,descriptor.length()-2) + CALLBACK + ")V";
        method.signature = null;
        method.parameters = null;
        if (method.localVariables != null) method.localVariables.removeIf(v -> v.index >= boundary);
        method.maxLocals = slots(actual,actual.length) + 1;
        Main.log("rebind constructor callback %s.%s retaining %d leading arguments",node.name,method.name,n);
        return true;
    }

    private static String mixinOwner(ClassNode node) {
        for (AnnotationNode a : FmlMetadata.both(node.visibleAnnotations, node.invisibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) continue;
            Object targets = FmlMetadata.value(a,"value");
            if (targets instanceof List && ((List<?>)targets).size() == 1)
                return ((Type)((List<?>)targets).get(0)).getInternalName();
        }
        return "";
    }

    private static boolean literal(MethodNode m, MethodInsnNode call, Symbols symbols) {
        // Replace NEW / DUP / ... / INVOKESPECIAL with the actual vanilla literal factory.
        // No changes to the String-producing code or branch targets are permitted.
        if (!call.owner.equals("net/minecraft/network/chat/TextComponent") ||
                !call.name.equals("<init>") || !call.desc.equals("(Ljava/lang/String;)V")) return false;
        for (AbstractInsnNode n = call.getPrevious(); n != null; n = n.getPrevious()) {
            if (n instanceof FrameNode || n instanceof JumpInsnNode || n.getOpcode() == ASTORE) return false;
            if (!(n instanceof TypeInsnNode) || n.getOpcode() != NEW || !((TypeInsnNode)n).desc.equals(call.owner)) continue;
            AbstractInsnNode dup = n.getNext();
            if (dup == null || dup.getOpcode() != DUP) return false;
            m.instructions.remove(dup);
            m.instructions.remove(n);
            String chat = symbols.hostClass(CHAT+"Component");
            String desc = "(Ljava/lang/String;)L";
            String method = symbols.targetMember(chat,"literal",desc+CHAT+"MutableComponent;",false);
            m.instructions.set(call,new MethodInsnNode(INVOKESTATIC,chat,method,
                desc+symbols.hostClass(CHAT+"MutableComponent")+";",true));
            return true;
        }
        return false;
    }

    private boolean calls121(MethodNode m, Symbols symbols) {
        boolean changed = false;
        for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call = (MethodInsnNode)n;
            if (literal(m,call,symbols)) { changed = true; continue; }
            if (call.name.equals("sendSuccess") && call.owner.equals(symbols.hostClass(COMMANDS+"CommandSourceStack"))
                    && call.desc.equals("(L"+symbols.hostClass(CHAT+"Component")+";Z)V")) {
                InsnList adapt = new InsnList();
                adapt.add(new InsnNode(SWAP));
                adapt.add(new MethodInsnNode(INVOKESTATIC,"io/layerport/Bridge","constant",
                    "(Ljava/lang/Object;)Ljava/util/function/Supplier;",false));
                adapt.add(new InsnNode(SWAP));
                m.instructions.insertBefore(n,adapt);
                call.desc = "(Ljava/util/function/Supplier;Z)V";
                call.name = symbols.targetMember(call.owner,"sendSuccess",call.desc,false);
                changed = true;
            }
        }
        return changed;
    }

    private Handle adaptHandle(Handle handle) {
        if (handle.getTag() < H_INVOKEVIRTUAL || handle.getTag() == H_NEWINVOKESPECIAL) return handle;
        Boolean itf = audit.interfaceType(handle.getOwner());
        if (itf == null || handle.isInterface() == itf) return handle;
        int tag = handle.getTag();
        if (tag == H_INVOKEVIRTUAL || tag == H_INVOKEINTERFACE) tag = itf ? H_INVOKEINTERFACE : H_INVOKEVIRTUAL;
        return new Handle(tag,handle.getOwner(),handle.getName(),handle.getDesc(),itf);
    }

    // Some abstractions (e.g. ChunkAccess) moved between interface and class.
    // Preserve the selector and invocation semantics, including captured method references.
    private boolean invocationKinds(MethodNode method) {
        boolean changed = false;
        for (AbstractInsnNode n : method.instructions) {
            if (n instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)n;
                if (call.name.equals("<init>")) continue;
                Boolean itf = audit.interfaceType(call.owner);
                if (itf == null || call.itf == itf) continue;
                if (call.getOpcode() == INVOKEINTERFACE || call.getOpcode() == INVOKEVIRTUAL)
                    call.setOpcode(itf ? INVOKEINTERFACE : INVOKEVIRTUAL);
                call.itf = itf;
                changed = true;
            } else if (n instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode)n;
                for (int i=0; i<indy.bsmArgs.length; i++) if (indy.bsmArgs[i] instanceof Handle) {
                    Handle before = (Handle)indy.bsmArgs[i];
                    indy.bsmArgs[i] = adaptHandle(before);
                    changed |= before != indy.bsmArgs[i];
                }
            } else if (n instanceof LdcInsnNode && ((LdcInsnNode)n).cst instanceof Handle) {
                Handle before = (Handle)((LdcInsnNode)n).cst;
                ((LdcInsnNode)n).cst = adaptHandle(before);
                changed |= before != ((LdcInsnNode)n).cst;
            }
        }
        return changed;
    }

    byte[] migrate(byte[] bytes, Symbols symbols, InjectionNames injections) {
        if (target.equals(mod.source)) return bytes;
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node,0);
        String owner = mixinOwner(node);
        boolean level = owner.equals(symbols.hostClass("net/minecraft/server/level/ServerLevel"));
        boolean commands = owner.equals(symbols.hostClass(COMMANDS+"Commands"));
        boolean changed = MendingRules.adapt(node,owner,symbols);
        if (modern && ValueRules.adapt(node,owner)) changed=true;
        if (target.equals("26.4") && CommandRules.predicates(node)) changed=true;
        if (target.equals("26.4") && Registration26.suggestions(node)) changed=true;
        if (target.equals("26.4") && (commands || owner.equals(WireRules.WIRE))) {
            Map<String,String> refs=injections==null ? Collections.emptyMap() :
                    injections.selectors.getOrDefault(node.name,Collections.emptyMap());
            if (commands && Registration26.adapt(node,refs)) changed=true;
            if (!commands && WireRules.callbacks(node,refs)) wires.classic=changed=true;
        }
        for (MethodNode m : node.methods) {
            if ((level || commands) && constructorCallback(node,m,owner,level ? 3 : 1)) changed = true;
            if ((target.equals("1.21.1") || modern) && calls121(m,symbols)) changed = true;
            // HeightRules introduces the old exclusive-height calls. Lower them next.
            if (mod.source.equals("1.16.5") && HeightRules.adapt(m,symbols)) changed = true;
            if (modern && CommandRules.adapt(m,target.equals("26.4"))) changed=true;
            if (target.equals("26.4") && wires.calls(m)) changed=true;
            if (invocationKinds(m)) changed = true;
        }
        if (wires.classic) runtime.classicWires=true;
        if (!changed) return bytes;
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
