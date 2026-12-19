package io.layerport;

import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/**
 * Pure class-file inspection. No Class.forName, no mixin plugins, no mod initializers.
 * Resolve owner/name/descriptor through superclasses and interfaces before loading a world.
 * Calls added by mixins or behind optional branches are reported separately from definite errors.
 */
final class LinkAudit implements Opcodes {
    private static final String CORE = "io/layerport/";
    private final GameLoader loader;
    private final Map<String,Shape> definitions = new HashMap<>();
    private final boolean full;
    private boolean lowering,client;
    private boolean forgeUpgrade;

    private boolean jei;
    LinkAudit forgeUpgrade(boolean client) {
        jei=client && shape("mezz/jei/api/IModPlugin")!=null;
        forgeUpgrade=true;
        this.client=client;
        return this;
    }

    LinkAudit(GameLoader loader, boolean full) { this.loader = loader; this.full = full; }

    LinkAudit lowering(boolean client) {
        this.lowering=true;
        this.client=client;
        return this;
    }

    private boolean required(String owner) {
        if (!lowering) return false;
        // Dedicated game bundles lack the client API. The client audit checks
        // both sides. Optional third-party configuration screens stay optional.
        if (!client && (owner.startsWith("net/minecraft/client/") || owner.startsWith("net/neoforged/neoforge/client/")
                || owner.startsWith("com/mojang/blaze3d/"))) return false;
        return owner.startsWith("java/") || owner.startsWith("net/minecraft/") ||
               owner.startsWith("net/neoforged/") || owner.startsWith("org/layerport/v121/");
    }

    private static final class Shape extends ClassVisitor {
        boolean isInterface;
        final Map<String,Integer> members = new HashMap<>();
        final List<String> parents = new ArrayList<>();
        Shape() { super(ASM9); }
        @Override public void visit(int v, int access, String name, String sig, String parent, String[] interfaces) {
            isInterface = (access & ACC_INTERFACE) != 0;
            if (parent != null) parents.add(parent);
            Collections.addAll(parents, interfaces);
        }
        @Override public FieldVisitor visitField(int access, String name, String desc, String sig, Object value) {
            members.put(name + ":" + desc, access);
            return null;
        }
        @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
            members.put(name + desc, access);
            return null;
        }
    }

    private Shape shape(String name) {
        if (definitions.containsKey(name)) return definitions.get(name);
        String resource = name + ".class";
        Shape shape = null;
        ClassLoader cp = name.startsWith(CORE) ? LinkAudit.class.getClassLoader() : loader;
        try (InputStream input = cp.getResourceAsStream(resource)) {
            if (input != null) {
                shape = new Shape();
                new ClassReader(input).accept(shape, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
        definitions.put(name, shape);
        return shape;
    }

    Boolean interfaceType(String owner) {
        if (!gameType(owner)) return null;
        Shape definition = shape(owner);
        return definition == null ? null : definition.isInterface;
    }

    private boolean missingClientAncestor(String name) {
        Set<String> seen=new HashSet<>();
        while (name!=null && name.startsWith("net/minecraft/client/") && seen.add(name)) {
            Shape found=shape(name);
            if (found==null) return true;
            name=found.parents.isEmpty()?null:found.parents.get(0);
        }
        return false;
    }

    boolean publicMember(String owner, String selector, boolean isStatic) {
        Shape definition=shape(owner);
        if (definition==null) return false;
        Integer access=definition.members.get(selector);
        return access!=null && (access&ACC_PUBLIC)!=0 && ((access&ACC_STATIC)!=0)==isStatic;
    }

    private String resolve(String owner, String selector, boolean isStatic) {
        if (shape(owner) == null) return "缺类 " + owner;
        if (selector == null) return null;
        Set<String> seen = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            String name = queue.removeFirst();
            if (!seen.add(name)) continue;
            Shape current = shape(name);
            if (current == null) continue;
            Integer access = current.members.get(selector);
            if (access != null) {
                if (((access & ACC_STATIC) != 0) != isStatic) return "静态属性不符 " + owner + "." + selector;
                return null;
            }
            if (!selector.startsWith("<init>")) queue.addAll(current.parents);
        }
        return "缺成员 " + owner + "." + selector;
    }

    private static boolean gameType(String owner) {
        if (owner.startsWith("net/minecraft/") || owner.startsWith("com/mojang/blaze3d/")) return true;
        if (owner.length() == 0 || owner.indexOf('/') >= 0 || owner.charAt(0) == '[') return false;
        int n = owner.indexOf('$');
        n = n < 0 ? owner.length() : n;
        if (n > 6) return false;
        for (int i = 0; i < n; i++) if (owner.charAt(i) < 'a' || owner.charAt(i) > 'z') return false;
        return true;
    }

    // A mixin may invoke this.inheritedMethod() with the mixin itself as bytecode
    // owner. Look through that owner only when there is exactly one game target.
    // Possible additions by other mixins remain link risks, never hard failures.
    private static final String MIXIN="Lorg/spongepowered/asm/mixin/";
    private static final class MixinShape {
        String owner;
        final Set<String> declared = new HashSet<>();
        final Map<String,Integer> shadows = new LinkedHashMap<>();

        void member(String name, String descriptor, int access, List<AnnotationNode> annotations) {
            declared.add(name+descriptor);
            for (AnnotationNode a : annotations) {
                if (!a.desc.equals(MIXIN+"Shadow;") && !a.desc.equals(MIXIN+"Overwrite;")) continue;
                Object aliases=FmlMetadata.value(a,"aliases");
                if (aliases instanceof List && !((List<?>)aliases).isEmpty()) continue;
                String prefix=(String)FmlMetadata.value(a,"prefix");
                if (prefix==null) prefix="shadow$";
                if (a.desc.equals(MIXIN+"Shadow;") && name.startsWith(prefix)) name=name.substring(prefix.length());
                shadows.put(name+descriptor,access);
            }
        }
    }

    private static MixinShape mixin(ClassReader cls) {
        ClassNode node=new ClassNode();
        cls.accept(node,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        for (AnnotationNode a : FmlMetadata.both(node.visibleAnnotations,node.invisibleAnnotations)) {
            if (!a.desc.equals(MIXIN+"Mixin;")) continue;
            Set<String> targets=new HashSet<>();
            for (String key : Arrays.asList("value","targets")) {
                Object raw=FmlMetadata.value(a,key);
                if (raw instanceof List) for (Object t : (List<?>)raw)
                    targets.add(t instanceof Type ? ((Type)t).getInternalName() : t.toString().replace('.','/'));
            }
            if (targets.size()!=1) return null;
            MixinShape shape=new MixinShape();
            shape.owner=targets.iterator().next();
            if (!gameType(shape.owner)) return null;
            for (FieldNode f : node.fields) shape.member(f.name,":"+f.desc,f.access,
                    FmlMetadata.both(f.visibleAnnotations,f.invisibleAnnotations));
            for (MethodNode m : node.methods) shape.member(m.name,m.desc,m.access,
                    FmlMetadata.both(m.visibleAnnotations,m.invisibleAnnotations));
            return shape;
        }
        return null;
    }

    void inspect(Mod mod, byte[] bytes) {
        ClassReader cls = new ClassReader(bytes);
        String origin = cls.getClassName();
        MixinShape target=full && !mod.mixins.isEmpty() ? mixin(cls) : null;
        cls.accept(new ClassVisitor(ASM9) {
            private void inspect(String site, String owner, String selector, boolean isStatic) {
                if (target!=null && owner.equals(origin) && selector!=null && !target.declared.contains(selector))
                    owner=target.owner;
                boolean core = owner.startsWith(CORE) || owner.startsWith("org/layerport/v26/") || required(owner);
                if (forgeUpgrade && !client && (owner.startsWith("net/minecraft/client/") ||
                        owner.startsWith("net/neoforged/neoforge/client/") || owner.startsWith("com/mojang/blaze3d/"))) return;
                boolean api=forgeUpgrade && (owner.startsWith("net/minecraftforge/") ||
                        (jei && owner.startsWith("mezz/jei/")) ||
                        owner.startsWith("net/neoforged/") || owner.startsWith("org/layerport/v121/") ||
                        owner.startsWith("com/simibubi/create/") || owner.startsWith("com/tterrag/registrate/") ||
                        owner.startsWith("dev/engine_room/flywheel/") || owner.startsWith("net/createmod/") ||
                        mod.classes.contains(owner.replace('/','.')));
                if (!core && (lowering || !full || (!api && !gameType(owner)))) return;
                String why = resolve(owner, selector, isStatic);
                // A reference to this.inheritedField on a direct RenderType
                // or sound subclass cannot be resolved from a dedicated jar.
                // Keep it visible to the user. The client must resolve it.
                String parent=cls.getSuperName();
                if (forgeUpgrade && !client && why!=null && why.startsWith("缺成员 ") && owner.equals(origin)
                        && missingClientAncestor(parent)
                        && selector!=null && !selector.startsWith("<init>") && mod.classes.contains(origin.replace('/','.'))) {
                    String note="仅客户端继承检查 "+parent+" ← "+origin+"."+selector;
                    if (!mod.notes.contains(note)) mod.notes.add(note);
                    return;
                }
                if (why==null && forgeUpgrade && selector!=null && !mod.classes.contains(owner.replace('/','.'))) {
                    Integer access=shape(owner).members.get(selector);
                    if (access!=null && (access&ACC_PRIVATE)!=0)
                        why="私有成员 "+owner+"."+selector;
                }
                if (why == null) return;
                String desc = why + " ← " + origin + "." + site;
                if (core) {
                    if (mod.errors.size() < 30 && !mod.errors.contains(desc)) mod.errors.add(desc);
                } else if (mod.linkRisks.size() < 150 && !mod.linkRisks.contains(desc)) mod.linkRisks.add(desc);
                else if (mod.linkRisks.size() == 150) mod.linkRisks.add("已达到单模组 150 条静态诊断上限");
            }

            private void descriptor(String site, Type type) {
                if (type.getSort() == Type.OBJECT) inspect(site, type.getInternalName(), null, false);
                else if (type.getSort() == Type.ARRAY) descriptor(site, type.getElementType());
                else if (type.getSort() == Type.METHOD) {
                    for (Type arg : type.getArgumentTypes()) descriptor(site, arg);
                    descriptor(site, type.getReturnType());
                }
            }

            @Override public void visit(int v, int access, String name, String sig, String parent, String[] interfaces) {
                if (target!=null) {
                    for (Map.Entry<String,Integer> e : target.shadows.entrySet())
                        inspect("<mixin>",target.owner,e.getKey(),(e.getValue()&ACC_STATIC)!=0);
                }
                if (parent != null) inspect("<super>", parent, null, false);
                for (String face : interfaces) inspect("<interface>", face, null, false);
            }
            @Override public FieldVisitor visitField(int access, String name, String desc, String sig, Object value) {
                if (full) descriptor(name, Type.getType(desc));
                return null;
            }
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (full) descriptor(name, Type.getMethodType(desc));
                return new MethodVisitor(ASM9) {
                    @Override public void visitMethodInsn(int op, String own, String id, String d, boolean itf) {
                        inspect(name, own, id + d, op == INVOKESTATIC);
                        if (forgeUpgrade && definitions.containsKey(own)) {
                            Shape resolved=definitions.get(own);
                            if (resolved!=null && resolved.isInterface!=itf) {
                                String mismatch="接口方法引用不符 "+own+"."+id+d+" ← "+origin+"."+name;
                                if (!mod.errors.contains(mismatch)) mod.errors.add(mismatch);
                            }
                        }
                    }
                    @Override public void visitFieldInsn(int op, String own, String id, String d) {
                        inspect(name, own, id + ":" + d, op == GETSTATIC || op == PUTSTATIC);
                    }
                    @Override public void visitTypeInsn(int opcode, String type) { inspect(name, type, null, false); }
                    @Override public void visitLdcInsn(Object value) {
                        if (full && value instanceof Type) descriptor(name, (Type)value);
                        if (!(value instanceof Handle)) return;
                        Handle h = (Handle)value;
                        int t = h.getTag();
                        inspect(name, h.getOwner(), h.getName() + (t <= H_PUTSTATIC ? ":" : "") + h.getDesc(),
                                t == H_GETSTATIC || t == H_PUTSTATIC || t == H_INVOKESTATIC);
                    }
                    @Override public void visitInvokeDynamicInsn(String key, String d, Handle bootstrap, Object... args) {
                        visitLdcInsn(bootstrap);
                        for (Object arg : args) visitLdcInsn(arg);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
