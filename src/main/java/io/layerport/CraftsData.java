package io.layerport;

import java.io.IOException;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Item components, holders and changed game callbacks used by the pinned add-on. */
final class CraftsData implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String CLIENT=MC+"client/";
    private static final String BRIDGE="org/layerport/v121/ForgeItems";
    private static final String STACK=MC+"world/item/ItemStack";
    private static final String STATE="L"+MC+"world/level/block/state/BlockState;";
    private static final String EFFECT=MC+"world/effect/MobEffect";
    private static final String HOLDER="L"+MC+"core/Holder;";
    private static final String MODIFIER=MC+"world/entity/ai/attributes/AttributeModifier$Operation";
    private static final String ATTRIBUTE=MC+"world/entity/ai/attributes/Attribute";
    private static final String RESOURCE=MC+"resources/ResourceLocation";
    private static final String LEVEL="L"+MC+"world/level/Level;";
    private static final String TOOLTIP="L"+MC+"world/item/Item$TooltipContext;";
    private static final String VERTEX="com/mojang/blaze3d/vertex/VertexConsumer";
    private static final String DEFERRED="net/neoforged/neoforge/registries/DeferredHolder";

    private static MethodInsnNode call(String name,String desc) {
        return new MethodInsnNode(INVOKESTATIC,BRIDGE,name,desc,false);
    }

    private static void tooltip(MethodNode m) {
        m.desc=m.desc.replace(LEVEL,TOOLTIP);
        if (m.signature!=null) m.signature=m.signature.replace(LEVEL,TOOLTIP);
        if (m.localVariables!=null) for (LocalVariableNode l:m.localVariables) if (l.index==2) l.desc=TOOLTIP;
        for (AbstractInsnNode n:m.instructions) if (n instanceof FrameNode) {
            FrameNode f=(FrameNode)n;
            if (f.local!=null && f.local.size()>2 && f.local.get(2).equals(LEVEL.substring(1,LEVEL.length()-1)))
                f.local.set(2,TOOLTIP.substring(1,TOOLTIP.length()-1));
        }
    }

    private static void vertex(MethodNode m,MethodInsnNode c) throws IOException {
        switch (c.name) {
            case "vertex":c.name="addVertex";break;
            case "color":c.name="setColor";break;
            case "uv2":c.name="setLight";break;
            case "endVertex":
                if (!(c.getPrevious() instanceof MethodInsnNode) ||
                        !((MethodInsnNode)c.getPrevious()).name.equals("setLight") ||
                        !((MethodInsnNode)c.getPrevious()).desc.equals("(I)L"+VERTEX+";"))
                    throw new IOException("Unrecognized wire vertex boundary "+m.name);
                // The 1.21 builder commits the preceding vertex on addVertex
                // or build. setLight already wrote the last attribute.
                m.instructions.set(c,new InsnNode(POP));
                break;
            default:throw new IOException("Unconverted vertex attribute "+c.name);
        }
    }

    static void apply(ClassNode node,MethodNode m) throws IOException {
        boolean destroy=m.name.equals("playerWillDestroy") && m.desc.endsWith(")V");
        if (destroy) {
            if (!Type.getArgumentTypes(m.desc)[2].getDescriptor().equals(STATE))
                throw new IOException("Unexpected playerWillDestroy signature");
            m.desc=m.desc.substring(0,m.desc.length()-1)+STATE;
        }
        if (m.name.equals("appendHoverText") && node.name.endsWith("/WireSpool")) tooltip(m);
        for (AbstractInsnNode n:m.instructions.toArray()) {
            if (destroy && n.getOpcode()==RETURN) {
                m.instructions.insertBefore(n,new VarInsnNode(ALOAD,3));
                m.instructions.set(n,new InsnNode(ARETURN));
            } else if (n instanceof FieldInsnNode) {
                FieldInsnNode f=(FieldInsnNode)n;
                if (f.owner.equals(EFFECT+"s") && f.desc.equals("L"+EFFECT+";")) f.desc=HOLDER;
                if (f.owner.equals(ATTRIBUTE+"s") && f.desc.equals("L"+ATTRIBUTE+";")) f.desc=HOLDER;
                if (f.owner.equals(MODIFIER) && f.name.equals("MULTIPLY_TOTAL")) f.name="ADD_MULTIPLIED_TOTAL";
                if (f.owner.equals(MC+"world/item/CreativeModeTabs") && f.name.equals("SPAWN_EGGS"))
                    m.instructions.set(f,call("spawnEggsTab","()"+f.desc));
                if (f.owner.equals(CLIENT+"Options") && f.name.equals("renderDebug")) {
                    AbstractInsnNode prev=f.getPrevious();
                    if (!(prev instanceof FieldInsnNode) || !((FieldInsnNode)prev).name.equals("options"))
                        throw new IOException("Unexpected debug lookup");
                    String screen=CLIENT+"gui/components/DebugScreenOverlay";
                    m.instructions.set(prev,new MethodInsnNode(INVOKEVIRTUAL,CLIENT+"Minecraft","getDebugOverlay","()L"+screen+";",false));
                    m.instructions.set(f,new MethodInsnNode(INVOKEVIRTUAL,screen,"showDebugScreen","()Z",false));
                }
            } else if (n.getOpcode()==CHECKCAST && ((TypeInsnNode)n).desc.equals(EFFECT) &&
                    node.name.endsWith("/TeslaCoilBlockEntity") && m.name.equals("doDmg")) {
                m.instructions.set(n,call("effect","(Ljava/lang/Object;)"+HOLDER));
            } else if (n instanceof LdcInsnNode && node.name.endsWith("/CAEffects")) {
                LdcInsnNode ldc=(LdcInsnNode)n;
                if ("6ed2d177-af97-423c-84f5-1f80c364639f".equals(ldc.cst)) {
                    ldc.cst="createaddition:"+ldc.cst;
                    m.instructions.insert(ldc,new MethodInsnNode(INVOKESTATIC,RESOURCE,"parse",
                            "(Ljava/lang/String;)L"+RESOURCE+";",false));
                }
            } else if (n instanceof MethodInsnNode) {
                MethodInsnNode c=(MethodInsnNode)n;
                if (c.owner.equals(STACK) && c.name.matches("getTag|setTag|getTagElement")) {
                    m.instructions.set(c,call(c.name,"(L"+STACK+";"+c.desc.substring(1)));
                } else if (c.owner.equals(STACK) && c.name.equals("equals") && c.desc.equals("(L"+STACK+";Z)Z")) {
                    if (c.getPrevious().getOpcode()!=ICONST_0) throw new IOException("Unsupported share tag comparison");
                    m.instructions.remove(c.getPrevious());
                    m.instructions.set(c,new MethodInsnNode(INVOKESTATIC,STACK,"matches","(L"+STACK+";L"+STACK+";)Z",false));
                } else if (c.owner.equals(MC+"world/item/BlockItem") && c.name.equals("updateCustomBlockEntityTag") &&
                        node.name.endsWith("/ModularAccumulatorBlockItem")) {
                    // The original method caps the energy and removes old controller
                    // fields in a local tag. Commit that copy before vanilla uses it.
                    InsnList commit=new InsnList();
                    commit.add(new VarInsnNode(ALOAD,4));
                    commit.add(new VarInsnNode(ALOAD,7));
                    commit.add(call("commitBlockData","(L"+STACK+";L"+MC+"nbt/CompoundTag;)V"));
                    m.instructions.insertBefore(c,commit);
                } else if (c.owner.equals(MC+"world/item/Item") && c.name.equals("appendHoverText")) {
                    c.desc=c.desc.replace(LEVEL,TOOLTIP);
                } else if (c.owner.equals(MC+"nbt/NbtUtils") && c.name.matches("readBlockPos|writeBlockPos")) {
                    c.owner=BRIDGE;
                } else if (c.owner.equals(MC+"core/Holder$Reference") && c.name.equals("get")) {
                    c.name="value";
                } else if (c.name.equals("addAttributeModifier") && c.owner.endsWith("/ShockingEffect")) {
                    c.desc=c.desc.replace("L"+ATTRIBUTE+";Ljava/lang/String;",HOLDER+"L"+RESOURCE+";");
                } else if (c.owner.equals(EFFECT+"Instance") && c.name.equals("<init>")) {
                    c.desc=c.desc.replace("L"+EFFECT+";",HOLDER);
                } else if (c.owner.equals(DEFERRED) && c.name.equals("isPresent")) {
                    c.name="isBound";
                } else if (c.owner.equals("com/simibubi/create/AllTags") && c.name.equals("forgeItemTag")) {
                    c.name="commonItemTag";
                } else if (destroy && c.name.equals("playerWillDestroy") && c.getOpcode()==INVOKESPECIAL) {
                    c.desc=m.desc;
                    m.instructions.insert(c,new VarInsnNode(ASTORE,3));
                } else if (c.owner.equals(VERTEX)) vertex(m,c);
            }
        }
    }
}
