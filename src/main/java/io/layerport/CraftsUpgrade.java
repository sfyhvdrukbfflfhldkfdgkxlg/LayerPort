package io.layerport;

import java.io.IOException;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Bytecode conversions for the inspected Forge 47 electrical add-on. */
final class CraftsUpgrade implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String NEO="net/neoforged/neoforge/";
    private static final String BRIDGE="org/layerport/v121/";
    private static final String ACCESS=BRIDGE+"ForgeAccess";
    private static final String BLOCK=MC+"world/level/block/entity/BlockEntity";
    private static final String ITEM=MC+"world/item/ItemStack";
    private static final String CAP=NEO+"capabilities/BlockCapability";
    private static final String DIRECTION=MC+"core/Direction";
    private static final String EVENT="Lnet/neoforged/bus/api/SubscribeEvent;";
    private static final String PHASE="net/minecraftforge/event/TickEvent$Phase";
    private static final String CC="dan200/computercraft/";
    private static final Set<String> TICKS=new HashSet<>(Arrays.asList(NEO+"event/tick/LevelTickEvent",
            NEO+"event/tick/ServerTickEvent",NEO+"client/event/ClientTickEvent"));

    private static String ref(String name) { return "L"+name+";"; }
    private static MethodInsnNode call(String owner,String name,String desc) {
        return new MethodInsnNode(INVOKESTATIC,owner,name,desc,false);
    }

    private static void receiver(MethodInsnNode c,String type,String owner,String name) {
        c.desc="("+ref(type)+c.desc.substring(1);
        c.owner=owner;
        c.name=name;
        c.itf=false;
        c.setOpcode(INVOKESTATIC);
    }

    // Each legacy listener could observe both phases. Concrete event types
    // are registered separately and the old body decides which one to handle.
    private static void ticks(ClassNode node,MethodNode method) throws IOException {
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

    // Both builds of Create 6 delegate from the public API to a separate
    // implementation. The legacy add-on named the public class in @Mixin
    // but selected a private fallback that lives in the implementation.
    private static void movement(ClassNode node) throws IOException {
        boolean retarget=node.name.endsWith("/BlockMovementChecksMixin");
        boolean found=!retarget;
        if (retarget) for (AnnotationNode a:FmlMetadata.both(node.visibleAnnotations,node.invisibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) continue;
            Object value=FmlMetadata.value(a,"value");
            Type api=Type.getObjectType("com/simibubi/create/api/contraption/BlockMovementChecks");
            if (!Collections.singletonList(api).equals(value)) throw new IOException("Unexpected movement mixin target");
            for (int i=0;i<a.values.size();i+=2) if ("value".equals(a.values.get(i))) {
                a.values.set(i+1,Collections.singletonList(Type.getObjectType(
                        "com/simibubi/create/impl/contraption/BlockMovementChecksImpl")));
                found=true;
            }
        }
        int count=0;
        for (MethodNode m:node.methods) for (AnnotationNode a:FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")) continue;
            String method=retarget?"isBlockAttachedTowardsFallback":"getBlockEntityNBT";
            if (!Collections.singletonList(method).equals(FmlMetadata.value(a,"method")) ||
                    FmlMetadata.value(a,"require")!=null) throw new IOException("Unexpected movement hook "+m.name);
            a.values.add("require");
            a.values.add(1);
            for (int i=0;i<a.values.size();i+=2) if ("locals".equals(a.values.get(i))) {
                String[] capture=(String[])a.values.get(i+1);
                if ("CAPTURE_FAILSOFT".equals(capture[1])) capture[1]="CAPTURE_FAILHARD";
            }
            count++;
        }
        if (!found || count!=1) throw new IOException("Unresolved movement mixin "+node.name);
    }

    static void apply(ClassNode node) throws IOException {
        if (node.name.endsWith("/BlockMovementChecksMixin") || node.name.endsWith("/ContraptionMixin")) movement(node);
        CraftsRecipes.apply(node);
        String packet="com/mrh0/createaddition/network/";
        if (node.name.equals(packet+"ObservePacket") || node.name.equals(packet+"EnergyNetworkPacket")) {
            String marker=BRIDGE+"ForgeNetwork$"+(node.name.equals(packet+"ObservePacket")?"Serverbound":"Clientbound");
            node.interfaces.add(marker);
            if (node.signature!=null) node.signature+=ref(marker);
        }
        String sided="("+ref(CAP)+ref(DIRECTION)+")"+ref(ACCESS+"$Lazy");
        String plain="("+ref(CAP)+")"+ref(ACCESS+"$Lazy");
        for (MethodNode m:new ArrayList<>(node.methods)) {
            if (m.name.equals("getCapability") && m.desc.equals(sided)) {
                node.interfaces.add(ACCESS+"$Source");
                if (node.signature!=null) node.signature+=ref(ACCESS+"$Source");
            }
            ticks(node,m);
            CraftsData.apply(node,m);
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)n;
                    if (f.owner.equals(CC+"shared/Capabilities") && f.name.equals("CAPABILITY_PERIPHERAL"))
                        m.instructions.set(f,call(CC+"api/peripheral/PeripheralCapability","get","()"+ref(CAP)));
                    if (TICKS.contains(f.owner) && f.name.equals("level") && f.getOpcode()==GETFIELD)
                        m.instructions.set(f,new MethodInsnNode(INVOKEVIRTUAL,f.owner,"getLevel","()"+f.desc,false));
                    if (TICKS.contains(f.owner) && f.name.equals("phase")) {
                        if (!(n.getNext() instanceof FieldInsnNode) || !(n.getNext().getNext() instanceof JumpInsnNode))
                            throw new IOException("Non-local phase comparison in "+m.name);
                        FieldInsnNode key=(FieldInsnNode)n.getNext();
                        JumpInsnNode branch=(JumpInsnNode)key.getNext();
                        if (!key.owner.equals(PHASE) || !key.name.matches("START|END") ||
                                !(branch.getOpcode()==IF_ACMPNE || branch.getOpcode()==IF_ACMPEQ))
                            throw new IOException("Unknown phase dispatch "+m.name);
                        m.instructions.set(f,new TypeInsnNode(INSTANCEOF,f.owner+(key.name.equals("END")?"$Post":"$Pre")));
                        m.instructions.remove(key);
                        branch.setOpcode(branch.getOpcode()==IF_ACMPNE?IFEQ:IFNE);
                    }
                }
                if (!(n instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)n;
                if (c.name.equals("getCapability") && (c.desc.equals(sided)||c.desc.equals(plain))) {
                    boolean inherited=c.getOpcode()==INVOKESPECIAL;
                    receiver(c,c.owner.equals(ITEM)?ITEM:BLOCK,BRIDGE+"ForgePower",inherited?"nextProvider":"query");
                } else if (c.name.equals("isItemHandlerCap") && c.desc.equals("("+ref(CAP)+")Z")) {
                    receiver(c,BLOCK,ACCESS,c.name);
                } else if (c.name.equals("invalidateCaps") && c.desc.equals("()V")) {
                    c.name="invalidateCapabilities";
                }
            }
        }
    }
}
