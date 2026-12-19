package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** A narrow view of an @Inject with one target and one anchor, after name remapping. */
final class CallbackShape implements Opcodes {
    static final String MIXIN="Lorg/spongepowered/asm/mixin/";
    static final String CALLBACK=MIXIN+"injection/callback/CallbackInfo;";
    final MethodNode method;
    final AnnotationNode inject, at;
    final String selected, invoke;

    private CallbackShape(MethodNode method, AnnotationNode inject, AnnotationNode at,
                          String selected, String invoke) {
        this.method=method;
        this.inject=inject;
        this.at=at;
        this.selected=selected;
        this.invoke=invoke;
    }

    private static Object single(AnnotationNode a, String key) {
        Object v=FmlMetadata.value(a,key);
        return v instanceof List && ((List<?>)v).size()==1 ? ((List<?>)v).get(0) : null;
    }

    static CallbackShape read(MethodNode m,String owner,Map<String,String> refs) {
        if ((m.access & (ACC_PRIVATE|ACC_STATIC|ACC_SYNCHRONIZED))!=ACC_PRIVATE ||
                !m.desc.endsWith(CALLBACK+")V") || m.visibleParameterAnnotations!=null ||
                m.invisibleParameterAnnotations!=null || m.visibleTypeAnnotations!=null ||
                m.invisibleTypeAnnotations!=null || m.visibleLocalVariableAnnotations!=null ||
                m.invisibleLocalVariableAnnotations!=null) return null;
        for (AnnotationNode a:FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations)) {
            if (!a.desc.equals(MIXIN+"injection/Inject;")) continue;
            Object target=single(a,"method");
            Object anchor=single(a,"at");
            if (!(target instanceof String) || !(anchor instanceof AnnotationNode) ||
                    FmlMetadata.value(a,"slice")!=null || FmlMetadata.value(a,"target")!=null) return null;
            AnnotationNode at=(AnnotationNode)anchor;
            String name=refs.getOrDefault(target,(String)target);
            if (name.startsWith("L"+owner+";")) name=name.substring(owner.length()+2);
            String call=(String)FmlMetadata.value(at,"target");
            if (call!=null) call=refs.getOrDefault(call,call);
            return new CallbackShape(m,a,at,name,call);
        }
        return null;
    }

    boolean matches(String name,String parameters,String point) {
        return (selected.equals(name) || selected.equals(name+"("+parameters+")V")) &&
                method.desc.equals("("+parameters+CALLBACK+")V") &&
                point.equals(FmlMetadata.value(at,"value"));
    }

    private static boolean refers(Object x,String owner,MethodNode method) {
        if (x instanceof Handle) {
            Handle h=(Handle)x;
            return h.getOwner().equals(owner) && h.getName().equals(method.name) && h.getDesc().equals(method.desc);
        }
        if (x instanceof ConstantDynamic) {
            ConstantDynamic d=(ConstantDynamic)x;
            if (refers(d.getBootstrapMethod(),owner,method)) return true;
            for (int i=0;i<d.getBootstrapMethodArgumentCount();i++)
                if (refers(d.getBootstrapMethodArgument(i),owner,method)) return true;
        }
        return false;
    }

    private boolean referenced(ClassNode node) {
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions) {
            if (n instanceof MethodInsnNode) {
                MethodInsnNode i=(MethodInsnNode)n;
                if (i.owner.equals(node.name) && i.name.equals(method.name) && i.desc.equals(method.desc)) return true;
            }
            if (n instanceof LdcInsnNode && refers(((LdcInsnNode)n).cst,node.name,method)) return true;
            if (n instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode i=(InvokeDynamicInsnNode)n;
                if (refers(i.bsm,node.name,method)) return true;
                for (Object x:i.bsmArgs) if (refers(x,node.name,method)) return true;
            }
        }
        return false;
    }

    // Only same-frame branches. A discarded slot may not occur even in unreachable bytecode.
    void move(ClassNode node,String owner,String name,String parameters,boolean toStatic,int... slots) {
        if (referenced(node)) throw unsupported("direct call");
        for (AbstractInsnNode n:method.instructions) {
            if (n instanceof FrameNode && ((FrameNode)n).type!=F_SAME || n instanceof IincInsnNode)
                throw unsupported("local state");
            if (n instanceof VarInsnNode) {
                VarInsnNode var=(VarInsnNode)n;
                if (var.var>=slots.length || slots[var.var]<0 || (var.getOpcode()!=ALOAD && var.getOpcode()!=ILOAD))
                    throw unsupported("slot "+var.var);
            }
        }
        for (AbstractInsnNode n:method.instructions) if (n instanceof VarInsnNode) {
            VarInsnNode v=(VarInsnNode)n;
            v.var=slots[v.var];
        }
        if (toStatic) method.access|=ACC_STATIC;
        method.desc="("+parameters+CALLBACK+")V";
        method.signature=null;
        method.parameters=null;
        method.localVariables=null;
        method.maxLocals=(toStatic?0:1)+Type.getArgumentCount(method.desc);
        String selector="L"+owner+";"+name+"("+parameters+")V";
        inject.values.set(inject.values.indexOf("method")+1,
                new ArrayList<>(Collections.singletonList(selector)));
        Main.log("migrate callback %s.%s -> %s",node.name,method.name,selector);
    }

    UnsupportedOperationException unsupported(String reason) {
        return new UnsupportedOperationException("不支持此注入的参数迁移 "+method.name+method.desc+" ("+reason+")");
    }
}
