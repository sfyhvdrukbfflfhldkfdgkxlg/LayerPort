package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Pre-orientation wire callbacks on the classic 26.4 evaluator. */
final class WireRules implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String LEVEL=MC+"world/level/", BLOCK=LEVEL+"block/";
    static final String WIRE=BLOCK+"RedstoneWireBlock";
    private static final String WORLD="L"+LEVEL+"Level;", SERVER="L"+MC+"server/level/ServerLevel;";
    private static final String STATE="L"+BLOCK+"state/BlockState;", KIND="L"+BLOCK+"Block;";
    private static final String POS="L"+MC+"core/BlockPos;", ORIENT="L"+LEVEL+"redstone/Orientation;";
    private static final String UPDATE=WORLD+POS+STATE, CHANGE=STATE+WORLD+POS+STATE+"Z";
    private static final String NEIGHBOR=STATE+WORLD+POS+KIND, NOTIFY=LEVEL+"redstone/NeighborUpdater";

    static boolean callbacks(ClassNode node,Map<String,String> refs) {
        boolean changed=false;
        for (MethodNode m:node.methods) {
            CallbackShape a=CallbackShape.read(m,WIRE,refs);
            if (a==null) continue;
            if (a.matches("updatePowerStrength",UPDATE,"HEAD")) {
                a.move(node,WIRE,"updatePowerStrength",UPDATE+ORIENT+"Z",false,0,1,2,3,6);
            } else if (a.matches("neighborChanged",NEIGHBOR+POS+"Z","HEAD")) {
                // BlockPos (source) no longer exists. Never reinterpret it as an orientation.
                a.move(node,WIRE,"neighborChanged",NEIGHBOR+ORIENT+"Z",false,0,1,2,3,4,-1,6,7);
            } else if (a.matches("onPlace",CHANGE,"INVOKE") || a.matches("onRemove",CHANGE,"INVOKE")) {
                String prefix="L"+WIRE+";updatePowerStrength("+UPDATE;
                if (!(prefix+")V").equals(a.invoke)) continue;
                if (a.matches("onPlace",CHANGE,"INVOKE"))
                    a.move(node,WIRE,"onPlace",CHANGE,false,0,1,2,3,4,5,6);
                else
                    a.move(node,WIRE,"affectNeighborsAfterRemoval",STATE+SERVER+POS+"Z",false,0,1,2,3,-1,4,5);
                a.at.values.set(a.at.values.indexOf("target")+1,prefix+ORIENT+"Z)V");
            } else continue;
            changed=true;
        }
        return changed;
    }

    private static boolean local(AbstractInsnNode n,int index) {
        return n.getOpcode()==ALOAD && ((VarInsnNode)n).var==index;
    }

    // Only the straight-line forwarding helper (updater, node.pos, block, source).
    // For classic wire updates, 26.4 itself passes null as the absent orientation.
    private static boolean notify(MethodNode m,MethodInsnNode call) {
        if ((m.access & (ACC_PRIVATE|ACC_STATIC))!=ACC_PRIVATE ||
                !m.desc.endsWith(";"+POS+KIND+")V") || Type.getArgumentCount(m.desc)!=3) return false;
        List<AbstractInsnNode> code=new ArrayList<>();
        for (AbstractInsnNode n:m.instructions) if (n.getOpcode()>=0) code.add(n);
        if (code.size()!=8 || code.get(6)!=call || !local(code.get(0),0) || !local(code.get(2),1) ||
                !local(code.get(4),3) || !local(code.get(5),2) || code.get(7).getOpcode()!=RETURN ||
                code.get(1).getOpcode()!=GETFIELD || code.get(3).getOpcode()!=GETFIELD ||
                !((FieldInsnNode)code.get(1)).desc.equals("L"+NOTIFY+";") ||
                !((FieldInsnNode)code.get(3)).desc.equals(POS)) return false;
        m.instructions.set(code.get(5),new InsnNode(ACONST_NULL));
        call.desc="("+POS+KIND+ORIENT+")V";
        return true;
    }

    // Keep both positions and every side effect. The old LevelAccessor was
    // responsible for reads, scheduled ticks and randomness. On 26.4 the
    // callee takes those three services separately.
    private static void shape(MethodNode m,MethodInsnNode call) {
        int first=m.maxLocals;
        m.maxLocals+=5;
        InsnList steps=new InsnList();
        for (int i=4;i>=0;i--) steps.add(new VarInsnNode(ASTORE,first+i));
        for (int i:new int[]{2,2,3,0,4,1,2}) steps.add(new VarInsnNode(ALOAD,first+i));
        String random="L"+MC+"util/RandomSource;";
        steps.add(new MethodInsnNode(INVOKEINTERFACE,LEVEL+"LevelAccessor","getRandom","()"+random,true));
        m.instructions.insertBefore(call,steps);
        call.desc="(L"+LEVEL+"LevelReader;L"+LEVEL+"ScheduledTickAccess;"+POS+"L"+MC+
                "core/Direction;"+POS+STATE+random+")"+STATE;
    }

    boolean classic;
    boolean calls(MethodNode m) {
        boolean changed=false;
        for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call=(MethodInsnNode)n;
            AbstractInsnNode prev=n.getPrevious();
            if (call.getOpcode()==INVOKEVIRTUAL && call.name.equals("is") &&
                    call.owner.equals(BLOCK+"state/BlockState") && call.desc.equals("("+KIND+")Z")) {
                call.desc="(Ljava/lang/Object;)Z";
            } else if ((call.getOpcode()==INVOKEVIRTUAL || call.getOpcode()==INVOKEINTERFACE) &&
                    call.name.equals("setUnsaved") && call.owner.equals(LEVEL+"chunk/ChunkAccess") &&
                    call.desc.equals("(Z)V") && prev!=null && prev.getOpcode()==ICONST_1) {
                m.instructions.remove(prev);
                call.name="markUnsaved";
                call.desc="()V";
            } else if (call.getOpcode()==INVOKESTATIC && call.owner.equals(MC+"util/Mth") &&
                    call.name.equals("clamp") && call.desc.equals("(III)I") &&
                    prev!=null && prev.getOpcode()==BIPUSH && ((IntInsnNode)prev).operand==15 &&
                    prev.getPrevious()!=null && prev.getPrevious().getOpcode()==ICONST_0) {
                m.instructions.insertBefore(prev.getPrevious(),new InsnNode(I2L));
                call.owner="java/lang/Math";
                call.desc="(JII)I";
            } else if (call.getOpcode()==INVOKEVIRTUAL && call.name.equals("updateShape") &&
                    call.owner.equals(BLOCK+"state/BlockState") && call.desc.equals(
                    "(L"+MC+"core/Direction;"+STATE+"L"+LEVEL+"LevelAccessor;"+POS+POS+")"+STATE)) {
                shape(m,call);
            } else if (call.getOpcode()==INVOKEVIRTUAL && call.owner.equals(BLOCK+"state/BlockState") &&
                    call.name.equals("neighborChanged") && call.desc.equals("("+WORLD+POS+KIND+POS+"Z)V") &&
                    (m.access&(ACC_PRIVATE|ACC_STATIC))==ACC_PRIVATE && m.desc.endsWith(";"+POS+KIND+")V") &&
                    Type.getArgumentCount(m.desc)==3 && prev!=null && prev.getOpcode()==ICONST_0 &&
                    prev.getPrevious()!=null && local(prev.getPrevious(),2) &&
                    prev.getPrevious().getPrevious()!=null && local(prev.getPrevious().getPrevious(),3)) {
                m.instructions.set(prev.getPrevious(),new InsnNode(ACONST_NULL));
                call.name="handleNeighborChanged";
                call.desc="("+WORLD+POS+KIND+ORIENT+"Z)V";
                classic=true;
            } else if (call.getOpcode()==INVOKEINTERFACE && call.owner.equals(NOTIFY) &&
                    call.name.equals("neighborChanged") && call.desc.equals("("+POS+KIND+POS+")V") &&
                    notify(m,call)) {
                classic=true;
            } else continue;
            changed=true;
        }
        return changed;
    }
}
