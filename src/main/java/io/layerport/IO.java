package io.layerport;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Bounded reads, hash checks and same-directory replacement for cache and report files. */
final class IO {
    static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final int CLASS_LIMIT = 12 << 20;
    static final int META_LIMIT = 4 << 20;
    static final int NESTED_LIMIT = 128 << 20;

    static byte[] read(InputStream raw, long max) throws IOException {
        if (raw == null) throw new FileNotFoundException("Missing input stream");
        try (InputStream in = raw; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            transfer(in, out, max);
            return out.toByteArray();
        }
    }

    // Most class entries are much smaller than the general transfer buffer. Allocate once
    // from a bounded size, and still check EOF at both ends of a declared ZIP length.
    static byte[] sized(InputStream raw, long size, int max) throws IOException {
        if (size == -1) return read(raw,max);
        try (InputStream input=raw) {
            if (size < 0 || size > max) throw new IOException("Invalid input length " + size + ", limit " + max);
            byte[] result=new byte[(int)size];
            int offset=0;
            while (offset<result.length) {
                int n=input.read(result,offset,result.length-offset);
                if (n<0) throw new EOFException("Expected " + size + " bytes, got " + offset);
                if (n==0) throw new IOException("Input stream made no progress at " + offset);
                offset+=n;
            }
            if (input.read()!=-1) throw new IOException("More bytes than the declared length " + size);
            return result;
        }
    }

    static void transfer(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buf = new byte[65536];
        long count = 0;
        for (int n; (n = in.read(buf)) >= 0;) {
            if ((count += n) > max) throw new IOException("Input larger than " + max + " bytes");
            out.write(buf, 0, n);
        }
    }

    static byte[] entry(ZipFile jar, String name, int max) throws IOException {
        ZipEntry ent = jar.getEntry(name);
        if (ent == null) throw new FileNotFoundException(jar.getName() + "!" + name);
        if (ent.getSize() > max) throw new IOException("Oversized " + name);
        return sized(jar.getInputStream(ent),ent.getSize(),max);
    }

    static String utf8(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        return s.startsWith("\ufeff") ? s.substring(1) : s;
    }

    static String text(ZipFile z, String name) throws IOException { return utf8(entry(z, name, META_LIMIT)); }

    static JsonObject object(ZipFile z, String name) throws IOException {
        return JsonParser.parseString(text(z, name)).getAsJsonObject();
    }

    static String resource(String name) throws IOException {
        return utf8(read(IO.class.getResourceAsStream("/" + name), META_LIMIT)).trim();
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static String hex(byte[] data) {
        char[] chars = new char[data.length * 2];
        String digits = "0123456789abcdef";
        for (int i = 0; i < data.length; i++) {
            chars[i * 2] = digits.charAt((data[i] >> 4) & 15);
            chars[i * 2 + 1] = digits.charAt(data[i] & 15);
        }
        return new String(chars);
    }

    static String hash(Path path) throws IOException {
        MessageDigest md = sha256();
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) >= 0;) md.update(buf, 0, n);
        }
        return hex(md.digest());
    }

    static String hash(byte[] bytes) { return hex(sha256().digest(bytes)); }
    static String hash(String text) { return hash(text.getBytes(StandardCharsets.UTF_8)); }

    static Path safe(Path root, String rel) throws IOException {
        if (rel.isEmpty() || rel.startsWith("/") || rel.indexOf('\\') >= 0 || rel.indexOf(':') >= 0 ||
            Arrays.asList(rel.split("/")).contains("..") || rel.indexOf('\0') >= 0)
            throw new IOException("Unsafe archive path " + rel);
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root.normalize())) throw new IOException("Outside cache " + rel);
        return p;
    }

    static void move(Path tmp, Path out) throws IOException {
        try {
            Files.move(tmp, out, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void write(Path path, byte[] bytes) throws IOException {
        Path dir = Files.createDirectories(path.toAbsolutePath().getParent());
        Path tmp = Files.createTempFile(dir, "lp-", ".tmp");
        try {
            Files.write(tmp, bytes);
            move(tmp, path);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    static void write(Path path, String content) throws IOException {
        write(path, content.getBytes(StandardCharsets.UTF_8));
    }

    static boolean valid(Path path, String expected) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && hash(path).equalsIgnoreCase(expected);
    }

    static Path store(Path to, String hash, InputStream in, long max) throws IOException {
        try (InputStream source = in) {
            Path tmp = Files.createTempFile(Files.createDirectories(to.toAbsolutePath().getParent()), "lp-", ".part");
            try {
                try (OutputStream out = Files.newOutputStream(tmp)) { transfer(source, out, max); }
                if (!valid(tmp, hash)) throw new IOException("SHA-256 mismatch " + to.getFileName());
                move(tmp, to);
                return to;
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    static Path download(Path to, String expected, String url, long size) throws IOException {
        if (valid(to, expected)) return to;
        if (Boolean.getBoolean("layerport.offline"))
            throw new IOException("Offline cache miss or hash mismatch " + to + " (" + url + ")");
        URL source = new URL(url);
        if (!"https".equals(source.getProtocol())) throw new IOException("HTTPS required");
        Main.log("download %s", source);
        IOException error = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection conn = (HttpURLConnection) source.openConnection();
            conn.setRequestProperty("User-Agent", "LayerPort/0.1 (Minecraft launcher)");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            try {
                if (conn.getResponseCode() != 200) throw new IOException("HTTP " + conn.getResponseCode() + " " + source);
                return store(to, expected, conn.getInputStream(), size);
            } catch (IOException e) {
                error = e;
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Could not cache " + url, error);
    }
}
