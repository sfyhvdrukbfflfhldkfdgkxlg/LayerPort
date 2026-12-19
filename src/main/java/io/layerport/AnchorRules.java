package io.layerport;

import java.io.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Bring the structure-local attachment contract to the 1.21.1 and early 26.x targets.
 * Never touch the generic world/entity reader or its integrity checks. */
final class AnchorRules implements GameLoader.Pass,Opcodes {
    private static final String STRUCT="net/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate";
    private static final String POS="Lnet/minecraft/core/BlockPos;";
    private static final String TAG="net/minecraft/nbt/CompoundTag";
    private static final String LEVEL="Lnet/minecraft/world/level/ServerLevelAccessor;";
    private static final String ENTRY=STRUCT.replace('/','.');
    private static final String CORE="net/minecraft/core/BlockPos";
    private static final String VEC="Lnet/minecraft/core/Vec3i;";
    private static final String REPORT="Lnet/minecraft/util/ProblemReporter;";
    private static final String BLOCK="Lnet/minecraft/world/level/block/";

    static void installEarly(GameLoader loader) throws IOException,ClassNotFoundException {
        if (loader.loaded(ENTRY)) throw new IOException("错过结构实体放置转换窗口 "+ENTRY);
        early(ENTRY,loader.read(ENTRY));
        loader.transform.add(ENTRY);
        loader.passes.add(AnchorRules::early);
        Main.log("structure attachment anchors use transformed positions (26.1.2)");
    }

    private static byte[] early(String name,byte[] data) {
        if (!ENTRY.equals(name)) return data;
        ClassNode node=new ClassNode();
        new ClassReader(data).accept(node,0);
        String place="("+LEVEL+POS+BLOCK+"Mirror;"+BLOCK+"Rotation;"+POS+
                "Lnet/minecraft/world/level/levelgen/structure/BoundingBox;Z"+REPORT+")V";
        int matched=0;
        for (MethodNode method:node.methods) if (method.name.equals("placeEntities") && method.desc.equals(place)) {
            int position=-1,copy=-1;
            boolean inside=false;
            for (AbstractInsnNode n:method.instructions.toArray()) {
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode call=(MethodInsnNode)n;
                AbstractInsnNode next=n.getNext(),prev=n.getPrevious();
                if (call.owner.equals(CORE) && call.name.equals("offset") && call.desc.equals("("+VEC+")"+POS)
                        && next!=null && next.getOpcode()==ASTORE && prev.getOpcode()==ALOAD && ((VarInsnNode)prev).var==2) {
                    if (position!=-1) throw new IllegalStateException("Ambiguous template offset");
                    position=((VarInsnNode)next).var;
                }
                if (call.owner.equals("net/minecraft/world/level/levelgen/structure/BoundingBox")
                        && call.name.equals("isInside") && call.desc.equals("("+VEC+")Z")
                        && prev.getOpcode()==ALOAD && ((VarInsnNode)prev).var==position) inside=true;
                if (call.owner.equals(TAG) && call.name.equals("copy") && call.desc.equals("()L"+TAG+";") &&
                        next!=null && next.getOpcode()==ASTORE && prev.getOpcode()==GETFIELD &&
                        ((FieldInsnNode)prev).owner.equals(STRUCT+"$StructureEntityInfo") &&
                        ((FieldInsnNode)prev).name.equals("nbt")) copy=((VarInsnNode)next).var;
                if (!call.owner.equals(STRUCT) || !call.name.equals("createEntityIgnoreException") ||
                        !call.desc.equals("("+REPORT+LEVEL+"L"+TAG+";)Ljava/util/Optional;") || call.getOpcode()!=INVOKESTATIC) continue;
                if (!inside || copy<0 || position<0 || prev.getOpcode()!=ALOAD || ((VarInsnNode)prev).var!=copy)
                    throw new IllegalStateException("Unexpected template copy or unverified position");
                InsnList steps=new InsnList();
                steps.add(new InsnNode(DUP));
                steps.add(new VarInsnNode(ALOAD,position));
                steps.add(new MethodInsnNode(INVOKESTATIC,EngineAdapters.ATTACHMENT.replace('.','/'),"place",
                        "(L"+TAG+";"+POS+")V",false));
                method.instructions.insertBefore(n,steps);
                matched++;
            }
        }
        if (matched!=1) throw new IllegalStateException("26.1.2 template attachment sites="+matched);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    static void install(GameLoader loader) throws IOException,ClassNotFoundException {
        if (loader.loaded(ENTRY)) throw new IOException("错过结构实体放置转换窗口 "+ENTRY);
        AnchorRules pass=new AnchorRules();
        pass.apply(ENTRY,loader.read(ENTRY));
        loader.transform.add(ENTRY);
        loader.passes.add(pass);
        Main.log("structure attachment anchors use post-processor positions (1.21.1)");
    }

    @Override public byte[] apply(String name,byte[] data) {
        if (!ENTRY.equals(name)) return data;
        ClassNode node=new ClassNode();
        new ClassReader(data).accept(node,0);
        int matched=0;
        for (MethodNode m:node.methods) if (m.name.equals("addEntitiesToWorld") &&
                m.desc.equals("("+LEVEL+POS+"Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructurePlaceSettings;)V")) {
            int position=-1,copy=-1;
            boolean processed=false;
            for (AbstractInsnNode n:m.instructions.toArray()) {
                AbstractInsnNode next=n.getNext();
                if (processed && n.getOpcode()==GETFIELD && next!=null && next.getOpcode()==ASTORE) {
                    FieldInsnNode field=(FieldInsnNode)n;
                    if (field.owner.equals(STRUCT+"$StructureEntityInfo") && field.name.equals("blockPos")
                            && field.desc.equals(POS)) position=((VarInsnNode)next).var;
                }
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode call=(MethodInsnNode)n;
                if (call.owner.equals(STRUCT) && call.name.equals("processEntityInfos")) processed=true;
                if (call.owner.equals(TAG) && call.name.equals("copy") && call.desc.equals("()L"+TAG+";") &&
                        next!=null && next.getOpcode()==ASTORE) copy=((VarInsnNode)next).var;
                if (!call.owner.equals(STRUCT) || !call.name.equals("createEntityIgnoreException") ||
                        !call.desc.equals("("+LEVEL+"L"+TAG+";)Ljava/util/Optional;") || call.getOpcode()!=INVOKESTATIC) continue;
                AbstractInsnNode arg=n.getPrevious();
                if (!processed || position<0 || copy<0 || arg.getOpcode()!=ALOAD || ((VarInsnNode)arg).var!=copy)
                    throw new IllegalStateException("无法确认结构实体的副本或坐标");
                InsnList steps=new InsnList();
                steps.add(new InsnNode(DUP));
                steps.add(new VarInsnNode(ALOAD,position));
                steps.add(new MethodInsnNode(INVOKESTATIC,"org/layerport/v121/StructureAnchor","place",
                        "(L"+TAG+";"+POS+")V",false));
                m.instructions.insertBefore(n,steps);
                matched++;
            }
        }
        if (matched!=1) throw new IllegalStateException("结构实体附着坐标转换位置数量 "+matched);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
