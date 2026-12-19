package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Recognize pre-1.18 direct section access. A world-space Y is not an array index.
 * Use the same height accessor as the chunk lookup and preserve block-local Y & 15.
 */
final class HeightRules implements Opcodes {
    private static final String CHUNK = "net/minecraft/world/level/chunk/";
    private static final String LEVEL = "net/minecraft/server/level/ServerLevel";
    private static final String HEIGHT = "net/minecraft/world/level/LevelHeightAccessor";

    private static boolean variable(AbstractInsnNode n, int opcode, int slot) {
        return n != null && n.getOpcode() == opcode && ((VarInsnNode)n).var == slot;
    }

    private static MethodInsnNode call(String level, String name, String desc) {
        return new MethodInsnNode(INVOKEVIRTUAL, level, name, desc, false);
    }

    static boolean adapt(MethodNode m, Symbols symbols) {
        boolean changed = false;
        for (AbstractInsnNode n : m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode)) continue;
            MethodInsnNode getSections = (MethodInsnNode)n;
            if (!getSections.desc.startsWith("()[L") ||
                !getSections.owner.equals(symbols.hostClass(CHUNK + "ChunkAccess")) ||
                !getSections.desc.equals("()[L" + symbols.hostClass(CHUNK + "LevelChunkSection") + ";") ||
                !getSections.name.equals(symbols.targetMember(getSections.owner,"getSections",
                    "()[L" + CHUNK + "LevelChunkSection;",false))) continue;

            AbstractInsnNode y = n.getNext();
            if (y == null || y.getOpcode() != ILOAD || y.getNext() == null || y.getNext().getOpcode() != ICONST_4) continue;
            AbstractInsnNode shift = y.getNext().getNext();
            if (shift == null || shift.getOpcode() != ISHR ||
                shift.getNext() == null || shift.getNext().getOpcode() != AALOAD) continue;
            int local = ((VarInsnNode)y).var;
            String level = symbols.hostClass(LEVEL), heights = symbols.hostClass(HEIGHT);
            if ((m.access & ACC_STATIC) == 0 || !m.desc.startsWith("(L" + level + ";"))
                throw new UnsupportedOperationException("缺少区块索引所用的原始世界参数 " + m.name);
            // Match the exact y < 0 || y >= 256 guard of the same single-assignment local.
            int stores = 0;
            AbstractInsnNode lower = null, upper = null;
            for (AbstractInsnNode a : m.instructions) {
                if (variable(a,ISTORE,local)) stores++;
                if (a == n) break;
                if (!variable(a,ILOAD,local)) continue;
                AbstractInsnNode cmp = a.getNext();
                if (cmp == null || cmp.getOpcode()!=IFLT || !variable(cmp.getNext(),ILOAD,local)) continue;
                AbstractInsnNode bound = cmp.getNext().getNext();
                if (bound == null || bound.getOpcode()!=SIPUSH || ((IntInsnNode)bound).operand != 256 ||
                    bound.getNext()==null || bound.getNext().getOpcode()!=IF_ICMPLT) continue;
                if (lower != null) throw new UnsupportedOperationException("有多个高度范围判断 " + m.name);
                lower = cmp; upper = bound;
            }
            if (lower == null || stores != 1)
                throw new UnsupportedOperationException("找不到唯一的区块高度范围判断 " + m.name);
            String min = symbols.targetMember(heights,"getMinBuildHeight","()I",false);
            String max = symbols.targetMember(heights,"getMaxBuildHeight","()I",false);
            String index = symbols.targetMember(heights,"getSectionIndex","(I)I",false);
            m.instructions.insertBefore(lower,new VarInsnNode(ALOAD,0));
            m.instructions.insertBefore(lower,call(level,min,"()I"));
            ((JumpInsnNode)lower).setOpcode(IF_ICMPLT);
            m.instructions.insertBefore(upper,new VarInsnNode(ALOAD,0));
            m.instructions.set(upper,call(level,max,"()I"));
            m.instructions.insertBefore(y,new VarInsnNode(ALOAD,0));
            m.instructions.remove(y.getNext());
            m.instructions.set(shift,call(level,index,"(I)I"));
            Main.log("converted section bounds/index via LevelHeightAccessor in %s%s",m.name,m.desc);
            changed = true;
        }
        return changed;
    }
}
