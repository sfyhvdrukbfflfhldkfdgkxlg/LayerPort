package org.layerport.v121;

import java.io.*;
import java.nio.file.*;
import java.util.Objects;
import java.util.stream.Stream;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PathPackResources;
import net.neoforged.neoforgespi.locating.IModFile;

/** Newer archive operations backed by the active 21.1 mod's own SecureJar.
 * Paths and ownership stay inside the mod file system. No extraction to disk.
 */
public final class ArchiveAccess {
    private final Path root;

    private ArchiveAccess(Path path) {
        root=path.toAbsolutePath().normalize();
    }

    public static ArchiveAccess contents(IModFile file) {
        return new ArchiveAccess(file.getSecureJar().getRootPath());
    }

    private Path resolve(String key) {
        if (key.indexOf('\\')>=0 || key.indexOf('\0')>=0 || key.indexOf(':')>=0)
            throw new IllegalArgumentException("Invalid mod resource "+key);
        while (key.startsWith("/")) key=key.substring(1);
        for (String token:key.split("/")) if (token.equals(".") || token.equals(".."))
            throw new IllegalArgumentException("Invalid archive component "+key);
        Path path=root.resolve(key).normalize();
        if (!path.startsWith(root)) throw new IllegalArgumentException("Resource outside archive "+key);
        return path;
    }

    public InputStream openFile(String key) throws IOException {
        return Files.newInputStream(resolve(key));
    }

    @FunctionalInterface
    public interface Visitor {
        void visit(String key, Path file);
    }

    public void visitContent(String prefix, Visitor visitor) {
        Path dir=resolve(prefix);
        if (!Files.exists(dir)) return;
        try (Stream<Path> files=Files.walk(dir)) {
            files.filter(Files::isRegularFile).sorted().forEach(file->{
                String key=root.relativize(file).toString().replace('\\','/');
                visitor.visit(key,file);
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot enumerate "+prefix,e);
        }
    }

    /** The accessor mixin reads both fields when deriving overlay pack roots. */
    public static final class Pack extends PathPackResources {
        private final ArchiveAccess contents;
        private final String prefix;
        public Pack(PackLocationInfo location,ArchiveAccess contents,String prefix) {
            super(location,contents.resolve(prefix));
            this.contents=Objects.requireNonNull(contents);
            this.prefix=prefix;
        }
    }
}
