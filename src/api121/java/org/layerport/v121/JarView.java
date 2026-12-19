package org.layerport.v121;

import cpw.mods.jarhandling.SecureJar;
import java.io.*;
import java.lang.module.ModuleDescriptor;
import java.net.URI;
import java.nio.file.*;
import java.security.CodeSigner;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.*;

/** A module's resource view, using Java 21's public zipfs and JAR verifier. No JVM-internal lookups. */
final class JarView implements SecureJar, SecureJar.ModuleDataProvider {
    private final String name;
    private final Path file;
    private final FileSystem resources;
    private final JarFile jar;
    private final Manifest manifest;
    private final ModuleDescriptor module;
    private final boolean signatures;
    private final Map<String,Status> status = new ConcurrentHashMap<>();
    private final Map<String,CodeSigner[]> signers = new ConcurrentHashMap<>();

    JarView(String id, Path path) throws IOException {
        file = path;
        jar = new JarFile(path.toFile(),true);
        manifest = Objects.requireNonNullElseGet(jar.getManifest(), Manifest::new);
        signatures = jar.stream().anyMatch(e -> e.getName().matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)"));
        String automatic = manifest.getMainAttributes().getValue("Automatic-Module-Name");
        name = automatic == null ? id.replace('-','_') : automatic;
        var packages = new TreeSet<String>();
        jar.stream().map(JarEntry::getName).filter(n -> n.endsWith(".class") && n.indexOf('/') > 0 &&
                !n.startsWith("META-INF/")).forEach(n -> packages.add(n.substring(0,n.lastIndexOf('/')).replace('/','.')));
        module = ModuleDescriptor.newAutomaticModule(name).packages(packages).build();
        resources = FileSystems.newFileSystem(file, Map.of());
    }

    private String key(String path) {
        while (path.startsWith("/")) path = path.substring(1);
        if (path.contains("\\") || path.contains("\0"))
            throw new IllegalArgumentException("Invalid path in " + name + " " + path);
        // Some resource finders request a directory's parent (e.g. data/..). Only
        // remove an actual preceding path component, never move above the ZIP root.
        Deque<String> parts = new ArrayDeque<>();
        for (String part : path.split("/")) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (parts.isEmpty()) throw new IllegalArgumentException("Outside JAR " + name + " " + path);
                parts.removeLast();
            } else parts.addLast(part);
        }
        return String.join("/",parts);
    }

    @Override public String name() { return name; }
    @Override public URI uri() { return file.toUri(); }
    @Override public ModuleDescriptor descriptor() { return module; }
    @Override public ModuleDataProvider moduleDataProvider() { return this; }
    @Override public Path getPrimaryPath() { return file; }
    @Override public Path getRootPath() { return resources.getPath("/"); }
    @Override public Path getPath(String first, String... rest) {
        return getRootPath().resolve(key(resources.getPath(first,rest).toString()));
    }
    @Override public Manifest getManifest() { return new Manifest(manifest); }
    @Override public boolean hasSecurityData() { return signatures; }
    @Override public Optional<URI> findFile(String path) {
        Path p = getPath(path);
        return Files.exists(p) ? Optional.of(p.toUri()) : Optional.empty();
    }
    @Override public Optional<InputStream> open(String path) {
        JarEntry entry = jar.getJarEntry(key(path));
        if (entry == null || entry.isDirectory()) return Optional.empty();
        try { return Optional.of(jar.getInputStream(entry)); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    @Override public CodeSigner[] getManifestSigners() {
        return verifyAndGetSigners(JarFile.MANIFEST_NAME, null);
    }

    @Override public Status getFileStatus(String name) {
        String path = key(name);
        if (!signatures || jar.getEntry(path)==null) return Status.NONE;
        return status.getOrDefault(path,Status.UNVERIFIED);
    }

    @Override public Status verifyPath(Path path) {
        if (path.getFileSystem() != resources) throw new IllegalArgumentException("Foreign resource " + path);
        verifyAndGetSigners(path.toString(),null);
        return getFileStatus(path.toString());
    }

    @Override public CodeSigner[] verifyAndGetSigners(String name, byte[] input) {
        String path = key(name);
        if (!signatures) return null;
        JarEntry entry = jar.getJarEntry(path);
        if (entry == null || entry.isDirectory()) return null;
        try (InputStream stream = jar.getInputStream(entry)) {
            if (input != null) {
                if (!Arrays.equals(input,stream.readNBytes(input.length)) || stream.read()!=-1)
                    throw new SecurityException("Modified signed entry " + path);
            } else {
                if (entry.getSize() < 0 || entry.getSize() > 512L<<20) throw new IOException("Unbounded entry " + path);
                stream.transferTo(OutputStream.nullOutputStream());
            }
            CodeSigner[] result = entry.getCodeSigners();
            if (result != null) signers.put(path,result.clone());
            status.put(path,result == null ? Status.NONE : Status.VERIFIED);
            return result == null ? null : result.clone();
        } catch (IOException e) { throw new UncheckedIOException(e); }
        catch (SecurityException e) {
            status.put(path,Status.INVALID);
            throw e;
        }
    }

    @Override public Attributes getTrustedManifestEntries(String name) {
        String path = key(name);
        Attributes attributes = manifest.getAttributes(path);
        if (attributes == null) return null;
        if (signatures) {
            if (getFileStatus(path) == Status.UNVERIFIED) verifyAndGetSigners(path,null);
            CodeSigner[] signed = signers.get(path), expected = getManifestSigners();
            if (getFileStatus(path)!=Status.VERIFIED || expected==null || !Arrays.equals(signed,expected)) return null;
        }
        return new Attributes(attributes);
    }
    @Override public void close() throws IOException {
        try { resources.close(); } finally { jar.close(); }
    }
}
