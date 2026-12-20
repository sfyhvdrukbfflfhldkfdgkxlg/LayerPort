package io.layerport;

import java.io.IOException;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Translate only a named CompoundTag child. Other callers may depend on
 * the 1.20.1 compound layout and cannot accept 1.21's int array. */
final class ForgePositions implements Opcodes {
    private static final String NBT="net/minecraft/nbt/";
    private static final String COMPOUND=NBT+"CompoundTag";
    private static final String DATA="L"+COMPOUND+";";
    private static final String TAG="L"+NBT+"Tag;";
    private static final String POS="Lnet/minecraft/core/BlockPos;";
    private static final String KEY="Ljava/lang/String;";

    private ForgePositions() {}

    private static boolean tagAccess(AbstractInsnNode node,String name,String descriptor) {
        if (!(node instanceof MethodInsnNode)) return false;
        MethodInsnNode call=(MethodInsnNode)node;
        return call.getOpcode()==INVOKEVIRTUAL && !call.itf && call.owner.equals(COMPOUND)
                && call.name.equals(name) && call.desc.equals(descriptor);
    }

    static void apply(MethodNode method,MethodInsnNode call) throws IOException {
        if (call.getOpcode()!=INVOKESTATIC || call.itf || !call.owner.equals(NBT+"NbtUtils"))
            throw new IOException("Invalid NBT position method in "+method.name);
        if (call.name.equals("writeBlockPos") && call.desc.equals("("+POS+")"+DATA) &&
                tagAccess(call.getNext(),"put","("+KEY+TAG+")"+TAG)) {
            call.desc="("+POS+")"+TAG;
        } else if (call.name.equals("readBlockPos") && call.desc.equals("("+DATA+")"+POS) &&
                tagAccess(call.getPrevious(),"getCompound","("+KEY+")"+DATA)) {
            method.instructions.remove(call.getPrevious());
            call.owner="org/layerport/v121/ForgeValues";
            call.desc="("+DATA+KEY+")"+POS;
        } else throw new IOException("Unsupported legacy position access in "+method.name);
    }
}
