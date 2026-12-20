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
    private static final String CARPET_BLOCK="carpet/fakes/BlockPistonBehaviourInterface";
    private final boolean directional;

    private PistonRules(boolean directional) { this.directional=directional; }

    static void install(GameLoader loader,List<Mod> modules) throws java.io.IOException,ClassNotFoundException {
        // These two releases target different layers of the same piston check.
        // Only Carpet's exact custom-block contract permits this dispatch.
        boolean carpet=modules.stream().anyMatch(m->"carpet".equals(m.id) &&
                "079fc8a4e073eb24b010ffcc588e59f93b984143e17d8ef19fbb0b6aff0f19d9".equals(m.sha256));
        boolean moonlight=modules.stream().anyMatch(m->"moonlight".equals(m.id) &&
                "3cb653f1ff215ab01baedd55cf372c42b5b56a8118ea1d1c7b0d3d0ebb0e3683".equals(m.sha256));
        if (carpet && modules.stream().anyMatch(m->"supplementaries".equals(m.id) &&
                "ba067ea6bf840b7fe8cf5d5c0085cc771046efa1e1c34023857f6a984ce15451".equals(m.sha256))) {
            String name="carpet.mixins.PistonBaseBlock_movableBEMixin";
            byte[] linked=loader.prepared.get(name);
            if (linked==null) throw new IllegalStateException("Missing linked "+name);
            loader.prepared.put(name,shareMovingEntity(linked));
            String mover="net.mehvahdjukaar.supplementaries.mixins.PistonBaseBlockMixin";
            loader.prepared.put(mover,selectMover(loader.read(mover)));
        }
        loader.passes.add(new PistonRules(carpet && moonlight));
    }

    // Carpet detaches the inventory before the platform's setter. Capturing it
    // again at the setter would overwrite the carried inventory with an empty
    // one. Only change the two piston decisions, leaving other movers alone.
    private static byte[] selectMover(byte[] original) {
        ClassNode mixin=new ClassNode();
        new ClassReader(original).accept(mixin,0);
        Set<String> decisions=new HashSet<>(Arrays.asList("supp$allowBlockEntityPush","supp$captureBeForPistonMove"));
        for (MethodNode m:mixin.methods) {
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n.getOpcode()!=INVOKESTATIC) continue;
                MethodInsnNode call=(MethodInsnNode)n;
                if (!call.owner.equals("net/mehvahdjukaar/supplementaries/common/misc/block_movement/BlockMovementHelper")
                        || !call.name.equals("isBEMovementHandledByUs") || !call.desc.equals("()Z")) continue;
                if (!decisions.remove(m.name)) throw new IllegalStateException("Unexpected piston decision in "+m.name);
                InsnList guard=new InsnList();
                guard.add(new FieldInsnNode(GETSTATIC,"carpet/CarpetSettings","movableBlockEntities","Z"));
                guard.add(new InsnNode(ICONST_1));
                guard.add(new InsnNode(IXOR));
                guard.add(new InsnNode(IAND));
                m.instructions.insert(n,guard);
            }
        }
        if (!decisions.isEmpty()) throw new IllegalStateException("Missing piston decisions "+decisions);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        mixin.accept(writer);
        return writer.toByteArray();
    }

    /**
     * Carpet replaces the first moving entity factory with a null placeholder,
     * suppresses the setter and creates its own entity in a local-capture hook.
     * Supplementaries needs the real result in both wrappers. Keep the factory
     * and setter intact, and attach Carpet's detached entity to that same result.
     */
    private static byte[] shareMovingEntity(byte[] linked) {
        ClassNode mixin=new ClassNode();
        new ClassReader(linked).accept(mixin,0);
        Set<String> replace=new HashSet<>(Arrays.asList("returnNull","dontDoAnything","setBlockEntityWithCarried"));
        int initial=mixin.methods.size();
        mixin.methods.removeIf(m->replace.remove(m.name));
        String slot="list1_BlockEntities";
        if (!replace.isEmpty() || initial-mixin.methods.size()!=3 ||
                mixin.fields.stream().noneMatch(f->slot.equals(f.name) && "Ljava/lang/ThreadLocal;".equals(f.desc)))
            throw new IllegalStateException("Unsupported Carpet moving entity hooks");
        String entity="net/minecraft/world/level/block/entity/BlockEntity";
        String be="L"+entity+";";
        String face="carpet/fakes/PistonBlockEntityInterface";
        String factory="Lnet/minecraft/world/level/block/piston/MovingPistonBlock;newMovingBlockEntity("+
                "Lnet/minecraft/core/BlockPos;"+STATE+STATE+"Lnet/minecraft/core/Direction;ZZ)"+be;
        MethodNode hook=new MethodNode(ACC_PRIVATE,"layerport$attachCarried","("+be+"I)"+be,null,null);
        AnnotationVisitor change=hook.visitAnnotation("Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",true);
        change.visitArray("method").visit(null,"moveBlocks");
        change.visit("require",1);
        change.visit("allow",1);
        AnnotationVisitor at=change.visitArray("at").visitAnnotation(null,"Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value","INVOKE");
        at.visit("target",factory);
        at.visit("ordinal",0);
        // In the locked 21.1.268 method slot 14 indexes the pushed states
        // in reverse order. Slot 13 is the separate neighbour-update cursor.
        hook.visitParameterAnnotation(1,"Lcom/llamalad7/mixinextras/sugar/Local;",false).visit("index",14);
        Label end=new Label();
        hook.visitFieldInsn(GETSTATIC,"carpet/CarpetSettings","movableBlockEntities","Z");
        hook.visitJumpInsn(IFEQ,end);
        hook.visitVarInsn(ALOAD,1);
        hook.visitTypeInsn(CHECKCAST,face);
        hook.visitVarInsn(ALOAD,0);
        hook.visitFieldInsn(GETFIELD,mixin.name,slot,"Ljava/lang/ThreadLocal;");
        hook.visitMethodInsn(INVOKEVIRTUAL,"java/lang/ThreadLocal","get","()Ljava/lang/Object;",false);
        hook.visitTypeInsn(CHECKCAST,"java/util/List");
        hook.visitVarInsn(ILOAD,2);
        hook.visitMethodInsn(INVOKEINTERFACE,"java/util/List","get","(I)Ljava/lang/Object;",true);
        hook.visitTypeInsn(CHECKCAST,entity);
        hook.visitMethodInsn(INVOKEINTERFACE,face,"setCarriedBlockEntity","("+be+")V",true);
        hook.visitLabel(end);
        hook.visitFrame(F_SAME,0,null,0,null);
        hook.visitVarInsn(ALOAD,1);
        hook.visitInsn(ARETURN);
        mixin.methods.add(hook);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        mixin.accept(writer);
        Main.log("API121 shared moving piston entity for Carpet and Supplementaries");
        return writer.toByteArray();
    }

    private static void customBlock(InsnList code,LabelNode platform) {
        code.add(stateTest("getBlock","()Lnet/minecraft/world/level/block/Block;"));
        code.add(new TypeInsnNode(INSTANCEOF,CARPET_BLOCK));
        code.add(new JumpInsnNode(IFEQ,platform));
    }

    private void stickySite(InsnList list,AbstractInsnNode site) {
        MethodInsnNode vanilla=new MethodInsnNode(INVOKESTATIC,RESOLVER,"isSticky",ONE,false);
        if (!directional) {
            list.set(site,vanilla);
            return;
        }
        // Moonlight wraps the original call in its caller, not in isSticky.
        // Evaluate the receiver once even when it comes from a level query.
        LabelNode platform=new LabelNode(), done=new LabelNode();
        InsnList code=new InsnList();
        code.add(new InsnNode(DUP));
        customBlock(code,platform);
        code.add(vanilla);
        code.add(new JumpInsnNode(GOTO,done));
        code.add(platform);
        list.insertBefore(site,code);
        list.insert(site,done);
    }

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

    private AbstractInsnNode pair(MethodNode method,AbstractInsnNode n) {
        InsnList list=method.instructions;
        // a.canStickTo(b) && b.canStickTo(a), identical false successor.
        // The two loads can be separated from their call by debug line
        // boundaries. Keep those, and reject any stack-map merge. The part
        // removed below must be contiguous and have no incoming labels.
        AbstractInsnNode b=operandBefore(n), a=operandBefore(b);
        if (!load(a) || !load(b)) return null;
        AbstractInsnNode first=n.getNext();
        if (!(first instanceof JumpInsnNode) || first.getOpcode()!=IFEQ) return null;
        AbstractInsnNode r=first.getNext(), s=r==null?null:r.getNext();
        if (!load(r) || !load(s) || ((VarInsnNode)r).var!=((VarInsnNode)b).var ||
                ((VarInsnNode)s).var!=((VarInsnNode)a).var) return null;
        AbstractInsnNode second=s.getNext();
        if (!stateCall(second,"canStickTo",ONE)) return null;
        AbstractInsnNode test=second.getNext();
        if (!(test instanceof JumpInsnNode) || test.getOpcode()!=IFEQ ||
                ((JumpInsnNode)first).label!=((JumpInsnNode)test).label) return null;
        MethodInsnNode vanilla=new MethodInsnNode(INVOKESTATIC,RESOLVER,"canStickToEachOther",BOTH,false);
        if (directional) {
            // The line walk tests the trailing state first. A branch tests
            // the neighbour first, so its centre is the second operand.
            // Keep BOTH platform calls and their ordinals in the original
            // method, where Moonlight captures the live direction local.
            InsnList code=new InsnList();
            LabelNode platform=new LabelNode(), accepted=new LabelNode();
            int left=((VarInsnNode)a).var, right=((VarInsnNode)b).var;
            code.add(new VarInsnNode(ALOAD,method.name.equals("addBlockLine")?left:right));
            customBlock(code,platform);
            code.add(new VarInsnNode(ALOAD,left));
            code.add(new VarInsnNode(ALOAD,right));
            code.add(vanilla);
            code.add(new JumpInsnNode(IFEQ,((JumpInsnNode)test).label));
            code.add(new JumpInsnNode(GOTO,accepted));
            code.add(platform);
            list.insertBefore(a,code);
            list.insert(test,accepted);
        } else {
            for (AbstractInsnNode x : Arrays.asList(first,r,s,second)) list.remove(x);
            list.set(n,vanilla);
        }
        return test;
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
                    stickySite(m.instructions,n);
                    singles++;
                    n=next;
                } else if (stateCall(n,"canStickTo",ONE)) {
                    AbstractInsnNode test=pair(m,n);
                    if (test==null || !pairs.add(m.name))
                        throw new IllegalStateException("Unrecognized piston adhesion operations "+m.name);
                    n=test.getNext();
                } else n=n.getNext();
            }
        }
        if (singles!=3 || !pairs.equals(new HashSet<>(Arrays.asList("addBranchingBlocks","addBlockLine"))))
            throw new IllegalStateException("Piston operation count mismatch "+singles+" "+pairs);
        cls.methods.add(sticky());
        cls.methods.add(canStick());
        ClassWriter writer=new ClassWriter(directional?ClassWriter.COMPUTE_FRAMES:ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        Main.log("API121 piston adhesion boundaries: %d state queries, %d two-way checks",singles,pairs.size());
        if (directional) Main.log("API121 preserved Moonlight directional piston calls alongside Carpet");
        return writer.toByteArray();
    }
}
