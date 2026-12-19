package io.layerport.setup;

import com.google.gson.Gson;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Reads the same UTF-8 plan as the native installer. All large files stay upstream. */
final class Plan {
    static final String READY="Gearwork.json", MARKER=".gearwork-install";
    String id, pack, version, loader, clientJar;
    int client, server;
    Entry[] files;
    transient long total;
    transient final Map<String,Entry> entries=new LinkedHashMap<>();
    static final class Entry {
        String path, kind, sha, source, url, archive, entry, data;
        long size;
        boolean valid(Path p) throws IOException {
            if (!Files.isRegularFile(p,NOFOLLOW_LINKS) || Files.size(p)!=size) return false;
            try (InputStream in=Files.newInputStream(p,NOFOLLOW_LINKS)) { return sha.equals(digest(in)); }
        }
        boolean mutable() { return "initial".equals(kind); }
    }

    boolean expedition() { return pack.startsWith("expedition-"); }
    String game() { return id.substring(0,id.indexOf('-')); }
    String title() { return expedition()?"八代远行":"八代工坊 "+client; }
    String folder() { return expedition()?"Expedition-"+game():"Gearwork"+(client==30?"":client); }
    String summary() {
        return pack+" "+id+" "+PlanIdentity.SHA256+" client="+client+" server="+server+
            " files="+files.length+" bytes="+total;
    }
    static InputStream resource(String name) throws IOException {
        InputStream input=Plan.class.getResourceAsStream("/setup/"+name);
        if (input==null) throw new FileNotFoundException(name);
        return input;
    }
    static MessageDigest hash() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static String hex(byte[] data) {
        char[] chars="0123456789abcdef".toCharArray(), result=new char[data.length*2];
        for (int i=0;i<data.length;i++) {
            result[i*2]=chars[(data[i]&255)>>>4];
            result[i*2+1]=chars[data[i]&15];
        }
        return new String(result);
    }
    static String digest(InputStream in) throws IOException {
        MessageDigest sha=hash();
        byte[] buffer=new byte[65536];
        int n;
        while ((n=in.read(buffer))!=-1) sha.update(buffer,0,n);
        return hex(sha.digest());
    }

    static Plan read() throws IOException {
        try (InputStream in=resource("catalog.json")) {
            if (!PlanIdentity.SHA256.equals(digest(in))) throw new IOException("清单损坏，请重新取得安装器");
        }
        Plan p;
        try (Reader r=new InputStreamReader(resource("catalog.json"),StandardCharsets.UTF_8)) {
            p=new Gson().fromJson(r,Plan.class);
        }
        if (p.files==null || p.files.length<1 || p.files.length>25000 ||
            !p.id.matches("[0-9.]+-LayerPort-[a-zA-Z0-9.-]+") ||
            !(p.pack.matches("gearwork-[0-9]+") || p.pack.matches("expedition-[0-9a-z-]+")))
            throw new IOException("安装器标识无效");
        Set<String> folded=new HashSet<>();
        for (Entry e:p.files) {
            relative(e.path);
            if (!folded.add(e.path.toLowerCase(Locale.ROOT)) || e.size<0 || !e.sha.matches("[0-9a-f]{64}"))
                throw new IOException("清单条目无效 "+e.path);
            if (e.path.equals(MARKER) || e.path.equals("server/eula.txt") ||
                e.path.startsWith("server/world/") || e.path.contains("/saves/"))
                throw new IOException("清单包含私人数据目录");
            switch (e.kind) {
                case "copy": case "profile": relative(e.source); break;
                case "download":
                    relative(e.source);
                    URI uri=URI.create(e.url);
                    if (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)
                        throw new IOException("不支持的下载地址 "+e.path);
                    break;
                case "member": relative(e.entry); relative(e.archive); break;
                case "fixed": case "initial": case "embedded": break;
                default: throw new IOException("未知文件类别 "+e.kind);
            }
            p.total=Math.addExact(p.total,e.size);
            p.entries.put(e.path,e);
        }
        if (!p.entries.containsKey(p.clientJar) || !"fixed".equals(p.entries.get(READY).kind) ||
            !"embedded".equals(p.entries.get(p.loader).kind)) throw new IOException("安装目录信息不完整");
        try (InputStream in=resource("loader.jar")) {
            if (!p.entries.get(p.loader).sha.equals(digest(in))) throw new IOException("加载器损坏");
        }
        return p;
    }

    static void relative(String path) throws IOException {
        if (path==null || path.isEmpty() || path.startsWith("/") || path.indexOf('\\')>=0 ||
            path.indexOf(':')>=0 || path.indexOf('\0')>=0)
            throw new IOException("非法相对路径 "+path);
        for (String part:path.split("/",-1)) {
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") ||
                part.equals(".") || part.equals("..")) throw new IOException("非法相对路径 "+path);
        }
    }
    static boolean exists(Path p) throws IOException {
        try {
            BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if (a.isSymbolicLink() || a.isOther()) throw new IOException("请勿使用链接或特殊文件 "+p);
            return true;
        } catch (NoSuchFileException absent) { return false; }
    }
    static Path absolute(Path path) throws IOException {
        if (path.toString().trim().isEmpty()) throw new IOException("请选择一个新目录");
        Path root=path.toAbsolutePath().normalize();
        if (root.getParent()==null || root.toString().contains(";") || root.toString().contains("\n") ||
            root.toString().contains("\r") || root.toString().contains("\"") ||
            (File.separatorChar=='\\' && root.toString().startsWith("\\\\")))
            throw new IOException("请选择本机磁盘上的独立子目录，路径中不能包含分号");
        for (Path p=root;p!=null;p=p.getParent()) exists(p);
        return root;
    }

    /** Validate all existing ancestors, including junctions. Never recurse into personal files. */
    static void inspect(Path root,Collection<String> paths) throws IOException {
        Set<Path> seen=new HashSet<>();
        for (String name:paths) {
            Path child=root.resolve(name).normalize();
            if (!child.startsWith(root) || child.equals(root)) throw new IOException("文件位于目录之外 "+name);
            for (Path p=child; !root.equals(p) && seen.add(p); p=p.getParent()) exists(p);
        }
    }
}
