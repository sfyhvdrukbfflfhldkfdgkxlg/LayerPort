package io.layerport;

import java.io.*;
import java.util.*;
import java.util.jar.*;
import net.fabricmc.classtweaker.api.*;
import net.fabricmc.classtweaker.api.visitor.*;
import net.fabricmc.classtweaker.api.visitor.AccessWidenerVisitor.AccessType;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Apply both access dialects in host coordinates before Mixin inspects a target class. */
final class AccessRules implements Opcodes {
    private final Map<String,List<Rule>> byOwner = new LinkedHashMap<>();
    private final ClassTweaker widener = ClassTweaker.newInstance();
    private Set<String> clientClasses;
    private final Set<String> targets = new TreeSet<>();
    private final GameLoader loader;

    AccessRules(GameLoader loader) { this.loader = loader; }

    private static final class Rule {
        final String source, member, desc, visibility, ending;
        Rule(String source, String member, String desc, String modifier) {
            this.source = source; this.member = member; this.desc = desc;
            if (!modifier.matches("(public|protected|default|private)([+-]f)?"))
                throw new IllegalArgumentException("未知 AT 修饰符 " + modifier + " in " + source);
            visibility = modifier.split("[+-]",2)[0];
            ending = modifier.substring(visibility.length());
        }

        int change(int access) {
            int flags = access & ~(ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED);
            int old = (access & ACC_PUBLIC) != 0 ? 3 : (access & ACC_PROTECTED) != 0 ? 2 :
                    (access & ACC_PRIVATE) != 0 ? 0 : 1;
            int request = Arrays.asList("private","default","protected","public").indexOf(visibility);
            flags |= new int[]{ACC_PRIVATE,0,ACC_PROTECTED,ACC_PUBLIC}[Math.max(old,request)];
            if (ending.equals("-f")) flags &= ~ACC_FINAL;
            if (ending.equals("+f")) {
                if ((flags & ACC_ABSTRACT) != 0) throw new IllegalArgumentException("Cannot finalize abstract member " + source);
                flags |= ACC_FINAL;
            }
            return flags;
        }
    }

    private boolean clientOnly(String owner, Game game, Mod mod) {
        if (game.client || loader.getResource(owner + ".class") != null) return false;
        if (clientClasses == null) {
            try (JarFile client = new JarFile(game.file("client.jar").toFile())) {
                clientClasses = new HashSet<>();
                client.stream().map(JarEntry::getName).filter(path -> path.endsWith(".class")).forEach(clientClasses::add);
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        if (!clientClasses.contains(owner + ".class")) return false;
        String note = "客户端专用访问规则 " + owner;
        if (!mod.notes.contains(note)) mod.notes.add(note);
        return true;
    }

    void collect(Mod m, Symbols symbols) throws IOException {
        try (JarFile jar = new JarFile(m.path.toFile())) {
            if (m.aw != null) {
                byte[] raw = IO.entry(jar, m.aw, IO.META_LIMIT);
                String ns = ClassTweakerReader.readHeader(raw).getNamespace();
                String expected = symbols.fabric ? "intermediary" : (symbols.source.equals("26.4") ? "official" : "named");
                if (!expected.equals(ns)) throw new IOException("AccessWidener 需要 " + expected + "，实际 " + ns);
                ClassTweakerVisitor checked = new ClassTweakerVisitor() {
                    public void visitHeader(String namespace) { widener.visitHeader(namespace); }
                    public AccessWidenerVisitor visitAccessWidener(String owner) {
                        if (clientOnly(owner, symbols.game, m)) return null;
                        require(owner, null, null);
                        AccessWidenerVisitor out = widener.visitAccessWidener(owner);
                        return new AccessWidenerVisitor() {
                            public void visitClass(AccessType access, boolean transitive) {
                                out.visitClass(access, transitive);
                            }
                            public void visitMethod(String name, String desc, AccessType a, boolean transitive) {
                                require(owner,name,desc);
                                out.visitMethod(name,desc,a,transitive);
                            }
                            public void visitField(String name, String desc, AccessType a, boolean transitive) {
                                require(owner,name,desc);
                                out.visitField(name,desc,a,transitive);
                            }
                        };
                    }
                    public void visitInjectedInterface(String owner, String face, boolean transitive) {
                        if (clientOnly(owner, symbols.game, m)) return;
                        require(owner,null,null);
                        String type = face.indexOf('<') < 0 ? face : face.substring(0, face.indexOf('<'));
                        if (loader.getResource(type + ".class") == null)
                            throw new IllegalArgumentException("缺少注入接口 " + face + " → " + owner);
                        widener.visitInjectedInterface(owner,face,transitive);
                    }
                    public void visitEnumExtension(String owner, String mixin, boolean transitive) {
                        throw new UnsupportedOperationException("未实现枚举扩展 " + owner + " " + mixin);
                    }
                };
                ClassTweakerReader.create(ClassTweakerVisitor.remap(checked, symbols, ns, "runtime")).read(raw, ns);
                for (String n : widener.getTargets()) targets.add(n.replace('/', '.'));
            }
            for (String file : m.accessTransformers) {
                int line = 0;
                for (String row : IO.text(jar,file).split("\\r?\\n")) {
                    line++;
                    row = row.split("#",2)[0].trim();
                    if (row.isEmpty()) continue;
                    String[] words = row.split("\\s+");
                    String src = m.id + "/" + file + ":" + line;
                    if (words.length < 2 || words.length > 3) throw new IOException("AT 格式错误 " + src);
                    String rawOwner = words[1].replace('.', '/');
                    if (!symbols.game.client && (rawOwner.startsWith("net/minecraft/client/") ||
                            rawOwner.startsWith("com/mojang/blaze3d/"))) continue;
                    String owner = symbols.map(rawOwner);
                    String name = null, desc = null;
                    if (words.length == 3) {
                        int bracket = words[2].indexOf('(');
                        if (bracket > 0) {
                            name = words[2].substring(0, bracket);
                            desc = words[2].substring(bracket);
                            if (!name.equals("*")) {
                                name = symbols.mapMethodName(rawOwner, name, desc);
                                desc = symbols.mapMethodDesc(desc);
                            }
                        } else {
                            String field = words[2];
                            // 1.21.1 moved brewing tables onto the per-world PotionBrewing.
                            // Widen the actual lists. No GETSTATIC call is rewritten as GETFIELD.
                            if (symbols.game.version.equals("1.21.1") &&
                                    rawOwner.equals("net/minecraft/world/item/alchemy/PotionBrewing")) {
                                switch (field) {
                                case "POTION_MIXES": field = "potionMixes"; break;
                                case "CONTAINER_MIXES": field = "containerMixes"; break;
                                case "ALLOWED_CONTAINER": field = "containers"; break;
                                }
                                if (!field.equals(words[2])) m.notes.add("AT 迁移 " + words[2] + " → " + field);
                            }
                            name = field.equals("*") ? "*" : symbols.mapFieldName(rawOwner, field, null);
                        }
                    }
                    if (loader.getResource(owner + ".class") == null)
                        throw new IOException("AT 目标不存在 " + owner + " in " + src);
                    byOwner.computeIfAbsent(owner, k -> new ArrayList<>()).add(new Rule(src, name, desc, words[0]));
                    targets.add(owner.replace('/','.'));
                    int dollar = owner.lastIndexOf('$');
                    if (dollar >= 0) targets.add(owner.substring(0,dollar).replace('/', '.'));
                }
            }
        }
    }

    private final Map<String,ClassNode> metadata = new HashMap<>();

    private void require(String owner, String name, String desc) {
        ClassNode node = metadata.computeIfAbsent(owner, key -> {
            try {
                ClassNode cn = new ClassNode();
                new ClassReader(loader.read(key)).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                return cn;
            } catch (ClassNotFoundException | IOException e) {
                throw new IllegalArgumentException("AccessWidener 目标类不存在 " + key, e);
            }
        });
        if (name == null) return;
        if (desc.startsWith("(")) {
            for (MethodNode method : node.methods) if (method.name.equals(name) && method.desc.equals(desc)) return;
        } else {
            for (FieldNode field : node.fields) if (field.name.equals(name) && field.desc.equals(desc)) return;
        }
        throw new IllegalArgumentException("AccessWidener 目标签名不存在 " + owner + "." + name + desc);
    }

    private void applyRules(ClassNode node) {
        for (InnerClassNode inner : node.innerClasses)
            for (Rule rule : byOwner.getOrDefault(inner.name, Collections.emptyList()))
                if (rule.member == null) inner.access = rule.change(inner.access);
        for (Rule rule : byOwner.getOrDefault(node.name, Collections.emptyList())) {
            if (rule.member == null) { node.access = rule.change(node.access); continue; }
            int matched = 0;
            if (rule.desc == null) {
                for (FieldNode field : node.fields) if (rule.member.equals("*") || rule.member.equals(field.name)) {
                    field.access = rule.change(field.access);
                    matched++;
                }
            } else {
                for (MethodNode method : node.methods) {
                    if (rule.member.equals("*") ? method.name.startsWith("<") :
                        (!rule.member.equals(method.name) || !method.desc.equals(rule.desc))) continue;
                    method.access = rule.change(method.access);
                    matched++;
                }
            }
            if (matched == 0) throw new IllegalArgumentException("AT 规则未匹配 " + rule.source + " " + node.name + "." + rule.member);
        }
    }

    void prepare() throws IOException, ClassNotFoundException {
        Set<String> nests = new TreeSet<>();
        for (String name : targets) {
            ClassReader reader = new ClassReader(loader.read(name));
            ClassNode original = new ClassNode();
            reader.accept(original,ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            ClassNode target = new ClassNode();
            ClassVisitor visitor = widener.createClassVisitor(ASM9, target, (extra, bytes) -> {
                throw new UnsupportedOperationException("需要生成新的访问辅助类 " + extra);
            });
            reader.accept(visitor, 0);
            applyRules(target);
            // Obfuscators reuse private names in subclasses. Merely making each method
            // public final can turn valid classes into an illegal override. Isolate those
            // private declarations and rebind all legitimate nestmate calls and handles.
            if (!name.contains(".")) {
                Set<String> privateMethods = new HashSet<>();
                for (MethodNode m : original.methods)
                    if ((m.access & (ACC_PRIVATE | ACC_STATIC)) == ACC_PRIVATE && !m.name.startsWith("<"))
                        privateMethods.add(m.name + m.desc);
                for (MethodNode m : target.methods)
                    if ((m.access & ACC_PRIVATE) == 0 && privateMethods.contains(m.name + m.desc)) {
                        String alias = "layerport$access$" + target.name + "$" + m.name;
                        loader.widened.put(target.name + "." + m.name + m.desc, alias);
                        nests.add(target.nestHostClass == null ? target.name : target.nestHostClass);
                    }
            }
            ClassWriter writer = new ClassWriter(0);
            target.accept(writer);
            loader.prepared.put(name, writer.toByteArray());
            loader.transform.add(name);
        }
        if (!nests.isEmpty()) renamePrivate(nests);
        if (!targets.isEmpty()) Main.log("access changes prepared for %d classes", targets.size());
        metadata.clear();
    }

    private void renamePrivate(Set<String> nests) throws IOException, ClassNotFoundException {
        Set<String> affected = new TreeSet<>(nests);
        for (String host : nests) {
            ClassNode root = new ClassNode();
            new ClassReader(loader.read(host)).accept(root, ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            if (root.nestMembers != null) affected.addAll(root.nestMembers);
        }
        Remapper remap = new Remapper(ASM9) {
            @Override public String mapMethodName(String owner, String name, String desc) {
                return loader.widenedMethod(owner, name, desc);
            }
        };
        for (String owner : affected) {
            if (loader.getResource(owner + ".class") == null) continue;
            ClassReader reader = new ClassReader(loader.read(owner));
            ClassWriter writer = new ClassWriter(0);
            reader.accept(new ClassRemapper(writer, remap), 0);
            String name = owner.replace('/', '.');
            loader.prepared.put(name, writer.toByteArray());
            loader.transform.add(name);
        }
        Main.log("isolated %d widened private methods in %d nests", loader.widened.size(), nests.size());
    }
}
