package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Move entity save callbacks across the 1.21.6 Value I/O boundary on named game versions.
 * Direct accesses to the root are proven by data flow. Nested tags remain ordinary NBT.
 */
final class ValueRules implements Opcodes {
    private static final String MC = "net/minecraft/";
    private static final String ORB = MC+"world/entity/ExperienceOrb";
    private static final String PLAYER = MC+"server/level/ServerPlayer";
    private static final String NBT = MC+"nbt/CompoundTag";
    private static final String STORE = MC+"world/level/storage/Value";
    private static final String INPUT = STORE+"Input", OUTPUT = STORE+"Output";
    private static final String CODEC = "Lcom/mojang/serialization/Codec;";
    private static final String KEY = "(Ljava/lang/String;";
    private static final String METHOD = "(L"+NBT+";)V";
    private static final String HANDLER = "(L"+NBT+";Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";

    static String selector(String value) {
        if (!value.endsWith(METHOD)) return value;
        for (String id : new String[]{"readAdditionalSaveData","addAdditionalSaveData"}) {
            String end = id + METHOD;
            if (value.equals(end) || (value.startsWith("L"+MC+"world/entity/") && value.endsWith(";"+end)))
                return value.substring(0,value.length()-METHOD.length()) + "(L" +
                        (id.startsWith("read") ? INPUT : OUTPUT) + ";)V";
        }
        return value;
    }

    private static String ioTarget(MethodNode method, String owner) {
        if (!owner.startsWith(MC+"world/entity/") || !method.desc.equals(HANDLER) ||
                (method.access & ACC_STATIC)!=0) return null;
        for (AnnotationNode a : FmlMetadata.both(method.visibleAnnotations,method.invisibleAnnotations)) {
            if (!a.desc.equals(INJECT)) continue;
            Object target = FmlMetadata.value(a,"method");
            if (!(target instanceof List) || ((List<?>)target).size()!=1) continue;
            String selected = ((List<?>)target).get(0).toString();
            String qualified = "L"+owner+";";
            if (selected.startsWith(qualified)) selected=selected.substring(qualified.length());
            for (String id : new String[]{"readAdditionalSaveData","addAdditionalSaveData"}) {
                String type=id.startsWith("read") ? INPUT : OUTPUT;
                if (selected.equals(id) || selected.equals(id+"(L"+type+";)V")) return type;
            }
        }
        return null;
    }

    private static UnsupportedOperationException unsupported(MethodNode method,String reason) {
        return new UnsupportedOperationException("无法安全转换实体存档回调 "+method.name+" "+reason);
    }

    /** Do not conflate an unrelated newly allocated CompoundTag with the old save parameter. */
    private static List<MethodInsnNode> directCalls(ClassNode node, MethodNode method) {
        Frame<SourceValue>[] frames;
        Set<AbstractInsnNode> reads = new HashSet<>();
        List<MethodInsnNode> result = new ArrayList<>();
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (AbstractInsnNode n : instructions) {
            if (!(n instanceof VarInsnNode) || ((VarInsnNode)n).var!=1) continue;
            if (n.getOpcode()!=ALOAD) throw unsupported(method,"参数槽被复用");
            reads.add(n);
        }
        // DUP can leave the original ALOAD as the receiver of one valid operation
        // while a second copy escapes to an unrelated method. Check copies too.
        class NoAliases extends SourceInterpreter {
            boolean escaped;
            NoAliases() { super(ASM9); }
            @Override public SourceValue copyOperation(AbstractInsnNode insn,SourceValue value) {
                if (!Collections.disjoint(reads,value.insns)) escaped=true;
                return super.copyOperation(insn,value);
            }
        }
        NoAliases interpreter=new NoAliases();
        try {
            frames = new Analyzer<>(interpreter).analyze(node.name,method);
        } catch (AnalyzerException e) {
            throw new IllegalStateException("无法分析实体存档回调 "+method.name,e);
        }
        if (interpreter.escaped) throw unsupported(method,"根标签发生复制或别名");
        for (int i=0; i<instructions.length; i++) {
            if (!(instructions[i] instanceof MethodInsnNode) || frames[i]==null) continue;
            MethodInsnNode c=(MethodInsnNode)instructions[i];
            if (c.getOpcode()!=INVOKEVIRTUAL || !NBT.equals(c.owner)) continue;
            int index=frames[i].getStackSize()-1-Type.getArgumentTypes(c.desc).length;
            Set<AbstractInsnNode> origin=frames[i].getStack(index).insns;
            if (origin.size()!=1 || !reads.remove(origin.iterator().next())) continue;
            result.add(c);
        }
        if (!reads.isEmpty()) throw unsupported(method,"根标签发生别名、跨方法传递或条件合流");
        return result;
    }

    private static void invoke(MethodInsnNode c,String type,String name,String desc) {
        c.owner=type;
        c.name=name;
        c.desc=desc;
        c.itf=type.equals(INPUT) || type.equals(OUTPUT);
        c.setOpcode(c.itf ? INVOKEINTERFACE : INVOKEVIRTUAL);
    }

    private static boolean scalar(MethodNode m,MethodInsnNode c,String owner) {
        String fallback;
        switch(c.name+c.desc) {
        case "getInt(Ljava/lang/String;)I": case "getShort(Ljava/lang/String;)S":
        case "getByte(Ljava/lang/String;)B": case "getBoolean(Ljava/lang/String;)Z": fallback="I"; break;
        case "getLong(Ljava/lang/String;)J": fallback="J"; break;
        case "getFloat(Ljava/lang/String;)F": fallback="F"; break;
        case "getDouble(Ljava/lang/String;)D": fallback="D"; break;
        case "getString(Ljava/lang/String;)Ljava/lang/String;": fallback=""; break;
        default: return false;
        }
        String ret=Type.getReturnType(c.desc).getDescriptor();
        int opcode=fallback.equals("J") ? LCONST_0 : fallback.equals("D") ? DCONST_0 :
                   fallback.equals("F") ? FCONST_0 : ICONST_0;
        m.instructions.insertBefore(c, fallback.isEmpty() ? new LdcInsnNode("") : new InsnNode(opcode));
        // ValueInput.getShortOr deliberately returns an int. Preserve the old narrowed result.
        boolean widen=owner.equals(INPUT) && ret.equals("S");
        invoke(c,owner,c.name+"Or",KEY+ret+")"+(widen ? "I" : ret));
        if (widen) m.instructions.insert(c,new InsnNode(I2S));
        return true;
    }

    private static void root(MethodNode m,MethodInsnNode c,String type) {
        String old=c.name+c.desc;
        if (type.equals(INPUT)) {
            if (scalar(m,c,INPUT)) return;
            boolean exists=old.equals("contains(Ljava/lang/String;)Z");
            if (exists || old.equals("getCompound"+KEY+")L"+NBT+";")) {
                m.instructions.insertBefore(c,exists ? new FieldInsnNode(GETSTATIC,MC+"util/ExtraCodecs","NBT",CODEC) :
                                                        new FieldInsnNode(GETSTATIC,NBT,"CODEC",CODEC));
                invoke(c,INPUT,"read",KEY+CODEC+")Ljava/util/Optional;");
                InsnList result=new InsnList();
                if (exists) result.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/Optional","isPresent","()Z",false));
                else {
                    result.add(new TypeInsnNode(NEW,NBT));
                    result.add(new InsnNode(DUP));
                    result.add(new MethodInsnNode(INVOKESPECIAL,NBT,"<init>","()V",false));
                    result.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/Optional","orElse","(Ljava/lang/Object;)Ljava/lang/Object;",false));
                    result.add(new TypeInsnNode(CHECKCAST,NBT));
                }
                m.instructions.insert(c,result);
                return;
            }
        } else if (old.equals("put"+KEY+"L"+MC+"nbt/Tag;)L"+MC+"nbt/Tag;")) {
            AbstractInsnNode pop=c.getNext();
            if (pop==null || pop.getOpcode()!=POP) throw unsupported(m,"读取了被替换标签的旧值");
            m.instructions.remove(pop);
            m.instructions.insertBefore(c,new FieldInsnNode(GETSTATIC,MC+"util/ExtraCodecs","NBT",CODEC));
            m.instructions.insertBefore(c,new InsnNode(SWAP));
            invoke(c,OUTPUT,"store",KEY+CODEC+"Ljava/lang/Object;)V");
            return;
        } else if (old.matches("put(?:Boolean|Byte|Short|Int|Long|Float|Double|String|IntArray)\\(Ljava/lang/String;(?:[ZBSIJFD]|Ljava/lang/String;|\\[I)\\)V")) {
            invoke(c,OUTPUT,c.name,c.desc);
            return;
        }
        throw unsupported(m,old);
    }

    private static void migrateRoot(ClassNode node, MethodNode method,String type) {
        for (MethodInsnNode c : directCalls(node,method)) root(method,c,type);
        method.desc=HANDLER.replace(NBT,type);
        if (method.signature!=null) method.signature=method.signature.replaceFirst("^\\(L"+NBT+";","(L"+type+";");
        if (method.localVariables!=null)
            for (LocalVariableNode local : method.localVariables) if (local.index==1) {
                local.desc="L"+type+";";
                local.signature=null;
            }
        for (AbstractInsnNode n : method.instructions) if (n instanceof FrameNode) {
            FrameNode f=(FrameNode)n;
            if ((f.type==F_FULL || f.type==F_NEW) && f.local!=null &&
                    f.local.size()>1 && NBT.equals(f.local.get(1))) f.local.set(1,type);
        }
    }

    private static boolean removeShadow(ClassNode node) {
        for (Iterator<FieldNode> it=node.fields.iterator(); it.hasNext();) {
            FieldNode field=it.next();
            if (!field.name.equals("value") || !field.desc.equals("I") || (field.access & ACC_STATIC)!=0) continue;
            for (AnnotationNode a : FmlMetadata.both(field.visibleAnnotations,field.invisibleAnnotations))
                if (a.desc.equals(SHADOW)) { it.remove(); return true; }
        }
        return false;
    }

    static boolean adapt(ClassNode node,String owner) {
        boolean replacement=ORB.equals(owner) && removeShadow(node);
        boolean changed=replacement;
        for (MethodNode m : node.methods) {
            String root=ioTarget(m,owner);
            if (root!=null) {
                migrateRoot(node,m,root);
                changed=true;
            }
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (insn.getOpcode()==GETFIELD && insn instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)insn;
                    if (f.owner.equals(MC+"world/level/Level") && f.name.equals("isClientSide") && f.desc.equals("Z")) {
                        m.instructions.set(f,new MethodInsnNode(INVOKEVIRTUAL,f.owner,f.name,"()Z",false));
                        changed=true;
                        continue;
                    }
                }
                if (replacement && insn instanceof FieldInsnNode) {
                    FieldInsnNode f=(FieldInsnNode)insn;
                    if ((f.owner.equals(node.name) || f.owner.equals(ORB)) && f.name.equals("value") && f.desc.equals("I")) {
                        // This callback will be merged into ExperienceOrb. Its own private setter
                        // updates SynchedEntityData and marks the value dirty for clients.
                        boolean get=f.getOpcode()==GETFIELD;
                        if (!get && f.getOpcode()!=PUTFIELD) throw unsupported(m,"静态经验值字段");
                        m.instructions.set(f,new MethodInsnNode(INVOKEVIRTUAL,ORB,get?"getValue":"setValue",get?"()I":"(I)V",false));
                    }
                }
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode c=(MethodInsnNode)insn;
                if (c.getOpcode()!=INVOKEVIRTUAL) continue;
                if (owner.equals(ORB) && c.owner.equals(node.name) && c.name.equals("is")
                        && c.desc.equals("(L"+MC+"world/entity/Entity;)Z") && c.getNext() instanceof JumpInsnNode) {
                    // This orb inherits the old Entity.is reference check. Do not generalize
                    // to multipart entities that override it or use Entity.equals (numeric ID).
                    JumpInsnNode jump=(JumpInsnNode)c.getNext();
                    if (jump.getOpcode()!=IFEQ && jump.getOpcode()!=IFNE) throw unsupported(m,"实体比较分支");
                    jump.setOpcode(jump.getOpcode()==IFEQ ? IF_ACMPNE : IF_ACMPEQ);
                    m.instructions.remove(c);
                    changed=true;
                } else if (c.owner.equals(PLAYER) && c.name.equals("serverLevel") && c.desc.equals("()L"+MC+"server/level/ServerLevel;")) {
                    c.name="level";
                    changed=true;
                } else if (c.owner.equals(NBT)) {
                    if (scalar(m,c,NBT)) changed=true;
                    else if (c.name.equals("getAllKeys") && c.desc.equals("()Ljava/util/Set;")) {
                        c.name="keySet";
                        changed=true;
                    } else if (c.name.equals("getCompound") && c.desc.equals(KEY+")L"+NBT+";")) {
                        c.name="getCompoundOrEmpty";
                        changed=true;
                    }
                }
            }
        }
        return changed;
    }
}
