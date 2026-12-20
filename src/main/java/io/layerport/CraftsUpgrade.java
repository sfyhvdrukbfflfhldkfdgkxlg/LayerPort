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
    private static final String CC="dan200/computercraft/";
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

    // 1.21 uses identity keys for state lookups. Create's lighting callback
    // looks up its own HEAT_LEVEL object, not an equal independently built key.
    // Reuse it at initialization so all readers of the add-on field agree.
    static void burnerProperty(ClassNode node) throws IOException {
        String burner="com/simibubi/create/content/processing/burner/BlazeBurnerBlock";
        String property=MC+"world/level/block/state/properties/EnumProperty";
        for (MethodNode m:node.methods) {
            if (!m.name.equals("<clinit>") || !m.desc.equals("()V")) continue;
            List<AbstractInsnNode> ops=new ArrayList<>();
            for (AbstractInsnNode n:m.instructions) if (n.getOpcode()>=0) ops.add(n);
            if (ops.size()!=5 || !(ops.get(0) instanceof LdcInsnNode) ||
                    !"blaze".equals(((LdcInsnNode)ops.get(0)).cst) ||
                    !(ops.get(1) instanceof LdcInsnNode) ||
                    !Type.getObjectType(burner+"$HeatLevel").equals(((LdcInsnNode)ops.get(1)).cst) ||
                    ops.get(2).getOpcode()!=INVOKESTATIC || ops.get(3).getOpcode()!=PUTSTATIC ||
                    ops.get(4).getOpcode()!=RETURN) break;
            MethodInsnNode factory=(MethodInsnNode)ops.get(2);
            FieldInsnNode field=(FieldInsnNode)ops.get(3);
            if (!property.equals(factory.owner) || !"create".equals(factory.name) ||
                    !factory.desc.equals("(Ljava/lang/String;Ljava/lang/Class;)"+ref(property)) ||
                    !node.name.equals(field.owner) || !"HEAT_LEVEL".equals(field.name) ||
                    !field.desc.equals(ref(property))) break;
            m.instructions.set(ops.get(0),new FieldInsnNode(GETSTATIC,burner,field.name,field.desc));
            m.instructions.remove(ops.get(1));
            m.instructions.remove(ops.get(2));
            return;
        }
        throw new IOException("Unexpected liquid burner heat property initializer: "+node.name);
    }

    static void apply(ClassNode node) throws IOException {
        if (node.name.equals("com/mrh0/createaddition/blocks/liquid_blaze_burner/LiquidBlazeBurnerBlock"))
            burnerProperty(node);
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
            ForgeTicks.annotated(node,m);
            ForgeVertices.apply(m);
            CraftsData.apply(node,m);
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)n;
                    if (f.owner.equals(CC+"shared/Capabilities") && f.name.equals("CAPABILITY_PERIPHERAL"))
                        m.instructions.set(f,call(CC+"api/peripheral/PeripheralCapability","get","()"+ref(CAP)));
                    ForgeTicks.field(m,f);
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
