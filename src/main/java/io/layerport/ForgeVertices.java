package io.layerport;

import java.io.IOException;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Convert the two verified Forge 47 chains: lit color, or lit textured color.
 * 1.21 commits the last vertex when the next starts or the mesh is built. */
final class ForgeVertices implements Opcodes {
    static final String CONSUMER="com/mojang/blaze3d/vertex/VertexConsumer";
    private static final String OUT="L"+CONSUMER+";";

    private ForgeVertices() {}

    static void apply(MethodNode method) throws IOException {
        int stage=0;
        for (AbstractInsnNode n:method.instructions.toArray()) {
            if (stage!=0 && (n instanceof JumpInsnNode || n instanceof FrameNode ||
                    n instanceof TableSwitchInsnNode || n instanceof LookupSwitchInsnNode))
                throw new IOException("Branched vertex chain in "+method.name);
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode c=(MethodInsnNode)n;
            if (!CONSUMER.equals(c.owner)) continue;
            if (c.getOpcode()!=INVOKEINTERFACE || !c.itf)
                throw new IOException("Unexpected vertex receiver in "+method.name);
            if (stage==0 && c.name.equals("vertex") && c.desc.equals("(Lorg/joml/Matrix4f;FFF)"+OUT)) {
                c.name="addVertex";
                stage=1;
            } else if (stage==1 && c.name.equals("color") && c.desc.equals("(IIII)"+OUT)) {
                c.name="setColor";
                stage=2;
            } else if (stage==2 && c.name.equals("uv") && c.desc.equals("(FF)"+OUT)) {
                c.name="setUv";
                stage=3;
            } else if ((stage==2 || stage==3) && c.name.equals("uv2") && c.desc.equals("(I)"+OUT)) {
                c.name="setLight";
                stage=4;
            } else if (stage==4 && c.name.equals("endVertex") && c.desc.equals("()V")) {
                AbstractInsnNode last=c.getPrevious();
                while (last instanceof LabelNode || last instanceof LineNumberNode) last=last.getPrevious();
                if (!(last instanceof MethodInsnNode) || !CONSUMER.equals(((MethodInsnNode)last).owner) ||
                        !((MethodInsnNode)last).name.equals("setLight"))
                    throw new IOException("Non-adjacent vertex boundary in "+method.name);
                // The final setter returns the consumer. The old endVertex consumed it.
                method.instructions.set(c,new InsnNode(POP));
                stage=0;
            } else throw new IOException("Unknown vertex sequence in "+method.name+" at "+c.name+c.desc);
        }
        if (stage!=0) throw new IOException("Incomplete vertex in "+method.name);
    }
}
