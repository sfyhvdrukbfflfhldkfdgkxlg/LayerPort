package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/**
 * On 1.21.1 the patched piston resolver inlines two independent block-state
 * adhesion queries at each join, so modded materials can veto either direction.
 * Reconstitute the vanilla call boundaries for injectors. The bodies still use
 * the platform queries and short circuit in their original order.
 */
final class PistonRules implements GameLoader.Pass, Opcodes {
    static final String RESOLVER="net/minecraft/world/level/block/piston/PistonStructureResolver";
    private static final String BLOCK="net/minecraft/world/level/block/state/BlockState";
    private static final String STATE="L"+BLOCK+";";
    private static final String ONE="("+STATE+")Z";
    private static final String BOTH="("+STATE+STATE+")Z";

    private static boolean stateCall(AbstractInsnNode insn,String name,String descriptor) {
        if (!(insn instanceof MethodInsnNode)) return false;
        MethodInsnNode call=(MethodInsnNode)insn;
        return call.getOpcode()==INVOKEVIRTUAL && call.owner.equals(BLOCK) &&
                name.equals(call.name) && descriptor.equals(call.desc);
    }

    private static boolean load(AbstractInsnNode n) {
        return n instanceof VarInsnNode && n.getOpcode()==ALOAD;
    }

    private static MethodInsnNode stateTest(String test,String desc) {
        return new MethodInsnNode(INVOKEVIRTUAL,BLOCK,test,desc,false);
    }

    private static MethodNode sticky() {
        MethodNode body=new MethodNode(ACC_PRIVATE|ACC_STATIC,"isSticky",ONE,null,null);
        body.instructions.add(new VarInsnNode(ALOAD,0));
        body.instructions.add(stateTest("isStickyBlock","()Z"));
        body.instructions.add(new InsnNode(IRETURN));
        return body;
    }

    private static MethodNode canStick() {
        MethodNode body=new MethodNode(ACC_PRIVATE|ACC_STATIC,"canStickToEachOther",BOTH,null,null);
        LabelNode no=new LabelNode();
        for (int i=0;i<2;i++) {
            body.instructions.add(new VarInsnNode(ALOAD,i));
            body.instructions.add(new VarInsnNode(ALOAD,1-i));
            body.instructions.add(stateTest("canStickTo",ONE));
            if (i==0) body.instructions.add(new JumpInsnNode(IFEQ,no));
        }
        body.instructions.add(new InsnNode(IRETURN));
        body.instructions.add(no);
        body.instructions.add(new FrameNode(F_SAME,0,null,0,null));
        body.instructions.add(new InsnNode(ICONST_0));
        body.instructions.add(new InsnNode(IRETURN));
        return body;
    }

    private static AbstractInsnNode operandBefore(AbstractInsnNode n) {
        if (n==null) return null;
        AbstractInsnNode previous=n.getPrevious();
        while (previous instanceof LabelNode || previous instanceof LineNumberNode) previous=previous.getPrevious();
        return previous;
    }

    private static boolean equivalent(InsnList list,AbstractInsnNode n) {
        // a.canStickTo(b) && b.canStickTo(a), identical false successor.
        // The two loads can be separated from their call by debug line
        // boundaries. Keep those, and reject any stack-map merge. The part
        // removed below must be contiguous and have no incoming labels.
        AbstractInsnNode b=operandBefore(n), a=operandBefore(b);
        if (!load(a) || !load(b)) return false;
        AbstractInsnNode first=n.getNext();
        if (!(first instanceof JumpInsnNode) || first.getOpcode()!=IFEQ) return false;
        AbstractInsnNode r=first.getNext(), s=r==null?null:r.getNext();
        if (!load(r) || !load(s) || ((VarInsnNode)r).var!=((VarInsnNode)b).var ||
                ((VarInsnNode)s).var!=((VarInsnNode)a).var) return false;
        AbstractInsnNode second=s.getNext();
        if (!stateCall(second,"canStickTo",ONE)) return false;
        AbstractInsnNode test=second.getNext();
        if (!(test instanceof JumpInsnNode) || test.getOpcode()!=IFEQ ||
                ((JumpInsnNode)first).label!=((JumpInsnNode)test).label) return false;
        for (AbstractInsnNode x : Arrays.asList(first,r,s,second)) list.remove(x);
        list.set(n,new MethodInsnNode(INVOKESTATIC,RESOLVER,"canStickToEachOther",BOTH,false));
        return true;
    }

    @Override public byte[] apply(String binaryName,byte[] bytes) {
        if (!binaryName.equals("net.minecraft.world.level.block.piston.PistonStructureResolver")) return bytes;
        ClassNode cls=new ClassNode();
        new ClassReader(bytes).accept(cls,0);
        int singles=0;
        Set<String> pairs=new HashSet<>();
        for (MethodNode m:cls.methods) {
            if (m.name.equals("isSticky") || m.name.equals("canStickToEachOther"))
                throw new IllegalStateException("Unexpected existing piston operation "+m.name);
            for (AbstractInsnNode n=m.instructions.getFirst();n!=null;) {
                if (stateCall(n,"isStickyBlock","()Z")) {
                    AbstractInsnNode next=n.getNext();
                    m.instructions.set(n,new MethodInsnNode(INVOKESTATIC,RESOLVER,"isSticky",ONE,false));
                    singles++;
                    n=next;
                } else if (stateCall(n,"canStickTo",ONE)) {
                    AbstractInsnNode load=n.getPrevious();
                    if (!equivalent(m.instructions,n) || !pairs.add(m.name))
                        throw new IllegalStateException("Unrecognized piston adhesion operations "+m.name);
                    n=load.getNext().getNext();
                } else n=n.getNext();
            }
        }
        if (singles!=3 || !pairs.equals(new HashSet<>(Arrays.asList("addBranchingBlocks","addBlockLine"))))
            throw new IllegalStateException("Piston operation count mismatch "+singles+" "+pairs);
        cls.methods.add(sticky());
        cls.methods.add(canStick());
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        Main.log("API121 piston adhesion boundaries: %d state queries, %d two-way checks",singles,pairs.size());
        return writer.toByteArray();
    }
}
