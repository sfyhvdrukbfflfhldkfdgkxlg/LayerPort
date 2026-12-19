package io.layerport;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Handle;
import java.util.*;
import org.objectweb.asm.tree.*;

/** Small, descriptor-checked migrations for 1.21 and earlier command and height calls on 26.4. */
final class CommandRules implements Opcodes {
    private static final String MC="net/minecraft/";
    private static final String CMD=MC+"commands/";
    private static final String POS=CMD+"arguments/coordinates/BlockPosArgument";
    private static final String SOURCE=CMD+"CommandSourceStack";
    private static final String PERM=MC+"server/permissions/";
    private static final String ARG="Lcom/mojang/brigadier/arguments/ArgumentType;";
    private static final String[] LEVELS={"COMMANDS_MODERATOR","COMMANDS_GAMEMASTER","COMMANDS_ADMIN","COMMANDS_OWNER"};
    private static final String[] CHECKS={"LEVEL_MODERATORS","LEVEL_GAMEMASTERS","LEVEL_ADMINS","LEVEL_OWNERS"};
    private static final String BRIG="com/mojang/brigadier/";

    // CommandBox serializes command permissions. Arbitrary lambdas cannot
    // cross that boundary. Only translate a proven, side-effect-free predicate.
    private static int checkLevel(ClassNode owner,Handle handle) {
        if (handle.getTag()!=H_INVOKESTATIC || !handle.getOwner().equals(owner.name)
                || !handle.getDesc().equals("(L"+SOURCE+";)Z")) return -1;
        for (MethodNode m:owner.methods) {
            if (!m.name.equals(handle.getName()) || !m.desc.equals(handle.getDesc())
                    || (m.access&(ACC_STATIC|ACC_SYNTHETIC))!=(ACC_STATIC|ACC_SYNTHETIC)
                    || (m.access&ACC_SYNCHRONIZED)!=0 || !m.tryCatchBlocks.isEmpty()) continue;
            List<AbstractInsnNode> code=new ArrayList<>();
            for (AbstractInsnNode insn:m.instructions.toArray()) if (insn.getOpcode()>=0) code.add(insn);
            if (code.size()==2 && code.get(0).getOpcode()==ICONST_0 && code.get(1).getOpcode()==IRETURN)
                return CHECKS.length;
            if (code.size()!=4 || code.get(0).getOpcode()!=ALOAD || ((VarInsnNode)code.get(0)).var!=0
                    || code.get(1).getOpcode()<ICONST_1 || code.get(1).getOpcode()>ICONST_4
                    || code.get(2).getOpcode()!=INVOKEVIRTUAL || code.get(3).getOpcode()!=IRETURN) return -1;
            MethodInsnNode test=(MethodInsnNode)code.get(2);
            if (test.owner.equals(SOURCE) && test.name.equals("hasPermission") && test.desc.equals("(I)Z"))
                return code.get(1).getOpcode()-ICONST_1;
        }
        return -1;
    }

    static boolean predicates(ClassNode owner) {
        boolean changed=false;
        for (MethodNode m:owner.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof InvokeDynamicInsnNode)) continue;
            AbstractInsnNode next=n.getNext();
            while (next instanceof LineNumberNode || next instanceof LabelNode) next=next.getNext();
            if (!(next instanceof MethodInsnNode)) continue;
            InvokeDynamicInsnNode dyn=(InvokeDynamicInsnNode)n;
            MethodInsnNode require=(MethodInsnNode)next;
            if (!require.owner.startsWith(BRIG+"builder/") || !require.name.equals("requires") ||
                    !require.desc.equals("(Ljava/util/function/Predicate;)L"+BRIG+"builder/ArgumentBuilder;")
                    || !dyn.name.equals("test") || !dyn.desc.equals("()Ljava/util/function/Predicate;")
                    || !dyn.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                    || !dyn.bsm.getName().equals("metafactory") || dyn.bsmArgs.length!=3 ||
                    !(dyn.bsmArgs[1] instanceof Handle)) continue;
            int level=checkLevel(owner,(Handle)dyn.bsmArgs[1]);
            if (level<0) continue;
            InsnList permission=new InsnList();
            if (level==CHECKS.length) {
                permission.add(new FieldInsnNode(GETSTATIC,EngineAdapters.DENIED.replace('.','/'),"DENIED",
                        "L"+PERM+"PermissionCheck;"));
            } else permission.add(new FieldInsnNode(GETSTATIC,CMD+"CommandPermissionLevels",CHECKS[level],"L"+PERM+"PermissionCheck;"));
            permission.add(new MethodInsnNode(INVOKESTATIC,CMD+"Commands","hasPermission",
                    "(L"+PERM+"PermissionCheck;)L"+PERM+"PermissionProviderCheck;",false));
            m.instructions.insertBefore(n,permission);
            m.instructions.remove(n);
            changed=true;
        }
        return changed;
    }

    private static boolean primitiveArgument(MethodInsnNode call) {
        if (call.getOpcode()!=INVOKESTATIC || !call.owner.startsWith(BRIG+"arguments/")) return false;
        String old=call.owner.substring((BRIG+"arguments/").length());
        boolean number=old.equals("IntegerArgumentType");
        if (!number && !old.equals("StringArgumentType")) return false;
        String target=CMD+"arguments/"+(number ? "IntegerArgument" : "StringArgument");
        if (call.name.equals(number?"getInteger":"getString") && call.desc.equals(
                "(L"+BRIG+"context/CommandContext;Ljava/lang/String;)"+(number?"I":"Ljava/lang/String;"))) {
            call.owner=target;
            return true;
        }
        if (!argumentBuilder(call.getNext()) || !call.desc.endsWith(")L"+call.owner+";")) return false;
        String params=call.desc.substring(0,call.desc.indexOf(')')+1);
        if (number ? !call.name.equals("integer") || !Arrays.asList("()","(I)","(II)").contains(params) :
                !Arrays.asList("word","string","greedyString").contains(call.name) || !params.equals("()")) return false;
        call.owner=target;
        call.desc=params+ARG;
        return true;
    }

    // Only constants 1..4 on a straight line. Do not invent a free pass
    // for other levels or replace the source's actual permission set.
    private static boolean permission(MethodNode m,MethodInsnNode call) {
        AbstractInsnNode prior=call.getPrevious();
        if (prior==null || prior.getOpcode()<ICONST_1 || prior.getOpcode()>ICONST_4) return false;
        String permission=LEVELS[prior.getOpcode()-ICONST_1];
        InsnList steps=new InsnList();
        steps.add(new MethodInsnNode(INVOKEVIRTUAL,SOURCE,"permissions","()L"+PERM+"PermissionSet;",false));
        steps.add(new FieldInsnNode(GETSTATIC,PERM+"Permissions",permission,"L"+PERM+"Permission;"));
        steps.add(new MethodInsnNode(INVOKEINTERFACE,PERM+"PermissionSet","hasPermission","(L"+PERM+"Permission;)Z",true));
        m.instructions.insertBefore(prior,steps);
        m.instructions.remove(prior);
        m.instructions.remove(call);
        return true;
    }

    private static boolean argumentBuilder(AbstractInsnNode next) {
        if (!(next instanceof MethodInsnNode)) return false;
        MethodInsnNode builder=(MethodInsnNode)next;
        return builder.getOpcode()==INVOKESTATIC && builder.owner.equals(CMD+"Commands") && builder.name.equals("argument")
            && builder.desc.equals("(Ljava/lang/String;"+ARG+")Lcom/mojang/brigadier/builder/RequiredArgumentBuilder;");
    }

    static boolean adapt(MethodNode m) {
        return adapt(m,true);
    }

    static boolean adapt(MethodNode m,boolean commandBox) {
        boolean changed=false;
        for (AbstractInsnNode n:m.instructions.toArray()) if (n instanceof MethodInsnNode) {
            MethodInsnNode call=(MethodInsnNode)n;
            if (commandBox && primitiveArgument(call)) { changed=true;continue; }
            if (call.getOpcode()==INVOKEVIRTUAL && call.owner.equals(SOURCE) &&
                    call.name.equals("hasPermission") && call.desc.equals("(I)Z")) {
                changed|=permission(m,call);
            } else if (commandBox && call.getOpcode()==INVOKESTATIC && call.owner.equals(POS) && call.name.equals("blockPos")
                    && call.desc.equals("()L"+POS+";") && argumentBuilder(call.getNext())) {
                // Now returns toBrigadier(), not the old concrete factory type.
                call.desc="()"+ARG;
                changed=true;
            } else if (call.getOpcode()==INVOKEVIRTUAL && call.owner.equals(MC+"resources/ResourceKey")
                    && call.name.equals("location") && call.desc.equals("()L"+MC+"resources/Identifier;")) {
                call.name="identifier";
                changed=true;
            } else if ((call.getOpcode()==INVOKEVIRTUAL || call.getOpcode()==INVOKEINTERFACE)
                    && call.desc.equals("()I") && (call.name.equals("getMaxBuildHeight") || call.name.equals("getMinBuildHeight"))
                    && (call.owner.equals(MC+"world/level/LevelHeightAccessor") || call.owner.equals(MC+"world/level/Level")
                        || call.owner.equals(MC+"server/level/ServerLevel"))) {
                if (call.name.equals("getMaxBuildHeight")) {
                    // getMaxY is inclusive. The old maximum was the first y outside the world.
                    call.name="getMaxY";
                    InsnList plus=new InsnList();
                    plus.add(new InsnNode(ICONST_1)); plus.add(new InsnNode(IADD));
                    m.instructions.insert(call,plus);
                } else call.name="getMinY";
                changed=true;
            }
        }
        return changed;
    }
}
