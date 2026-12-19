package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Port 1.20.1 XP-orb mending callbacks to the server-side, data-component game API. */
final class MendingRules implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String ORB=MC+"world/entity/ExperienceOrb";
    private static final String PLAYER=MC+"world/entity/player/Player";
    private static final String SERVER=MC+"server/level/ServerPlayer";
    private static final String HELPER=MC+"world/item/enchantment/EnchantmentHelper";
    private static final String EQUIPPED=MC+"world/item/enchantment/EnchantedItemInUse";
    private static final String SLOT=MC+"world/entity/EquipmentSlot";
    private static final String STACK=MC+"world/item/ItemStack";
    private static final String LEGACY="(L"+PLAYER+";I)I";
    private static final String REPAIR="(L"+SERVER+";I)I";
    private static final String ENTRY="Ljava/util/Map$Entry;";
    private static final String OPT="Ljava/util/Optional;";
    private static final String ITEM_QUERY="L"+MC+"world/entity/LivingEntity;Ljava/util/function/Predicate;)";
    private static final String BEFORE="(L"+MC+"world/item/enchantment/Enchantment;"+ITEM_QUERY+ENTRY;
    private static final String AFTER="(L"+MC+"core/component/DataComponentType;"+ITEM_QUERY+OPT;
    private static final String RETURN="Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
    private static final String CONVERT="layerport$equipmentEntry";
    private static final String MIXIN="Lorg/spongepowered/asm/mixin/";

    private final Symbols names;
    private final String orb,player,server,repair;

    private MendingRules(Symbols names) {
        this.names=names;
        orb=names.hostClass(ORB);
        player=names.hostClass(PLAYER);
        server=names.hostClass(SERVER);
        repair=names.targetMember(orb,"repairPlayerItems",REPAIR,false);
    }

    static boolean applicable(Symbols names) {
        return "1.20.1".equals(names.source) &&
                (names.game.version.equals("1.21.1") || names.game.version.equals("26.4"));
    }

    static String selector(Symbols names,String value) {
        if (!applicable(names) || !value.startsWith("L")) return value;
        if (value.endsWith(ENTRY) && value.equals("L"+names.hostClass(HELPER)+";getRandomItemWith"+names.hostDescriptor(BEFORE))) {
            String helper=names.hostClass(HELPER);
            return "L"+helper+";"+names.targetMember(helper,"getRandomItemWith",AFTER,false)+names.hostDescriptor(AFTER);
        }
        if (value.endsWith(";I)I") && value.equals("L"+names.hostClass(ORB)+";repairPlayerItems"+names.hostDescriptor(LEGACY))) {
            String orb=names.hostClass(ORB);
            return "L"+orb+";"+names.targetMember(orb,"repairPlayerItems",REPAIR,false)+names.hostDescriptor(REPAIR);
        }
        return value;
    }

    static boolean adapt(ClassNode node,String owner,Symbols names) {
        if (!applicable(names) || !owner.equals(names.hostClass(ORB))) return false;
        return new MendingRules(names).transform(node);
    }

    private static boolean annotated(MethodNode m,String name) {
        for (AnnotationNode a : FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations))
            if (a.desc.equals(MIXIN+name+";")) return true;
        return false;
    }

    private static boolean shadow(MethodNode m) {
        return (m.access & (ACC_ABSTRACT|ACC_STATIC))==ACC_ABSTRACT && annotated(m,"Shadow");
    }

    private boolean repairCallback(AnnotationNode annotation) {
        Object target=FmlMetadata.value(annotation,"method");
        if (!(target instanceof List) || ((List<?>)target).size()!=1) return false;
        String s=((List<?>)target).get(0).toString();
        return s.equals("repairPlayerItems") || s.equals("repairPlayerItems"+LEGACY)
                || s.equals("L"+ORB+";repairPlayerItems"+LEGACY)
                || s.equals(repair+names.hostDescriptor(REPAIR))
                || s.equals("L"+orb+";"+repair+names.hostDescriptor(REPAIR));
    }

    private boolean capture(MethodNode m) {
        if (!m.desc.equals("("+ENTRY+")"+ENTRY) || (m.access&ACC_STATIC)!=0) return false;
        for (AnnotationNode a : FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations)) {
            if (!a.desc.equals(MIXIN+"injection/ModifyVariable;") ||
                    !Integer.valueOf(3).equals(FmlMetadata.value(a,"index")) || !repairCallback(a)) continue;
            Object at=FmlMetadata.value(a,"at");
            if (!(at instanceof AnnotationNode) || !"INVOKE_ASSIGN".equals(FmlMetadata.value((AnnotationNode)at,"value"))) continue;
            Object target=FmlMetadata.value((AnnotationNode)at,"target");
            if (("L"+HELPER+";getRandomItemWith"+BEFORE).equals(target)) return true;
            String helper=names.hostClass(HELPER);
            if (("L"+helper+";"+names.targetMember(helper,"getRandomItemWith",AFTER,false)
                    +names.hostDescriptor(AFTER)).equals(target)) return true;
        }
        return false;
    }

    // Only lift a read-only capture. A transformer that replaces the selected item
    // would need to construct an EnchantedItemInUse retaining owner and break callback.
    static void liftCapture(ClassNode node,MethodNode method) {
        List<AbstractInsnNode> code=new ArrayList<>();
        for (AbstractInsnNode n : method.instructions) if (n.getOpcode()>=0) code.add(n);
        if (code.size()!=5 || !load(code.get(0),0) || !load(code.get(1),1) ||
                code.get(2).getOpcode()!=PUTFIELD || !((FieldInsnNode)code.get(2)).owner.equals(node.name) ||
                !((FieldInsnNode)code.get(2)).desc.equals(ENTRY) || !load(code.get(3),1) ||
                code.get(4).getOpcode()!=ARETURN)
            throw new UnsupportedOperationException("附魔物品回调改变了选择结果，无法保持原有装备语义 "+method.name);
        method.desc="("+OPT+")"+OPT;
        method.signature=null;
        if (method.localVariables!=null) for (LocalVariableNode l : method.localVariables)
            if (l.index==1) { l.desc=OPT; l.signature=null; }
        method.instructions.insertBefore(code.get(2),
            new MethodInsnNode(INVOKESTATIC,node.name,CONVERT,"("+OPT+")"+ENTRY,false));
    }

    private static boolean load(AbstractInsnNode n,int slot) {
        return n.getOpcode()==ALOAD && ((VarInsnNode)n).var==slot;
    }

    private MethodNode converter() {
        MethodNode m=new MethodNode(ACC_PRIVATE|ACC_STATIC|ACC_SYNTHETIC,CONVERT,"("+OPT+")"+ENTRY,null,null);
        String owner=names.hostClass(EQUIPPED);
        Label present=new Label();
        m.visitCode();
        m.visitVarInsn(ALOAD,0);
        m.visitMethodInsn(INVOKEVIRTUAL,"java/util/Optional","isPresent","()Z",false);
        m.visitJumpInsn(IFNE,present);
        m.visitInsn(ACONST_NULL);
        m.visitInsn(ARETURN);
        m.visitLabel(present);
        m.visitFrame(F_SAME,0,null,0,null);
        m.visitVarInsn(ALOAD,0);
        m.visitMethodInsn(INVOKEVIRTUAL,"java/util/Optional","get","()Ljava/lang/Object;",false);
        m.visitTypeInsn(CHECKCAST,owner);
        m.visitVarInsn(ASTORE,1);
        String entry="java/util/AbstractMap$SimpleImmutableEntry";
        m.visitTypeInsn(NEW,entry);
        m.visitInsn(DUP);
        for (String id : Arrays.asList(SLOT,STACK)) {
            String desc="()L"+id+";";
            String name=names.targetMember(owner,id.equals(SLOT)?"inSlot":"itemStack",desc,false);
            m.visitVarInsn(ALOAD,1);
            m.visitMethodInsn(INVOKEVIRTUAL,owner,name,names.hostDescriptor(desc),false);
        }
        m.visitMethodInsn(INVOKESPECIAL,entry,"<init>","(Ljava/lang/Object;Ljava/lang/Object;)V",false);
        m.visitInsn(ARETURN);
        m.visitMaxs(4,2);
        m.visitEnd();
        return m;
    }

    private boolean transform(ClassNode node) {
        if (node.methods.stream().noneMatch(m -> shadow(m) && m.name.equals("repairPlayerItems") &&
                m.desc.equals("(L"+player+";I)I"))) return false;
        boolean converted=false;
        Set<String> amounts=new HashSet<>();
        for (Iterator<MethodNode> it=node.methods.iterator();it.hasNext();) {
            MethodNode m=it.next();
            if (shadow(m) && m.desc.equals("(I)I") && (m.name.equals("xpToDurability") || m.name.equals("durabilityToXp"))) {
                amounts.add(m.name);
                it.remove();
            } else if (shadow(m) && m.name.equals("repairPlayerItems") && m.desc.equals("(L"+player+";I)I")) {
                m.name=repair;
                m.desc="(L"+server+";I)I";
            } else if (capture(m)) {
                if (converted) throw new UnsupportedOperationException("重复的装备捕获回调");
                liftCapture(node,m);
                converted=true;
            } else if (m.desc.equals("(L"+player+";I"+RETURN+")V") && annotated(m,"injection/Inject")) {
                for (AnnotationNode a : FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations)) {
                    if (!a.desc.equals(MIXIN+"injection/Inject;") || !repairCallback(a)) continue;
                    m.desc=m.desc.replace("L"+player+";","L"+server+";");
                    if (m.signature!=null) m.signature=m.signature.replace("L"+player+";","L"+server+";");
                    if (m.localVariables!=null) for (LocalVariableNode l : m.localVariables)
                        if (l.index==1) l.desc="L"+server+";";
                }
            }
        }
        for (MethodNode m : node.methods) {
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)insn;
                if (!c.owner.equals(node.name) || c.getOpcode()==INVOKESTATIC) continue;
                if (amounts.contains(c.name) && c.desc.equals("(I)I")) {
                    // Vanilla 1.20.1: integer multiplication and truncating division.
                    InsnList formula=new InsnList();
                    formula.add(new InsnNode(SWAP));
                    formula.add(new MethodInsnNode(INVOKESTATIC,"java/util/Objects","requireNonNull",
                        "(Ljava/lang/Object;)Ljava/lang/Object;",false));
                    formula.add(new InsnNode(POP));
                    formula.add(new InsnNode(ICONST_2));
                    formula.add(new InsnNode(c.name.equals("xpToDurability") ? IMUL : IDIV));
                    m.instructions.insertBefore(c,formula);
                    m.instructions.remove(c);
                } else if (c.name.equals("repairPlayerItems") && c.desc.equals("(L"+player+";I)I")) {
                    InsnList check=new InsnList();
                    check.add(new InsnNode(SWAP));
                    check.add(new TypeInsnNode(CHECKCAST,server));
                    check.add(new InsnNode(SWAP));
                    m.instructions.insertBefore(c,check);
                    c.name=repair;
                    c.desc="(L"+server+";I)I";
                }
            }
        }
        if (converted) {
            if (node.methods.stream().anyMatch(m -> CONVERT.equals(m.name)))
                throw new UnsupportedOperationException("装备转换方法名称冲突");
            node.methods.add(converter());
        }
        return true;
    }
}
