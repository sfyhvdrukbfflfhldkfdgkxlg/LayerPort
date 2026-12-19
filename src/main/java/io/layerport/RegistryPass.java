package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Versioned calls at content creation, before freeze, and on creative tab regeneration. */
final class RegistryPass implements GameLoader.Pass, Opcodes {
    private static final String API = "io/layerport/Registers";
    private final RegistryHost state;
    private final String init, tab, furnace;
    private static final String ITEM = "net.minecraft.world.item.Item", BLOCK = "net.minecraft.world.level.block.Block";

    RegistryPass(RegistryHost state) {
        this.state = state;
        init = state.current ? "net.minecraft.core.registries.BuiltinRegistryBuilder" : state.twenty ? "jb" : "lt";
        tab = state.current ? "net.minecraft.world.item.CreativeModeTab" : state.twenty ? "cef" : "cta";
        furnace = state.current ? "" : state.twenty ? "czc" : "dpv";
    }

    void install(GameLoader loader) {
        loader.passes.add(this);
        loader.transform.add(init);
        loader.transform.add(tab);
        if (!furnace.isEmpty()) loader.transform.add(furnace);
        if (state.current) { loader.transform.add(ITEM); loader.transform.add(BLOCK); }
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, API,name,desc,false);
    }

    @Override public byte[] apply(String name, byte[] bytes) {
        if (!name.equals(init) && !name.equals(tab) && !name.equals(furnace) &&
                !(state.current && (name.equals(ITEM) || name.equals(BLOCK)))) return bytes;
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node,0);
        int matched = 0;
        for (MethodNode m : node.methods) {
            if (name.equals(init) && m.desc.equals("()V") && m.name.equals(state.current ? "bootStrap" : "a")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode target = (MethodInsnNode)n;
                    if (target.owner.equals(node.name) && target.desc.equals("()V") &&
                            target.name.equals(state.current ? "createContents" : "b")) {
                        m.instructions.insert(n,new MethodInsnNode(INVOKESTATIC,"io/layerport/RuntimeHost",
                            "registerContent","()V",false));
                        matched++;
                    }
                }
            }
            if (name.equals(tab) && m.desc.equals("(L" + node.name + (state.current ? "$ItemDisplayParameters;)V" : "$d;)V")) &&
                    m.name.equals(state.current ? "buildContents" : "a")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode target = (MethodInsnNode)n;
                    if (target.getOpcode() != INVOKEINTERFACE || !target.name.equals("accept") ||
                            !target.owner.startsWith(node.name + "$")) continue;
                    AbstractInsnNode prior = n.getPrevious();
                    if (!(prior instanceof VarInsnNode) || prior.getOpcode() != ALOAD)
                        throw new IllegalStateException("无法定位创造栏收集器 " + name);
                    InsnList ins = new InsnList();
                    ins.add(new VarInsnNode(ALOAD,0));
                    ins.add(new VarInsnNode(ALOAD, ((VarInsnNode)prior).var));
                    ins.add(call("onTab","(Ljava/lang/Object;Ljava/lang/Object;)V"));
                    m.instructions.insert(n,ins);
                    matched++;
                }
            }
            if (name.equals(furnace) && m.name.equals(state.twenty ? "f" : "g") && m.desc.equals("()Ljava/util/Map;")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() == ARETURN) {
                    InsnList ins = new InsnList();
                    ins.add(new InsnNode(DUP));
                    ins.add(call("onFuel","(Ljava/util/Map;)V"));
                    m.instructions.insertBefore(n,ins);
                }
                matched++;
            }
            if (name.equals(BLOCK) && m.name.equals("<init>") &&
                    m.desc.equals("(Lnet/minecraft/world/level/block/state/BlockBehaviour$Properties;)V")) {
                InsnList ins = new InsnList();
                ins.add(new VarInsnNode(ALOAD,1));
                ins.add(call("onBlock","(Ljava/lang/Object;)V"));
                m.instructions.insert(ins);
                matched++;
            }
            if (name.equals(ITEM) && m.name.equals("<init>") && m.desc.equals("(Lnet/minecraft/world/item/Item$Properties;)V")) {
                for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                    MethodInsnNode target = (MethodInsnNode)n;
                    if (target.getOpcode() != INVOKESPECIAL || !target.name.equals("<init>") ||
                            !target.owner.equals(node.superName)) continue;
                    InsnList ins = new InsnList();
                    ins.add(new VarInsnNode(ALOAD,0));
                    ins.add(new VarInsnNode(ALOAD,1));
                    ins.add(call("onItem","(Ljava/lang/Object;Ljava/lang/Object;)V"));
                    m.instructions.insert(n,ins);
                    matched++;
                }
            }
        }
        if (matched != 1) throw new IllegalStateException("注册钩子 " + name + " 命中 " + matched + " 次");
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        Main.log("registry hook %s", name);
        return writer.toByteArray();
    }

    // Only classify a constant when the post-Mixin method consists of a literal and IRETURN.
    byte[] inspectFuel(String name, byte[] bytes) {
        if (!state.runtime.classes.containsKey(name)) return bytes;
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node,ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        for (MethodNode m : node.methods) if (m.name.equals("getBurnTime") && m.desc.endsWith(")I") &&
                Type.getArgumentCount(m.desc) == 2 && (m.access & ACC_STATIC) == 0) {
            List<AbstractInsnNode> code = new ArrayList<>();
            for (AbstractInsnNode n : m.instructions) if (n.getOpcode() >= 0) code.add(n);
            Integer value = null;
            if (code.size() == 2 && code.get(1).getOpcode() == IRETURN) {
                AbstractInsnNode n = code.get(0);
                if (n.getOpcode() >= ICONST_M1 && n.getOpcode() <= ICONST_5) value = n.getOpcode() - ICONST_0;
                else if (n.getOpcode() == SIPUSH || n.getOpcode() == BIPUSH) value = ((IntInsnNode)n).operand;
                else if (n instanceof LdcInsnNode && ((LdcInsnNode)n).cst instanceof Integer)
                    value = (Integer)((LdcInsnNode)n).cst;
            }
            if (value == null) state.dynamicFuel.add(name);
            else state.constantFuel.put(name,value);
        }
        return bytes;
    }
}
