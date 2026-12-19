package io.layerport;

import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Install additional map codecs before the target freezes its own registries. */
final class TerrainHooks implements GameLoader.Pass,Opcodes {
    private static final String GEN="net.minecraft.world.level.levelgen.";
    private static final String FEATURES=GEN+"feature.FeatureTypes";
    private static final String MODIFIERS=GEN+"placement.PlacementModifierTypes";
    private static final String CARVERS=GEN+"carver.WorldCarverTypes";
    private static final String GENERATOR=GEN+"NoiseBasedChunkGenerator";
    private static final String BUILDER=GEN+"ChunkTerrainBuilder";
    private static final String REG="(Lnet/minecraft/core/WritableRegistry;)V";
    private static final String CHUNK="Lnet/minecraft/world/level/chunk/ChunkAccess;";
    private static final String MASK="Lnet/minecraft/world/level/chunk/CarvingMask;";
    private static final String FILL="("+CHUNK+"Lnet/minecraft/world/level/levelgen/NoiseChunk;"+MASK+")V";

    static void install(GameLoader loader) throws IOException {
        TerrainHooks hooks=new TerrainHooks();
        register(loader,hooks,Arrays.asList(FEATURES,MODIFIERS,CARVERS,BUILDER,GENERATOR));
    }

    static void installEarly(GameLoader loader) throws IOException {
        Map<String,String> types=new LinkedHashMap<>();
        types.put(GEN+"feature.Feature","features");
        types.put(GEN+"placement.PlacementModifierType","modifiers");
        types.put(GEN+"carver.WorldCarver","carvers");
        register(loader,(name,bytes)->{
            String function=types.get(name);
            if (function==null) return bytes;
            ClassNode type=new ClassNode();
            new ClassReader(bytes).accept(type,0);
            int sites=0;
            for (MethodNode m:type.methods) if (m.name.equals("<clinit>") && m.desc.equals("()V")) {
                for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==RETURN) {
                    m.instructions.insertBefore(n,new MethodInsnNode(INVOKESTATIC,
                            EngineAdapters.TERRAIN.replace('.','/'),function,"()V",false));
                    sites++;
                }
            }
            if (sites!=1) throw new IllegalStateException("26.1.2 registry "+name+" sites="+sites);
            ClassWriter writer=new ClassWriter(0);
            type.accept(writer);
            return writer.toByteArray();
        },types.keySet());
    }

    private static void register(GameLoader loader,GameLoader.Pass hooks,Collection<String> names) throws IOException {
        for (String name:names) {
            if (loader.loaded(name)) throw new IOException("错过注册窗口 "+name);
            try {
                hooks.apply(name,loader.read(name));
            } catch (Exception ex) { throw new IOException("Cannot validate worldgen injection for "+name,ex); }
            loader.transform.add(name);
        }
        loader.passes.add(hooks);
    }

    @Override public byte[] apply(String name,byte[] bytes) {
        boolean terrain=BUILDER.equals(name);
        if (GENERATOR.equals(name)) return phasedMask(bytes);
        if (!terrain && !FEATURES.equals(name) && !MODIFIERS.equals(name) && !CARVERS.equals(name)) return bytes;
        ClassNode cls=new ClassNode();
        new ClassReader(bytes).accept(cls,0);
        int matched=0;
        for (MethodNode m:cls.methods) {
            if (terrain ? !(m.name.equals("fillChunk") && m.desc.equals(FILL) && (m.access&ACC_STATIC)==0)
                    : !(m.name.equals("bootstrap") && m.desc.equals(REG) && (m.access&ACC_STATIC)!=0)) continue;
            for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==RETURN) {
                InsnList steps=new InsnList();
                steps.add(new VarInsnNode(ALOAD,terrain?1:0));
                if (terrain) steps.add(new VarInsnNode(ALOAD,3));
                String call=terrain?"remember":FEATURES.equals(name)?"features":CARVERS.equals(name)?"carvers":"modifiers";
                steps.add(new MethodInsnNode(INVOKESTATIC,EngineAdapters.TERRAIN.replace('.','/'),call,
                        terrain ? "("+CHUNK+MASK+")V" : REG,false));
                m.instructions.insertBefore(n,steps);
                matched++;
            }
        }
        if (matched!=1) throw new IllegalStateException("26.4 worldgen hook "+name+" sites="+matched);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] phasedMask(byte[] bytes) {
        ClassNode cls=new ClassNode();
        new ClassReader(bytes).accept(cls,0);
        String old=MASK.substring(1,MASK.length()-1);
        String replacement=EngineAdapters.TERRAIN.replace('.','/')+"$PhasedMask";
        int allocations=0,constructors=0;
        for (MethodNode m:cls.methods) if (m.name.equals("generateCarvingMask") && m.desc.endsWith(")"+MASK)) {
            for (AbstractInsnNode n:m.instructions.toArray()) {
                if (n.getOpcode()==NEW && ((TypeInsnNode)n).desc.equals(old)) {
                    ((TypeInsnNode)n).desc=replacement;
                    allocations++;
                } else if (n.getOpcode()==INVOKESPECIAL) {
                    MethodInsnNode c=(MethodInsnNode)n;
                    if (c.name.equals("<init>") && c.owner.equals(old) && c.desc.equals("(II)V")) {
                        c.owner=replacement;
                        constructors++;
                    }
                }
            }
        }
        if (allocations!=1 || constructors!=1) throw new IllegalStateException("Unknown carving mask allocation site");
        ClassWriter writer=new ClassWriter(0);
        cls.accept(writer);
        return writer.toByteArray();
    }
}
