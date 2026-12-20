package io.layerport;

import java.io.IOException;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Both annotated listeners and explicit bus registrations can read Forge's
 * two tick phases. Keep the original branch and inspect the concrete event. */
final class ForgeTicks implements Opcodes {
    private static final String NEO="net/neoforged/neoforge/";
    private static final String EVENT="Lnet/neoforged/bus/api/SubscribeEvent;";
    private static final String PHASE="net/minecraftforge/event/TickEvent$Phase";
    private static final Set<String> TICKS=new HashSet<>(Arrays.asList(NEO+"event/tick/LevelTickEvent",
            NEO+"event/tick/ServerTickEvent",NEO+"client/event/ClientTickEvent"));

    private static String ref(String name) { return "L"+name+";"; }
    private static MethodInsnNode call(String owner,String name,String desc) {
        return new MethodInsnNode(INVOKESTATIC,owner,name,desc,false);
    }

    static void annotated(ClassNode node,MethodNode method) throws IOException {
        if (method.visibleAnnotations==null || !method.desc.matches("\\(L[^;]+;\\)V")) return;
        String event=method.desc.substring(2,method.desc.length()-3);
        if (!TICKS.contains(event)) return;
        AnnotationNode callback=null;
        for (AnnotationNode a:method.visibleAnnotations) if (a.desc.equals(EVENT)) callback=a;
        if (callback==null) return;
        if ((method.access&ACC_STATIC)==0) throw new IOException("Unexpected nonstatic tick listener "+method.name);
        method.visibleAnnotations.remove(callback);
        for (String phase:Arrays.asList("Pre","Post")) {
            MethodNode delegate=new MethodNode(ACC_PUBLIC|ACC_STATIC,"lp$"+method.name+"$"+phase,
                    "("+ref(event+"$"+phase)+")V",null,null);
            delegate.visibleAnnotations=Collections.singletonList(callback);
            delegate.instructions.add(new VarInsnNode(ALOAD,0));
            delegate.instructions.add(call(node.name,method.name,method.desc));
            delegate.instructions.add(new InsnNode(RETURN));
            node.methods.add(delegate);
        }
    }

    static void field(MethodNode m,FieldInsnNode f) throws IOException {
        if (f.owner.equals(NEO+"event/tick/LevelTickEvent") && f.name.equals("side") &&
                f.getOpcode()==GETFIELD && f.desc.equals("Lnet/neoforged/fml/LogicalSide;"))
            m.instructions.set(f,call("org/layerport/v121/ForgeValues","side","("+ref(f.owner)+")"+f.desc));
        if (TICKS.contains(f.owner) && f.name.equals("level") && f.getOpcode()==GETFIELD)
            m.instructions.set(f,new MethodInsnNode(INVOKEVIRTUAL,f.owner,"getLevel","()"+f.desc,false));
        if (TICKS.contains(f.owner) && f.name.equals("phase")) {
            if (!(f.getNext() instanceof FieldInsnNode) || !(f.getNext().getNext() instanceof JumpInsnNode))
                throw new IOException("Non-local phase comparison in "+m.name);
            FieldInsnNode key=(FieldInsnNode)f.getNext();
            JumpInsnNode branch=(JumpInsnNode)key.getNext();
            if (!key.owner.equals(PHASE) || !key.name.matches("START|END") ||
                    !(branch.getOpcode()==IF_ACMPNE || branch.getOpcode()==IF_ACMPEQ))
                throw new IOException("Unknown phase dispatch "+m.name);
            m.instructions.set(f,new TypeInsnNode(INSTANCEOF,f.owner+(key.name.equals("END")?"$Post":"$Pre")));
            m.instructions.remove(key);
            branch.setOpcode(branch.getOpcode()==IF_ACMPNE?IFEQ:IFNE);
        }
    }
}
