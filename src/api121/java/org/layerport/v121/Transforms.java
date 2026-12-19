package org.layerport.v121;

import java.util.*;
import java.util.function.BiFunction;
import cpw.mods.modlauncher.api.*;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService.Phase;
import net.neoforged.accesstransformer.api.AccessTransformerEngine;
import net.neoforged.fml.common.asm.RuntimeDistCleaner;
import net.neoforged.fml.common.asm.enumextension.RuntimeEnumExtender;
import net.neoforged.fml.loading.moddiscovery.ModFile;
import net.neoforged.neoforgespi.coremod.ICoreMod;
import net.neoforged.neoforgespi.language.IModInfo;
import java.nio.file.Path;
import java.nio.file.Files;
import net.neoforged.api.distmarker.Dist;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Apply the pinned game API's transforms in LayerPort's own class-definition pipeline. */
final class Transforms implements BiFunction<String,byte[],byte[]> {
    private final AccessTransformerEngine access = AccessTransformerEngine.newEngine();
    private final RuntimeDistCleaner cleaner = new RuntimeDistCleaner();
    private final RuntimeEnumExtender extensions = new RuntimeEnumExtender();
    private final Map<String,List<Job>> transforms = new HashMap<>();
    private record Job(ITransformer<?> transformer, ITransformer.Target<?> target) {}

    Transforms(List<ModFile> files, Path home, Dist dist) throws Exception {
        cleaner.setDistribution(dist);
        new LaunchContext(home,dist,cleaner,extensions);
        Map<IModInfo,Path> enums = new LinkedHashMap<>();
        for (ModFile file : files) {
            for (var path : file.getAccessTransformers()) access.loadATFromPath(path);
            for (var info : file.getModInfos()) {
                var name = info.getConfig().<String>getConfigElement("enumExtensions");
                if (name.isEmpty()) continue;
                Path path = file.findResource(name.get());
                if (!Files.isRegularFile(path)) throw new IllegalStateException("Missing enum extensions "+name.get());
                enums.put(info,path);
            }
        }
        RuntimeEnumExtender.loadEnumPrototypes(enums);
        ICoreMod patch = (ICoreMod)Class.forName("net.neoforged.neoforge.coremods.NeoForgeCoreMod")
            .getConstructor().newInstance();
        for (ITransformer<?> t : patch.getTransformers()) {
            for (var target : t.targets()) {
                transforms.computeIfAbsent(target.className().replace('/','.'),k->new ArrayList<>()).add(new Job(t,target));
            }
        }
        System.err.println("[LayerPort/121] game transforms " + transforms.size() + " AT classes " + access.getTargets().size());
    }

    @SuppressWarnings("unchecked")
    private ClassNode patch(ClassNode node, Job job) {
        var t = job.transformer();
        if (job.target().targetType() == TargetType.CLASS)
            return ((ITransformer<ClassNode>)t).transform(node,null);
        if (job.target().targetType() == TargetType.METHOD) {
            for (int i=0; i<node.methods.size(); i++) {
                MethodNode method = node.methods.get(i);
                if (method.name.equals(job.target().elementName()) && method.desc.equals(job.target().elementDescriptor())) {
                    node.methods.set(i,((ITransformer<MethodNode>)t).transform(method,null));
                    return node;
                }
            }
        }
        throw new UnsupportedOperationException("Unhandled API patch "+job.target());
    }

    @Override public byte[] apply(String name, byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        Type type = Type.getObjectType(reader.getClassName());
        ClassNode node = new ClassNode();
        reader.accept(node,0);
        ClassNode original = node;
        node = LaunchContext.remap(node);
        boolean changed = original != node;
        if (!name.startsWith("net.minecraft.") && !name.startsWith("net.neoforged.") &&
                !name.startsWith("org.layerport.v121.")) {
            for (MethodNode m : node.methods) for (AbstractInsnNode n : m.instructions) {
                if (n instanceof MethodInsnNode c && c.getOpcode()==Opcodes.INVOKESTATIC &&
                        c.owner.equals("net/minecraft/world/item/ItemStack") && c.name.equals("parseOptional") &&
                        c.desc.equals("(Lnet/minecraft/core/HolderLookup$Provider;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/item/ItemStack;")) {
                    c.owner="org/layerport/v121/StackData";
                    changed=true;
                }
            }
        }
        if (name.equals("net.neoforged.neoforge.client.loading.ClientModLoader")) {
            Set<String> hooks = new HashSet<>();
            for (MethodNode m : node.methods) for (AbstractInsnNode n : m.instructions) {
                if (!(n instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC ||
                        !(call.owner.equals(node.name) || call.owner.equals("net/neoforged/neoforge/internal/CommonModLoader"))) continue;
                String key = call.name+call.desc;
                String replacement = switch (key) {
                    case "begin(Ljava/lang/Runnable;Z)V" -> "clientBegin";
                    case "load(Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;)V" -> "clientSetup";
                    case "finish(Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;)V" -> "clientFinish";
                    default -> null;
                };
                if (replacement == null) continue;
                if (!hooks.add(replacement)) throw new IllegalStateException("Duplicate client stage " + key);
                call.owner = "org/layerport/v121/Host";
                call.name = replacement;
            }
            if (hooks.size()!=3) throw new IllegalStateException("Client lifecycle calls " + hooks);
            changed = true;
        }
        if (name.equals("net.minecraft.server.Main")) {
            int hooks = 0;
            for (MethodNode method : node.methods) for (AbstractInsnNode n : method.instructions) {
                if (n instanceof MethodInsnNode call && call.owner.equals("net/neoforged/neoforge/server/loading/ServerModLoader")
                        && call.name.equals("load") && call.desc.equals("()V") && call.getOpcode() == Opcodes.INVOKESTATIC) {
                    call.owner = "org/layerport/v121/Host";
                    call.name = "initialize";
                    hooks++;
                }
            }
            if (hooks != 1) throw new IllegalStateException("Game entry count " + hooks);
            changed = true;
        }
        if (!cleaner.handlesClass(type,false).isEmpty())
            changed |= cleaner.processClassWithFlags(Phase.AFTER,node,type,"classloading") != 0;
        if (!extensions.handlesClass(type,false).isEmpty())
            changed |= extensions.processClass(Phase.AFTER,node,type);
        for (var job : transforms.getOrDefault(name,List.of())) {
            node = patch(node,job);
            changed = true;
        }
        if (access.getTargets().contains(type)) changed |= access.transform(node,type);
        if (!changed) return bytes;
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
