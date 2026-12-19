package io.layerport;

import java.io.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Attach structure types after the game's own registrations and before freeze. */
final class StructureHooks implements GameLoader.Pass,Opcodes {
    private static final String TYPE="net.minecraft.world.level.levelgen.structure.StructureType";
    private final boolean scattered,jigsaw;

    StructureHooks(boolean scattered,boolean jigsaw) {
        if (!scattered && !jigsaw) throw new IllegalArgumentException("No structure type requested");
        this.scattered=scattered;
        this.jigsaw=jigsaw;
    }

    static void install(GameLoader loader,boolean scattered,boolean jigsaw) throws IOException {
        if (loader.loaded(TYPE)) throw new IOException("错过注册窗口 "+TYPE);
        StructureHooks pass=new StructureHooks(scattered,jigsaw);
        try {
            pass.apply(TYPE,loader.read(TYPE));
        } catch (ClassNotFoundException ex) { throw new IOException(ex); }
        loader.transform.add(TYPE);
        loader.passes.add(pass);
    }

    @Override public byte[] apply(String name,byte[] bytes) {
        if (!TYPE.equals(name)) return bytes;
        ClassNode cls=new ClassNode();
        new ClassReader(bytes).accept(cls,0);
        int matched=0;
        for (MethodNode m:cls.methods) if (m.name.equals("<clinit>") && m.desc.equals("()V")) {
            for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==RETURN) {
                InsnList steps=new InsnList();
                steps.add(new InsnNode(scattered ? ICONST_1 : ICONST_0));
                steps.add(new InsnNode(jigsaw ? ICONST_1 : ICONST_0));
                steps.add(new MethodInsnNode(INVOKESTATIC,EngineAdapters.STRUCTURES.replace('.','/'),
                        "install","(ZZ)V",false));
                m.instructions.insertBefore(n,steps);
                matched++;
            }
        }
        if (matched!=1) throw new IllegalStateException("26.4 structure registration sites="+matched);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        return writer.toByteArray();
    }
}
