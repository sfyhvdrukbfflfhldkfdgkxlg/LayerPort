package io.layerport;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/**
 * 1.21.1 API profile. Migrate vanilla selectors only when the exact injected
 * operation survives in the patched game. Mixin still performs its full
 * target and cardinality validation. Do not edit the source refmap on disk.
 */
final class PatchedSelectors implements Opcodes {
    private static final String LEVEL="net/minecraft/world/level/Level";
    private static final String POS="Lnet/minecraft/core/BlockPos;";
    private static final String STATE="Lnet/minecraft/world/level/block/state/BlockState;";
    private static final String CHUNK="Lnet/minecraft/world/level/chunk/LevelChunk;";
    private static final String SET="setBlock("+POS+STATE+"II)Z";
    private static final String NOTIFY="markAndNotifyBlock("+POS+CHUNK+STATE+STATE+"II)V";
    private static final String UPDATED="blockUpdated("+POS+"Lnet/minecraft/world/level/block/Block;)V";
    private static final String PAYLOAD="net/minecraft/network/protocol/common/custom/CustomPacketPayload";
    private static final String ARGS="L"+PAYLOAD+"$FallbackProvider;Ljava/util/List;";
    private static final String RESULT="Lnet/minecraft/network/codec/StreamCodec;";
    private static final String CODEC="codec("+ARGS+")"+RESULT;
    private static final String PROTOCOL="net/minecraft/network/ConnectionProtocol";
    private static final String FLOW="net/minecraft/network/protocol/PacketFlow";
    private static final String EXTRA="L"+PROTOCOL+";L"+FLOW+";";
    private static final String CALLBACK="Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
    private static final String MODE="net/minecraft/server/level/ServerPlayerGameMode";
    private static final String BREAK="net/neoforged/neoforge/event/level/BlockEvent$BreakEvent";
    private static final String ENTITY="net/minecraft/world/level/block/entity/BlockEntity";
    private static final String MANAGER="net/minecraft/world/level/entity/PersistentEntitySectionManager";
    private static final String ADD_DESC="(Lnet/minecraft/world/level/entity/EntityAccess;Z)Z";
    private static final String MOB="net/minecraft/world/entity/Mob";
    private static final String GROUP="Lnet/minecraft/world/entity/SpawnGroupData;";
    private static final String SPAWN="(Lnet/minecraft/world/level/ServerLevelAccessor;"+
        "Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/MobSpawnType;"+GROUP+")"+GROUP;
    private static final String HOOKS="net/neoforged/neoforge/event/EventHooks";

    static void apply(Symbols symbols, String owner, MethodNode handler, AnnotationNode a, Map<String,String> refs) {
        if (!symbols.fabric || !RuntimeHost.instance.options.opts.containsKey("neo-api")) return;
        String target=symbols.map(owner);
        if (PistonRules.RESOLVER.equals(target)) {
            if (refs.values().stream().anyMatch(x->x.startsWith("L"+target+";isSticky(")
                    || x.startsWith("L"+target+";canStickToEachOther(")))
                RuntimeHost.instance.game.api.requiresPistonOperations=true;
            // The patched reverse walk stores the previous state for the
            // bidirectional check immediately before the behind position.
            if (a.desc.endsWith("/Inject;") &&
                    ("L"+LEVEL+";getBlockState("+POS+")"+STATE).equals(invoke(a,refs)) &&
                    ("("+POS+"Lnet/minecraft/core/Direction;"+CALLBACK+";"+STATE+"I"+POS+")V")
                            .equals(symbols.mapMethodDesc(handler.desc)) &&
                    (handler.access & (ACC_PRIVATE|ACC_STATIC))==ACC_PRIVATE) {
                String last=Type.getArgumentTypes(handler.desc)[5].getDescriptor();
                if (!insertArguments(handler,5,6,last,Type.getType(STATE).getInternalName()))
                    throw new UnsupportedOperationException("Piston position capture "+handler.name);
            }
            return;
        }
        if ("net/minecraft/world/level/NaturalSpawner".equals(target) && a.desc.endsWith("/Redirect;") &&
                ("L"+MOB+";finalizeSpawn"+SPAWN).equals(invoke(a,refs))) {
            redirectedSpawn(symbols,handler,a);
            return;
        }
        if (!LEVEL.equals(target) && !PAYLOAD.equals(target) && !MODE.equals(target) && !MANAGER.equals(target)) return;
        Object selectors=FmlMetadata.value(a,"method");
        if (!(selectors instanceof List) || ((List<?>)selectors).size()!=1) return;
        String key=((List<?>)selectors).get(0).toString();
        String actual=refs.getOrDefault(key,key);
        String resolved=actual.startsWith("L"+target+";") ? actual.substring(target.length()+2) : actual;
        String updated;
        if (LEVEL.equals(target) && SET.equals(resolved) && notification(symbols,handler,a,refs)) {
            updated=NOTIFY;
        } else if (PAYLOAD.equals(target) && CODEC.equals(resolved) && a.desc.endsWith("/Inject;")) {
            if (!widenCodec(symbols,handler)) return;
            updated="codec("+ARGS+EXTRA+")"+RESULT;
        } else if (MODE.equals(target) && ("destroyBlock("+POS+")Z").equals(resolved) &&
                a.desc.endsWith("/Inject;") && blockRemoval(symbols,handler,a,refs)) {
            updated=resolved;
        } else if (MANAGER.equals(target) && ("addEntity"+ADD_DESC).equals(resolved) &&
                "Lnet/minecraft/world/level/entity/Visibility;isTicking()Z".equals(invoke(a,refs))) {
            // addEntity now handles event cancellation and delegates the actual
            // insertion. Callers that already fired the event use this body too.
            updated="addEntityWithoutEvent"+ADD_DESC;
        } else return;
        a.values.set(a.values.indexOf("method")+1,Collections.singletonList("L"+target+";"+updated));
        Main.log("API121 injector %s.%s -> %s",target,handler.name,updated);
    }

    /** NeoForge's MethodRedirector runs before Mixin for the classes in
     * finalize_spawn_targets.json. The static hook consumes the original Mob
     * receiver as argument zero. Forward it from inside the redirect as well,
     * so other mods keep their FinalizeSpawnEvent, including cancellation. */
    private static void redirectedSpawn(Symbols symbols,MethodNode method,AnnotationNode a) {
        String desc="(L"+MOB+";"+SPAWN.substring(1);
        if (!symbols.mapMethodDesc(method.desc).equals(desc)) return;
        Object value=FmlMetadata.value(a,"at");
        if (value instanceof List) value=((List<?>)value).get(0);
        AnnotationNode at=(AnnotationNode)value;
        at.values.set(at.values.indexOf("target")+1,"L"+HOOKS+";finalizeMobSpawn"+desc);
        int calls=0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode()!=INVOKEVIRTUAL) continue;
            MethodInsnNode call=(MethodInsnNode)insn;
            if (!MOB.equals(symbols.map(call.owner)) || !SPAWN.equals(symbols.mapMethodDesc(call.desc))
                    || !"finalizeSpawn".equals(symbols.mapMethodName(call.owner,call.name,call.desc))) continue;
            call.setOpcode(INVOKESTATIC);
            call.owner=HOOKS;
            call.name="finalizeMobSpawn";
            call.desc=desc;
            calls++;
        }
        Main.log("API121 injector %s -> EventHooks.finalizeMobSpawn (%d forwarded calls)",method.name,calls);
    }

    private static String invoke(AnnotationNode annotation,Map<String,String> refs) {
        Object value=FmlMetadata.value(annotation,"at");
        if (value instanceof List && ((List<?>)value).size()==1) value=((List<?>)value).get(0);
        if (!(value instanceof AnnotationNode)) return null;
        AnnotationNode at=(AnnotationNode)value;
        if (!"INVOKE".equals(FmlMetadata.value(at,"value"))) return null;
        String old=String.valueOf(FmlMetadata.value(at,"target"));
        return refs.getOrDefault(old,old);
    }

    /** In the patched game a cancellable event runs before the usual local
     * captures. Both exclusive branches then call the same removeBlock helper
     * on the game mode. Keep the pre-removal callback and capture the original
     * three values in their new positions, after the extra state and event. */
    private static boolean blockRemoval(Symbols symbols,MethodNode method,AnnotationNode a,Map<String,String> refs) {
        Object value=FmlMetadata.value(a,"at");
        if (value instanceof List && ((List<?>)value).size()==1) value=((List<?>)value).get(0);
        if (!(value instanceof AnnotationNode) || (method.access&(ACC_PRIVATE|ACC_STATIC))!=ACC_PRIVATE) return false;
        AnnotationNode at=(AnnotationNode)value;
        if (!"INVOKE".equals(FmlMetadata.value(at,"value")) || FmlMetadata.value(at,"ordinal")!=null) return false;
        String old=String.valueOf(FmlMetadata.value(at,"target"));
        String removal="Lnet/minecraft/server/level/ServerLevel;removeBlock("+POS+"Z)Z";
        if (!removal.equals(refs.getOrDefault(old,old))) return false;
        if (!("("+POS+CALLBACK+";L"+ENTITY+";Lnet/minecraft/world/level/block/Block;"+STATE+")V")
                .equals(symbols.mapMethodDesc(method.desc))) return false;
        Type entity=Type.getArgumentTypes(method.desc)[2];
        if (!insertArguments(method,2,3,entity.getDescriptor(),Type.getType(STATE).getInternalName(),BREAK)) return false;
        at.values.set(at.values.indexOf("target")+1,"L"+MODE+";removeBlock("+POS+STATE+"Z)Z");
        return true;
    }

    private static boolean notification(Symbols symbols,MethodNode method,AnnotationNode a,Map<String,String> refs) {
        boolean constant=a.desc.endsWith("/ModifyConstant;");
        Object value=FmlMetadata.value(a,constant?"constant":"at");
        if (value instanceof List && ((List<?>)value).size()==1) value=((List<?>)value).get(0);
        if (!(value instanceof AnnotationNode)) return false;
        AnnotationNode at=(AnnotationNode)value;
        if (constant)
            return "(I)I".equals(method.desc) && Integer.valueOf(16).equals(FmlMetadata.value(at,"intValue"));
        if (!a.desc.endsWith("/Redirect;") || !"INVOKE".equals(FmlMetadata.value(at,"value"))) return false;
        String selector=String.valueOf(FmlMetadata.value(at,"target"));
        return ("L"+LEVEL+";"+UPDATED).equals(refs.getOrDefault(selector,selector)) &&
                ("(L"+LEVEL+";"+POS+"Lnet/minecraft/world/level/block/Block;)V").equals(symbols.mapMethodDesc(method.desc));
    }

    /** NeoForge's factory needs protocol AND direction for codec lookup. Forward
     * those same objects to reentrant calls, including any local-list changes
     * made by the original handler. Never guess a default protocol or flow. */
    private static boolean widenCodec(Symbols symbols,MethodNode m) {
        if ((m.access & (ACC_PRIVATE|ACC_STATIC))!=(ACC_PRIVATE|ACC_STATIC)) return false;
        if (m.desc.equals("("+CALLBACK+";)V")) return true;
        if (!symbols.mapMethodDesc(m.desc).equals("("+ARGS+CALLBACK+";)V")) return false;
        if (!insertArguments(m,2,2,CALLBACK,PROTOCOL,FLOW)) return false;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn.getOpcode()==INVOKESTATIC) {
                MethodInsnNode call=(MethodInsnNode)insn;
                if (!symbols.map(call.owner).equals(PAYLOAD) ||
                        !CODEC.equals(symbols.mapMethodName(call.owner,call.name,call.desc)+symbols.mapMethodDesc(call.desc))) continue;
                m.instructions.insertBefore(insn,new VarInsnNode(ALOAD,2));
                m.instructions.insertBefore(insn,new VarInsnNode(ALOAD,3));
                call.name="codec";
                call.owner=PAYLOAD;
                call.desc="("+ARGS+EXTRA+")"+RESULT;
            }
        }
        return true;
    }

    // The supported signatures have only single-slot arguments before the split.
    private static boolean insertArguments(MethodNode m,int index,int slot,String marker,String... types) {
        if (m.visibleParameterAnnotations!=null || m.invisibleParameterAnnotations!=null ||
                m.visibleLocalVariableAnnotations!=null || m.invisibleLocalVariableAnnotations!=null) return false;
        int split=m.desc.lastIndexOf(marker);
        if (split<0 || (m.signature!=null && !m.signature.contains(marker))) return false;
        String extra="L"+String.join(";L",types)+";";
        m.desc=m.desc.substring(0,split)+extra+m.desc.substring(split);
        if (m.signature!=null) {
            int cut=m.signature.lastIndexOf(marker);
            m.signature=m.signature.substring(0,cut)+extra+m.signature.substring(cut);
        }
        if (m.parameters!=null) for (int i=0;i<types.length;i++)
            m.parameters.add(index+i,new ParameterNode("lpParam"+i,ACC_SYNTHETIC));
        m.maxLocals+=types.length;
        for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof VarInsnNode) {
                VarInsnNode var=(VarInsnNode)insn;
                if (var.var>=slot) var.var+=types.length;
            } else if (insn instanceof IincInsnNode) {
                IincInsnNode var=(IincInsnNode)insn;
                if (var.var>=slot) var.var+=types.length;
            } else if (insn instanceof FrameNode) {
                FrameNode frame=(FrameNode)insn;
                if (frame.type!=F_NEW || frame.local.size()<slot)
                    throw new UnsupportedOperationException("Unsupported callback frame "+m.name);
                frame.local.addAll(slot,Arrays.asList(types));
            }
        }
        if (m.localVariables!=null) for (LocalVariableNode v:m.localVariables) if (v.index>=slot) v.index+=types.length;
        return true;
    }
}
