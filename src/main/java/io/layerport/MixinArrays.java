package io.layerport;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Workaround for transformSingleDescriptor in the pinned Mixin 0.8.7.
 * Its primitive array check calls Type.getType("n") for the reference descriptor [Ln;.
 * Carry the intact descriptor to distinguish primitive arrays from one-letter objects.
 * No injection requirement, error policy, class mapping or mod bytecode is changed here.
 */
public final class MixinArrays {
    public static Type component(String element, String descriptor) {
        return descriptor.endsWith(";") ? Type.getObjectType(element) : Type.getType(element);
    }

    public static byte[] adapt(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node,0);
        int sites = 0;
        for (MethodNode m : node.methods) {
            if (!m.name.equals("transformSingleDescriptor") || !m.desc.equals("(Ljava/lang/String;Z)Ljava/lang/String;"))
                continue;
            for (AbstractInsnNode n : m.instructions.toArray()) if (n instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)n;
                if (call.getOpcode() != Opcodes.INVOKESTATIC || !call.owner.equals("org/objectweb/asm/Type") ||
                    !call.name.equals("getType") || !call.desc.equals("(Ljava/lang/String;)Lorg/objectweb/asm/Type;"))
                    continue;
                if (!(n.getPrevious() instanceof VarInsnNode) || ((VarInsnNode)n.getPrevious()).var != 5)
                    throw new IllegalStateException("Unsupported Mixin array operand");
                m.instructions.insertBefore(n,new VarInsnNode(Opcodes.ALOAD, 1));
                call.owner = "io/layerport/MixinArrays";
                call.name = "component";
                call.desc = "(Ljava/lang/String;Ljava/lang/String;)Lorg/objectweb/asm/Type;";
                sites++;
            }
        }
        if (sites != 1) throw new IllegalStateException("Mixin array check mismatch " + sites);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
