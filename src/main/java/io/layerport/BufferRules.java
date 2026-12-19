package io.layerport;

import java.io.IOException;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** A direct-state-access buffer factory returns a real object. glGenBuffers alone only reserves a name. */
final class BufferRules implements GameLoader.Pass, Opcodes {
    private static final String GL="org/lwjgl/opengl/GL";
    private static final int COPY_WRITE_BUFFER=0x8F37;
    private static final byte[] TOKEN="glGenBuffers".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private final RuntimeHost host;

    BufferRules(RuntimeHost host) { this.host=host; }

    private static boolean containsToken(byte[] bytes) {
        outer: for (int i=0;i<=bytes.length-TOKEN.length;i++) {
            if (bytes[i]!=TOKEN[0]) continue;
            for (int j=1;j<TOKEN.length;j++) if (bytes[i+j]!=TOKEN[j]) continue outer;
            return true;
        }
        return false;
    }

    private ClassNode read(String internal,Mod mod) throws IOException,ClassNotFoundException {
        if (host.classes.get(internal.replace('/','.'))!=mod) return null;
        ClassNode node=new ClassNode();
        new ClassReader(host.loader.read(internal)).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        return node;
    }

    private static MethodInsnNode direct(MethodNode m,boolean dsa) {
        if (!m.desc.equals("()I") || (m.access & (ACC_STATIC|ACC_PUBLIC))!=ACC_PUBLIC ||
                !m.tryCatchBlocks.isEmpty()) return null;
        MethodInsnNode call=null;
        boolean returned=false;
        for (AbstractInsnNode n : m.instructions) {
            if (n.getOpcode()<0) continue;
            if (call==null && n instanceof MethodInsnNode && n.getOpcode()==INVOKESTATIC) {
                call=(MethodInsnNode)n;
                String owner=GL+(dsa ? "45" : "15");
                if (!(call.owner.equals(owner) || call.owner.equals(owner+"C")) || !call.desc.equals("()I") ||
                        !call.name.equals(dsa ? "glCreateBuffers" : "glGenBuffers")) return null;
            } else if (call!=null && !returned && n.getOpcode()==IRETURN) returned=true;
            else return null;
        }
        return returned ? call : null;
    }

    static boolean adapt(ClassNode node,ClassNode parent,ClassNode sibling) {
        if (parent==null || sibling==null || (parent.access&ACC_INTERFACE)==0 || node.name.equals(sibling.name) ||
                !parent.name.equals(node.nestHostClass) || !parent.name.equals(sibling.nestHostClass) ||
                !node.interfaces.contains(parent.name) || !sibling.interfaces.contains(parent.name) ||
                parent.nestMembers==null || !parent.nestMembers.contains(node.name) || !parent.nestMembers.contains(sibling.name))
            return false;
        for (MethodNode m : node.methods) {
            MethodInsnNode gen=direct(m,false);
            if (gen==null || parent.methods.stream().noneMatch(n -> n.name.equals(m.name) && n.desc.equals(m.desc)
                    && (n.access&ACC_ABSTRACT)!=0) || sibling.methods.stream().noneMatch(n -> n.name.equals(m.name)
                    && direct(n,true)!=null)) continue;
            // Bind once at creation, not once per frame. COPY_WRITE_BUFFER and its
            // binding query share the same token. Keep the previous binding, even if nonzero.
            InsnList steps=new InsnList();
            int previous=m.maxLocals++;
            steps.add(new InsnNode(DUP));
            steps.add(new LdcInsnNode(COPY_WRITE_BUFFER));
            steps.add(new MethodInsnNode(INVOKESTATIC,GL+"11","glGetInteger","(I)I",false));
            steps.add(new VarInsnNode(ISTORE,previous));
            steps.add(new LdcInsnNode(COPY_WRITE_BUFFER));
            steps.add(new InsnNode(SWAP));
            steps.add(new MethodInsnNode(INVOKESTATIC,gen.owner,"glBindBuffer","(II)V",false));
            steps.add(new LdcInsnNode(COPY_WRITE_BUFFER));
            steps.add(new VarInsnNode(ILOAD,previous));
            steps.add(new MethodInsnNode(INVOKESTATIC,gen.owner,"glBindBuffer","(II)V",false));
            m.instructions.insert(gen,steps);
            return true;
        }
        return false;
    }

    @Override public byte[] apply(String name,byte[] bytes) throws IOException,ClassNotFoundException {
        if (name.indexOf('$')<0 || !containsToken(bytes)) return bytes;
        Mod mod=host.classes.get(name);
        if (mod==null) return bytes;
        ClassNode node=new ClassNode();
        new ClassReader(bytes).accept(node,0);
        if (node.nestHostClass==null || !node.interfaces.contains(node.nestHostClass) ||
                node.methods.stream().noneMatch(m -> direct(m,false)!=null)) return bytes;
        ClassNode parent=read(node.nestHostClass,mod);
        if (parent==null || parent.nestMembers==null) return bytes;
        for (String id : parent.nestMembers) {
            if (node.name.equals(id) || !adapt(node,parent,read(id,mod))) continue;
            ClassWriter output=new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(output);
            Main.log("realize GL buffer handles before first use in %s",name);
            return output.toByteArray();
        }
        return bytes;
    }
}
