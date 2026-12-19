package io.layerport;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.lang.annotation.ElementType;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.objectweb.asm.*;

/** Read-only projections of real discoveries. A file can own multiple mod ids.
 * The scan index describes the original classes. Resource roots come from the
 * same validated snapshot (including any completed data migration) as Fabric. */
public final class Archives {
    public interface Descriptor {
        String getModId();
        String getDisplayName();
        ArtifactVersion getVersion();
        FileInfo getOwningFile();
    }
    public interface FileInfo {
        List<Loading.Info> getMods();
        FileHandle getFile();
    }
    public interface FileHandle {
        Contents getContents();
    }
    public interface Contents {
        Path resolve(String key);
        InputStream openFile(String key) throws IOException;
        void visitContent(String prefix, Visitor visitor);
        default byte[] readFile(String key) throws IOException {
            return IO.read(openFile(key),IO.NESTED_LIMIT);
        }
        default boolean containsFile(String key) { return Files.isRegularFile(resolve(key)); }
    }
    public interface Visitor { void visit(String key, Resource resource); }
    public interface Resource {
        InputStream open() throws IOException;
        default byte[] readAllBytes() throws IOException { return IO.read(open(),IO.NESTED_LIMIT); }
    }
    static final class Root implements Contents {
        final Path root;
        Root(Path root) { this.root=root.toAbsolutePath().normalize(); }
        public Path resolve(String key) {
            if (key.indexOf('\\')>=0 || key.indexOf('\0')>=0 || key.indexOf(':')>=0)
                throw new IllegalArgumentException("Invalid resource "+key);
            while (key.startsWith("/")) key=key.substring(1);
            for (String token:key.split("/")) if (token.equals(".") || token.equals(".."))
                throw new IllegalArgumentException("Invalid resource component "+key);
            Path file=root.resolve(key).normalize();
            if (!file.startsWith(root)) throw new IllegalArgumentException("Resource outside archive "+key);
            return file;
        }
        public InputStream openFile(String key) throws IOException { return Files.newInputStream(resolve(key)); }
        public void visitContent(String prefix, Visitor visitor) {
            Path dir=resolve(prefix);
            if (!Files.exists(dir)) return;
            try (Stream<Path> files=Files.walk(dir)) {
                files.filter(Files::isRegularFile).sorted().forEach(file->{
                    String key=root.relativize(file).toString().replace('\\','/');
                    visitor.visit(key,()->Files.newInputStream(file));
                });
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot enumerate "+prefix,e);
            }
        }
    }

    /** Enumerate the migrated file names before registries are ready. Worldgen
     * metadata is final, while old item stacks still require the game fixer. */
    static final class Pending implements Contents {
        private final Mod mod;
        private final Archive file;
        Pending(Mod mod,Archive file) { this.mod=mod;this.file=file; }
        public Path resolve(String key) { return file.ready().resolve(key); }
        public InputStream openFile(String key) throws IOException {
            return mod.viewPending ? RuntimeHost.instance.packs.pendingJson(mod,key.replaceFirst("^/+","")) :
                    file.ready().openFile(key);
        }
        public void visitContent(String prefix,Visitor visitor) {
            if (!mod.viewPending) { file.ready().visitContent(prefix,visitor);return; }
            if (!prefix.matches("[A-Za-z0-9._/-]*") || Arrays.asList(prefix.split("/")).contains(".."))
                throw new IllegalArgumentException(prefix);
            String dir=prefix.replaceFirst("^/+","").replaceFirst("/+$","");
            String start=dir.isEmpty()?"":dir+"/";
            try {
                if (!IO.valid(mod.path,mod.sha256)) throw new IOException("Changed archive "+mod.file);
                try (JarFile jf=new JarFile(mod.path.toFile())) {
                    Set<String> names=RuntimeHost.instance.packs.pendingNames(mod);
                    jf.stream().filter(e->!e.isDirectory()).map(e->e.getName())
                        .filter(n->!n.startsWith("data/") && !n.startsWith("assets/")).forEach(names::add);
                    names.stream().filter(n->n.startsWith(start) || n.equals(dir))
                        .forEach(n->visitor.visit(n,()->openFile(n)));
                }
            } catch (IOException e) { throw new UncheckedIOException("Early inventory of "+mod.file,e); }
        }
    }

    public static final class Archive implements FileHandle {
        final String id;
        Archive(String id) { this.id=id; }
        public Contents getContents() {
            Mod m=RuntimeHost.instance.plan.byId.get(id);
            if (m!=null && m.viewPending) return new Pending(m,this);
            return ready();
        }
        private Root ready() {
            List<Path> roots=RuntimeHost.instance.view.getModContainer(id)
                    .orElseThrow(()->new IllegalStateException("Missing archive "+id)).getRootPaths();
            if (roots.size()!=1) throw new IllegalStateException(id+" archive root count "+roots.size());
            return new Root(roots.get(0));
        }
    }
    public static final class Group implements FileInfo {
        final List<Loading.Info> mods=new ArrayList<>();
        private final Archive archive;
        final Mod original;
        Group(Mod original) { this.original=original; archive=new Archive(original.id); }
        public List<Loading.Info> getMods() { return Collections.unmodifiableList(mods); }
        public Archive getFile() { return archive; }
    }

    public static final class Annotation {
        private final Type type,owner;
        private final String member;
        private final ElementType target;
        Annotation(String type,Type owner,String member,ElementType target) {
            this.type=Type.getType(type);this.owner=owner;this.member=member;this.target=target;
        }
        public Type annotationType() { return type; }
        public Type clazz() { return owner; }
        public String memberName() { return member; }
        public ElementType targetType() { return target; }
    }
    public static final class Scan {
        private final Set<Annotation> annotations=new LinkedHashSet<>();
        private final List<FileInfo> owners;
        Scan(Group group) throws IOException {
            owners=Collections.singletonList(group);
            Mod mod=group.original;
            if (mod.classes.isEmpty()) return;
            if (!IO.valid(mod.path,mod.sha256)) throw new IOException("Changed archive "+mod.file);
            try (JarFile jf=new JarFile(mod.path.toFile())) {
                for (String name:mod.classes) {
                    ClassReader reader=new ClassReader(IO.entry(jf,name.replace('.','/')+".class",IO.CLASS_LIMIT));
                    read(reader);
                }
            }
        }
        void read(ClassReader reader) {
            Type owner=Type.getObjectType(reader.getClassName());
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public AnnotationVisitor visitAnnotation(String desc,boolean visible) {
                    annotations.add(new Annotation(desc,owner,owner.getClassName(),ElementType.TYPE));
                    return null;
                }
                @Override public FieldVisitor visitField(int flags,String name,String desc,String sig,Object initial) {
                    return new FieldVisitor(Opcodes.ASM9) {
                        @Override public AnnotationVisitor visitAnnotation(String a,boolean visible) {
                            annotations.add(new Annotation(a,owner,name,ElementType.FIELD));
                            return null;
                        }
                    };
                }
                @Override public MethodVisitor visitMethod(int flags,String name,String desc,String sig,String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override public AnnotationVisitor visitAnnotation(String a,boolean visible) {
                            annotations.add(new Annotation(a,owner,name+desc,ElementType.METHOD));
                            return null;
                        }
                    };
                }
            },ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        public Set<Annotation> getAnnotations() { return Collections.unmodifiableSet(annotations); }
        public List<FileInfo> getIModInfoData() { return owners; }
    }

    public enum Side {
        CLIENT, DEDICATED_SERVER;
        public boolean isClient() { return this==CLIENT; }
        public boolean isDedicatedServer() { return this==DEDICATED_SERVER; }
    }
    public static Side getDist() { return RuntimeHost.instance.game.client ? Side.CLIENT : Side.DEDICATED_SERVER; }
    public static Archives getCurrent() { return Loading.get().archives; }
    public Loading getLoadingModList() { return owner; }
    public boolean isProduction() { return Loading.isProduction(); }

    private final Loading owner;
    final List<Group> groups=new ArrayList<>();
    private List<Scan> scans;
    Archives(Loading owner) { this.owner=owner; }
    synchronized List<Scan> scans() {
        if (scans==null) {
            List<Scan> items=new ArrayList<>();
            int count=0;
            try {
                for (Group group:groups) {
                    Scan scan=new Scan(group);
                    count+=scan.annotations.size();
                    items.add(scan);
                }
            } catch (IOException e) { throw new UncheckedIOException(e); }
            scans=Collections.unmodifiableList(items);
            Main.log("archive annotation index %d archives, %d annotations",items.size(),count);
        }
        return scans;
    }
}
