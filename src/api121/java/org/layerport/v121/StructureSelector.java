package org.layerport.v121;

import java.io.*;
import java.util.*;
import java.lang.invoke.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * Link the original, stateless IWorldGenerator feature program. It is not safe
 * to let a 1.12 WorldGenerator request or write neighbouring chunks from an
 * async generation worker. We replace its four placement boundaries with
 * submissions to Minecraft's structure pipeline, before any blocks are placed.
 */
final class StructureSelector {
    private static final String ROOT="xxrexraptorxx/additionalstructures/";
    private static final String OLD=ROOT+"world/WorldGenStructures";
    private static final String NAMES=ROOT+"world/StructureList";
    private static final String SETTINGS=ROOT+"config/ConfigStructures";
    private static final String DICT="net/minecraftforge/common/BiomeDictionary";
    private static final String SESSION=Type.getInternalName(LegacyStructure.Session.class);
    private static final String NEW="org/layerport/v121/Version12Selector";
    private final MethodHandle overworld,end;

    private static ClassNode read(String internalName) throws IOException {
        ClassNode node=new ClassNode();
        try (InputStream source=StructureSelector.class.getResourceAsStream("/"+internalName+".class")) {
            if (source==null) throw new FileNotFoundException(internalName);
            new ClassReader(source).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        if (!internalName.equals(node.name)) throw new IOException("Unexpected class "+node.name);
        return node;
    }

    private static Map<String,Object> fields(String owner) throws IOException {
        Map<String,Object> fields=new HashMap<>();
        ClassNode source=read(owner);
        for (MethodNode m:source.methods) if (m.name.equals("<clinit>")) {
            for (AbstractInsnNode n:m.instructions) if (n.getOpcode()==PUTSTATIC && n instanceof FieldInsnNode f) {
                if (!f.owner.equals(owner)) throw new IOException("Foreign initializer "+f.owner);
                AbstractInsnNode value=n.getPrevious();
                if (owner.equals(NAMES)) {
                    if (!(value instanceof MethodInsnNode ctor) || !ctor.name.equals("<init>") ||
                            !ctor.owner.equals(ROOT+"world/StructureGenerator"))
                        throw new IOException("Expected a structure name at "+f.name);
                    value=value.getPrevious();
                }
                Object literal;
                if (value instanceof IntInsnNode i && i.getOpcode()==SIPUSH) literal=i.operand;
                else if (value.getOpcode()==FCONST_1) literal=1.0f;
                else if (value instanceof LdcInsnNode l && l.cst instanceof String s && s.matches("[a-z0-9_]+")) literal=s;
                else throw new IOException("Invalid initializer at "+f.name);
                if (fields.put(f.name,literal)!=null) throw new IOException("Duplicate "+f.name);
            }
        }
        return fields;
    }

    private static void dispatch(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.visitVarInsn(ALOAD,2);
        method.visitLdcInsn(method.name);
        method.visitVarInsn(ALOAD,1);
        method.visitVarInsn(ALOAD,3);
        method.visitVarInsn(ILOAD,4);
        method.visitVarInsn(ILOAD,5);
        method.visitVarInsn(ALOAD,7);
        method.visitVarInsn(ALOAD,0);
        method.visitVarInsn(ALOAD,3);
        method.visitVarInsn(ILOAD,6);
        method.visitMethodInsn(INVOKESPECIAL,OLD,"generationChanceRoll","(Ljava/util/Random;I)Z",false);
        method.visitMethodInsn(INVOKEVIRTUAL,SESSION,"attempt",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/util/Random;IILjava/util/Set;Z)V",false);
        method.visitInsn(RETURN);
    }

    @SuppressWarnings("deprecation")
    StructureSelector() throws Exception {
        Map<String,Object> names=fields(NAMES),settings=fields(SETTINGS);
        ClassNode node=read(OLD);
        node.interfaces.clear();
        node.innerClasses.clear();
        node.methods.removeIf(m->m.name.equals("generate"));
        int calls=0,placements=0;
        for (MethodNode method:node.methods) {
            method.signature=null;
            if (method.name.endsWith("Structure")) {
                dispatch(method);
                placements++;
                continue;
            }
            for (AbstractInsnNode n:method.instructions.toArray()) {
                if (n instanceof FieldInsnNode f) {
                    if (f.getOpcode()!=GETSTATIC) throw new IOException("Non-constant "+f.name);
                    Object constant=switch(f.owner) {
                        case NAMES -> names.get(f.name);
                        case SETTINGS -> settings.get(f.name);
                        case DICT+"$Type" -> f.name;
                        default -> null;
                    };
                    if (constant==null) throw new IOException("Missing default "+f.owner+"."+f.name);
                    method.instructions.set(f,new LdcInsnNode(constant));
                } else if (n instanceof MethodInsnNode call) {
                    if (call.owner.equals(DICT) && call.name.equals("getBiomes")) {
                        method.instructions.set(call,new MethodInsnNode(INVOKESTATIC,"java/util/Collections","singleton",
                                "(Ljava/lang/Object;)Ljava/util/Set;",false));
                    } else if (call.owner.equals(OLD) && call.name.endsWith("Structure")) calls++;
                }
            }
        }
        if (names.size()!=181 || settings.size()!=59 || placements!=4 || calls!=291)
            throw new IOException("Unrecognized 1.12 template selector "+names.size()+"/"+settings.size()+"/"+calls);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(new ClassRemapper(writer,new Remapper() {
            @Override public String map(String name) {
                return switch(name) {
                    case OLD -> NEW;
                    case "net/minecraft/world/World" -> SESSION;
                    case ROOT+"world/StructureGenerator","net/minecraft/world/gen/feature/WorldGenerator" -> "java/lang/String";
                    default -> name;
                };
            }
        }));
        MethodHandles.Lookup lookup=MethodHandles.lookup();
        Class<?> engine=lookup.defineClass(writer.toByteArray());
        Object instance=engine.getConstructor().newInstance();
        MethodType type=MethodType.methodType(void.class,LegacyStructure.Session.class,Random.class,int.class,int.class);
        overworld=lookup.findVirtual(engine,"generateOverworldFeatures",type).bindTo(instance);
        end=lookup.findVirtual(engine,"generateEndFeatures",type.appendParameterTypes(Set.class)).bindTo(instance);
        System.out.println("[LayerPort] 1.12 template program: "+calls+" selection sites, "+names.size()+" template names");
    }

    void select(LegacyStructure.Session session, Random rng, int x, int z, boolean theEnd) {
        try {
            if (theEnd) end.invokeExact(session,rng,x,z,Set.of("END"));
            else overworld.invokeExact(session,rng,x,z);
        } catch (RuntimeException | Error cause) {
            throw cause;
        } catch (Throwable ex) {
            throw new IllegalStateException("1.12 template selection failed",ex);
        }
    }
}
