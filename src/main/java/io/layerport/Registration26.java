package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Move registration from the legacy Commands constructor to the actual dispatcher builder. */
final class Registration26 implements Opcodes {
    private static final String CMD="net/minecraft/commands/";
    private static final String COMMANDS=CMD+"Commands";
    private static final String SELECTION="L"+COMMANDS+"$CommandSelection;";
    private static final String ARGS=SELECTION+"L"+CMD+"CommandBuildContext;";
    private static final String BRIG="com/mojang/brigadier/";
    private static final String DISPATCHER="L"+BRIG+"CommandDispatcher;";
    private static final String SUGGESTIONS="L"+CMD+"suggestions/ServerOnlyCustomSuggestion;";
    private static final String PROVIDER="L"+BRIG+"suggestion/SuggestionProvider;";
    private static final String CALLBACK="L"+BRIG+"context/CommandContext;L"+BRIG+
            "suggestion/SuggestionsBuilder;)Ljava/util/concurrent/CompletableFuture;";

    static boolean adapt(ClassNode node,Map<String,String> refs) {
        FieldNode dispatcher=null;
        for (FieldNode f:node.fields) if (f.name.equals("dispatcher") && f.desc.equals(DISPATCHER) &&
                (f.access&(ACC_PRIVATE|ACC_STATIC))==ACC_PRIVATE)
            for (AnnotationNode a:FmlMetadata.both(f.visibleAnnotations,f.invisibleAnnotations))
                if (a.desc.equals(CallbackShape.MIXIN+"Shadow;")) dispatcher=f;
        if (dispatcher==null) return false;
        int reads=0;
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions)
            if (n instanceof FieldInsnNode && ((FieldInsnNode)n).owner.equals(node.name) &&
                    ((FieldInsnNode)n).name.equals(dispatcher.name)) reads++;
        if (reads!=1) return false;
        for (MethodNode m:node.methods) {
            CallbackShape a=CallbackShape.read(m,COMMANDS,refs);
            if (a==null || !(a.matches("<init>",ARGS,"INVOKE") || a.matches("<init>",SELECTION,"INVOKE"))) continue;
            if (!(DISPATCHER+"setConsumer(L"+BRIG+"ResultConsumer;)V").equals(a.invoke) &&
                    !(DISPATCHER+"findAmbiguities(L"+BRIG+"AmbiguityConsumer;)V").equals(a.invoke)) continue;
            Object shift=FmlMetadata.value(a.at,"shift");
            if (shift!=null && (!(shift instanceof String[]) || !"BEFORE".equals(((String[])shift)[1]))) continue;
            if (Boolean.TRUE.equals(FmlMetadata.value(a.inject,"cancellable")) ||
                    FmlMetadata.value(a.at,"ordinal")!=null || FmlMetadata.value(a.at,"args")!=null) continue;
            List<AbstractInsnNode> code=new ArrayList<>();
            for (AbstractInsnNode n:m.instructions) if (n.getOpcode()>=0) code.add(n);
            if (code.size()!=4 || code.get(0).getOpcode()!=ALOAD || ((VarInsnNode)code.get(0)).var!=0 ||
                    code.get(1).getOpcode()!=GETFIELD || code.get(2).getOpcode()!=INVOKESTATIC ||
                    code.get(3).getOpcode()!=RETURN) continue;
            FieldInsnNode field=(FieldInsnNode)code.get(1);
            if (!field.owner.equals(node.name) || !field.name.equals(dispatcher.name) ||
                    !field.desc.equals(DISPATCHER) || !((MethodInsnNode)code.get(2)).desc.equals("("+DISPATCHER+")V")) continue;
            m.instructions.remove(field);
            node.fields.remove(dispatcher);
            a.move(node,COMMANDS,"registerVanillaCommands",DISPATCHER+ARGS,true,0);
            a.at.values=new ArrayList<>(Arrays.asList("value","TAIL"));
            return true;
        }
        return false;
    }

    /** New command trees must serialize custom providers as server-only. Preserve the old
     * unbound, static Brigadier lambda and pass the server's real context and builder to it. */
    static boolean suggestions(ClassNode node) {
        if ((node.access&ACC_INTERFACE)!=0) return false;
        List<MethodNode> extra=new ArrayList<>();
        for (MethodNode m:node.methods) for (AbstractInsnNode n:m.instructions.toArray()) {
            if (!(n instanceof InvokeDynamicInsnNode)) continue;
            AbstractInsnNode next=n.getNext();
            while (next instanceof LineNumberNode || next instanceof LabelNode) next=next.getNext();
            if (!(next instanceof MethodInsnNode)) continue;
            InvokeDynamicInsnNode dyn=(InvokeDynamicInsnNode)n;
            MethodInsnNode usage=(MethodInsnNode)next;
            if (!dyn.name.equals("getSuggestions") || !dyn.desc.equals("()"+PROVIDER) ||
                    !dyn.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory") ||
                    !dyn.bsm.getName().equals("metafactory") || dyn.bsmArgs.length!=3 ||
                    !(dyn.bsmArgs[1] instanceof Handle) || !usage.owner.equals(BRIG+"builder/RequiredArgumentBuilder") ||
                    !usage.name.equals("suggests") || !usage.desc.equals("("+PROVIDER+")L"+usage.owner+";")) continue;
            Handle old=(Handle)dyn.bsmArgs[1];
            if (old.getTag()!=H_INVOKESTATIC || !old.getOwner().equals(node.name) ||
                    !old.getDesc().equals("("+CALLBACK) || old.isInterface() ||
                    !Type.getMethodType(old.getDesc()).equals(dyn.bsmArgs[0]) ||
                    !dyn.bsmArgs[0].equals(dyn.bsmArgs[2])) continue;
            String name="layerport$serverSuggestions$"+extra.size();
            if (node.methods.stream().anyMatch(x->x.name.equals(name))) throw new IllegalStateException(name);
            String desc="(Lnet/minecraft/server/MinecraftServer;"+CALLBACK;
            MethodNode delegate=new MethodNode(ACC_PRIVATE|ACC_STATIC|ACC_SYNTHETIC,name,desc,null,null);
            delegate.instructions.add(new VarInsnNode(ALOAD,1));
            delegate.instructions.add(new VarInsnNode(ALOAD,2));
            delegate.instructions.add(new MethodInsnNode(INVOKESTATIC,node.name,old.getName(),old.getDesc(),false));
            delegate.instructions.add(new InsnNode(ARETURN));
            extra.add(delegate);
            Main.log("migrate server suggestions %s.%s",node.name,old.getName());
            dyn.name="generate";
            dyn.desc="()"+SUGGESTIONS;
            dyn.bsmArgs[0]=dyn.bsmArgs[2]=Type.getMethodType(desc);
            dyn.bsmArgs[1]=new Handle(H_INVOKESTATIC,node.name,name,desc,false);
            m.instructions.insert(dyn,new MethodInsnNode(INVOKESTATIC,CMD+"suggestions/SuggestionProviders",
                    "serverOnly","("+SUGGESTIONS+")"+PROVIDER,false));
        }
        node.methods.addAll(extra);
        return !extra.isEmpty();
    }
}
