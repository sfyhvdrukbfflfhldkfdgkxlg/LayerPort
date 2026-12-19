package io.layerport;

import java.io.IOException;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/**
 * JEI 19.76.1.484 starts a new CodecHelper for each connected recipe session,
 * but its global lazy recipe holder captures the level on the first encoding.
 * That may be a later world, or the title screen when deferred I/O flushes.
 * Bind JEI's own codec factory once per helper at plugin startup instead.
 */
final class SessionRecipeCodec implements GameLoader.Pass, Opcodes {
    private static final String NAME="mezz.jei.library.helpers.CodecHelper";
    private static final String INPUT="07eb6ca13e01712591131559a717a006c7283caef6ab935e790d431e507b0432";
    private static final String FIELD="RECIPE_HOLDER_CODEC";
    private static final String CODEC="Lcom/mojang/serialization/Codec;";

    @Override public byte[] apply(String name,byte[] bytes) throws IOException {
        if (!NAME.equals(name) || !INPUT.equals(IO.hash(bytes))) return bytes;
        ClassNode node=new ClassNode();
        new ClassReader(bytes).accept(node,0);
        Handle factory=null;
        int fields=0,reads=0,writes=0;
        for (FieldNode field:node.fields) if (FIELD.equals(field.name) && CODEC.equals(field.desc)) {
            field.access &= ~ACC_STATIC;
            fields++;
        }
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof FieldInsnNode)) continue;
            FieldInsnNode ref=(FieldInsnNode)n;
            if (!node.name.equals(ref.owner) || !FIELD.equals(ref.name)) continue;
            if (ref.getOpcode()==GETSTATIC && m.name.equals("getRecipeHolderCodec")) {
                m.instructions.insertBefore(n,new VarInsnNode(ALOAD,0));
                ref.setOpcode(GETFIELD);
                reads++;
            } else if (ref.getOpcode()==PUTSTATIC && m.name.equals("<clinit>")) {
                MethodInsnNode lazy=(MethodInsnNode)n.getPrevious();
                InvokeDynamicInsnNode supplier=(InvokeDynamicInsnNode)lazy.getPrevious();
                factory=(Handle)supplier.bsmArgs[1];
                if (!lazy.owner.equals("com/mojang/serialization/Codec") || !lazy.name.equals("lazyInitialized")
                        || !factory.getOwner().equals(node.name) || factory.getTag()!=H_INVOKESTATIC
                        || !factory.getDesc().equals("()"+CODEC))
                    throw new IOException("Unexpected JEI recipe codec initializer");
                m.instructions.remove(supplier);
                m.instructions.remove(lazy);
                m.instructions.remove(n);
            } else throw new IOException("Unexpected JEI recipe holder access");
        }
        if (factory==null || fields!=1 || reads!=1) throw new IOException("Missing JEI recipe codec binding");
        for (MethodNode m:node.methods) if (m.name.equals("<init>"))
            for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==RETURN) {
                InsnList bind=new InsnList();
                bind.add(new VarInsnNode(ALOAD,0));
                bind.add(new MethodInsnNode(INVOKESTATIC,node.name,factory.getName(),factory.getDesc(),false));
                bind.add(new FieldInsnNode(PUTFIELD,node.name,FIELD,CODEC));
                m.instructions.insertBefore(n,bind);
                writes++;
            }
        if (writes!=1) throw new IOException("Unexpected JEI recipe helper constructor");
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        Main.log("Bound JEI recipe holder codec to the connected recipe session");
        return writer.toByteArray();
    }
}
