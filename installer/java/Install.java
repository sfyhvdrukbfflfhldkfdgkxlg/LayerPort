package io.layerport.setup;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;
import static io.layerport.setup.Plan.*;

/** No native setup binary, runtime dependency, shell command or launcher account is needed. */
final class Install {
    interface Progress { void show(int percent,String label); }
    private final Plan plan;
    private final Path root, seed;
    private final boolean offline, instance;
    private final Progress progress;
    private long done,total,stamp;
    private volatile boolean failed;
    private final ThreadLocal<byte[]> buffer=ThreadLocal.withInitial(()->new byte[65536]);

    Install(Plan plan,Path dest,Path source,boolean offline,Progress notify) throws IOException {
        this.plan=plan;
        this.root=absolute(dest);
        this.seed=source==null?null:absolute(source);
        this.offline=offline;
        this.progress=notify;
        if (seed!=null && (!Files.isDirectory(seed,NOFOLLOW_LINKS) || root.startsWith(seed) || seed.startsWith(root)))
            throw new IOException("请使用两个独立的来源和目标目录");
        instance=seed!=null && exists(seed.resolve(READY));
    }

    private synchronized void report(long n,String label,boolean force) {
        done+=n;
        long now=System.nanoTime();
        if (force || now-stamp>180000000L) {
            stamp=now;
            progress.show((int)Math.min(99,100L*done/total),label);
        }
    }
    private void checkPaths() throws IOException {
        inspect(root,plan.entries.keySet());
        inspect(root,Arrays.asList(MARKER,".parts"));
        if (seed!=null) {
            List<String> paths=new ArrayList<>();
            for (Entry e:plan.files)
                if (e.kind.equals("download") || e.kind.equals("profile")) paths.add(instance?e.path:e.source);
            inspect(seed,paths);
        }
    }
    private void checkMarker() throws IOException {
        Path p=root.resolve(MARKER);
        if (!exists(p) || Files.size(p)!=64 ||
            !PlanIdentity.SHA256.equals(new String(Files.readAllBytes(p),StandardCharsets.US_ASCII)))
            throw new IOException("此目录的安装清单与当前安装器不匹配");
    }
    private void save(Entry e,InputStream input) throws IOException {
        Path dest=root.resolve(e.path);
        Files.createDirectories(dest.getParent());
        Path tmp=Files.createTempFile(root.resolve(".parts"),"part-",".tmp");
        try {
            MessageDigest hash=hash();
            long size=0;
            byte[] buf=buffer.get();
            try (OutputStream out=Files.newOutputStream(tmp,WRITE,NOFOLLOW_LINKS)) {
                for (int n;(n=input.read(buf))!=-1;) {
                    if (Thread.currentThread().isInterrupted() || failed) throw new InterruptedIOException("安装中止");
                    size+=n;
                    if (size>e.size) throw new IOException("响应超过清单大小 "+e.path);
                    hash.update(buf,0,n);
                    out.write(buf,0,n);
                }
            }
            if (size!=e.size || !hex(hash.digest()).equals(e.sha)) throw new IOException("长度或 SHA-256 不符 "+e.path);
            Files.move(tmp,dest);
        } finally { Files.deleteIfExists(tmp); }
    }

    private boolean imported(Entry e) throws IOException {
        if (seed==null) return false;
        Path p=seed.resolve(instance?e.path:e.source);
        if (!exists(p)) return false;
        try (InputStream in=Files.newInputStream(p,NOFOLLOW_LINKS)) { save(e,in); }
        return true;
    }

    private void download(Entry e) throws IOException,InterruptedException {
        if (offline) throw new IOException("离线来源缺少 "+e.source);
        for (int attempt=0;;attempt++) {
            try {
                URL url=new URL(e.url);
                for (int redirect=0;redirect<=6;redirect++) {
                    if (!"https".equals(url.getProtocol()) || url.getUserInfo()!=null || url.getHost().isEmpty())
                        throw new IOException("必须使用 HTTPS "+e.path);
                    HttpURLConnection c=(HttpURLConnection)url.openConnection();
                    c.setRequestProperty("User-Agent","LayerPort/0.1 (Java pack installer)");
                    c.setRequestProperty("Accept-Encoding","identity");
                    c.setUseCaches(false);
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(25000);
                    c.setReadTimeout(90000);
                    int status=c.getResponseCode();
                    if (status==301 || status==302 || status==303 || status==307 || status==308) {
                        String next=c.getHeaderField("Location");
                        c.disconnect();
                        if (next==null) throw new IOException("下载重定向缺少地址");
                        url=new URL(url,next);
                        continue;
                    }
                    if (status!=200) {
                        c.disconnect();
                        throw new IOException("HTTP "+status+" "+url.getHost());
                    }
                    try (InputStream in=c.getInputStream()) { save(e,in); }
                    return;
                }
                throw new IOException("下载重定向次数过多");
            } catch (IOException err) {
                if (failed || attempt>=3 || err instanceof InterruptedIOException && !(err instanceof SocketTimeoutException))
                    throw new IOException("下载失败 "+e.path+"  "+err.getMessage(),err);
                Thread.sleep(1000L<<attempt);
            }
        }
    }

    private boolean existing(Entry e) throws IOException {
        Path p=root.resolve(e.path);
        if (!exists(p)) return false;
        if (!Files.isRegularFile(p,NOFOLLOW_LINKS) || (!e.mutable() && !e.valid(p)))
            throw new IOException("已有不同的文件，已保留原文件 "+e.path);
        return true;
    }
    private void put(Entry e) throws Exception {
        if (!existing(e)) {
            switch(e.kind) {
                case "fixed": case "initial":
                    save(e,new ByteArrayInputStream(Base64.getDecoder().decode(e.data))); break;
                case "download":
                    if (!imported(e)) download(e); break;
                case "profile":
                    if (!imported(e) && offline) throw new IOException("离线来源缺少游戏 API 文件 "+e.source);
                    break; // Newly generated API files are checked after prepare-api.
                case "embedded":
                    try (InputStream in=resource("loader.jar")) { save(e,in); } break;
                case "copy":
                    try (InputStream in=Files.newInputStream(root.resolve(e.source),NOFOLLOW_LINKS)) { save(e,in); } break;
                default: throw new IOException("未知安装步骤 "+e.kind);
            }
        }
        report(e.size,e.path.contains("/assets/objects/")?"安装声音、语言和其他资源":"安装  "+fileName(e),false);
    }
    private static String fileName(Entry e) { return e.path.substring(e.path.lastIndexOf('/')+1); }

    private void expand() throws IOException {
        Map<String,List<Entry>> groups=new LinkedHashMap<>();
        for (Entry e:plan.files) if ("member".equals(e.kind))
            groups.computeIfAbsent(e.archive,k->new ArrayList<>()).add(e);
        for (Map.Entry<String,List<Entry>> group:groups.entrySet()) {
            try (ZipFile zip=new ZipFile(root.resolve(group.getKey()).toFile())) {
                for (Entry e:group.getValue()) {
                    if (!existing(e)) {
                        ZipEntry item=zip.getEntry(e.entry);
                        if (item==null || item.isDirectory() || item.getSize()!=e.size) throw new IOException(e.path);
                        try (InputStream in=zip.getInputStream(item)) { save(e,in); }
                    }
                    report(e.size,"展开 Java 运行时  "+fileName(e),false);
                }
            }
        }
    }

    private void prepare(boolean client) throws Exception {
        String vm=plan.expedition()?"25":"21";
        List<String> args=new ArrayList<>(Arrays.asList(root.resolve("runtime/"+vm+"/bin/java.exe").toString(),
                "-Xmx768m","-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
                "-Dlayerport.cache=cache","-Dlayerport.java25=runtime/25","-jar",plan.loader));
        if (plan.expedition()) {
            args.addAll(Arrays.asList("check","--target",plan.game(),"--offline","--dir","server"));
            report(0,"验证离线依赖和模组链接",true);
        } else {
            args.addAll(Arrays.asList("prepare-api","--target",plan.game()));
            if (client) args.addAll(Arrays.asList("--side","client","--classpath",plan.clientJar));
            if (offline) args.add("--offline");
            report(0,"正在本机准备"+(client?"客户端":"服务端")+"游戏 API",true);
        }
        ProcessBuilder pb=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true);
        for (String key:Arrays.asList("CLASSPATH","JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS"))
            pb.environment().remove(key);
        Process child=pb.start();
        StringBuilder tail=new StringBuilder(),causes=new StringBuilder();
        try {
            child.getOutputStream().close();
            try (BufferedReader r=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8))) {
                for (String line;(line=r.readLine())!=null;) {
                    if (line.startsWith("[LayerPort] API ")) report(0,line,false);
                    if (causes.length()<3000 && (line.contains("]   ! ") || line.startsWith("Caused by:")))
                        causes.append(line).append('\n');
                    tail.append(line).append('\n');
                    if (tail.length()>6000) tail.delete(0,tail.length()-6000);
                }
            }
            int exit=child.waitFor();
            if (exit!=0) throw new IOException("游戏环境准备失败，退出码 "+exit+"\n"+causes+tail);
        } finally { if (child.isAlive()) child.destroy(); }
    }

    private void checkMods() throws IOException {
        // Maven coordinates such as cpw.mods:modlauncher also contain /mods/.
        // Those generated API files need not exist before prepare-api.
        List<Path> folders=Arrays.asList(root.resolve("server/mods"),
                root.resolve(".minecraft/versions/"+plan.id+"/mods"));
        for (Path dir:folders) {
            if (!Files.isDirectory(dir,NOFOLLOW_LINKS)) throw new IOException("模组目录缺失");
            try (DirectoryStream<Path> paths=Files.newDirectoryStream(dir)) {
                for (Path p:paths) {
                    if (p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") &&
                        !plan.entries.containsKey(root.relativize(p).toString().replace(File.separatorChar,'/')))
                        throw new IOException("发现清单之外的模组 "+p.getFileName());
                }
            }
        }
    }

    private void phase(int stage,boolean installing) throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(stage==2?3:5);
        CompletionService<Boolean> jobs=new ExecutorCompletionService<>(pool);
        int submitted=0;
        try {
            for (Entry e:plan.files) {
                if (installing && e.path.equals(READY)) continue;
                if (stage==0 && (e.kind.equals("copy") || e.kind.equals("member")) ||
                    stage==1 && !e.kind.equals("copy") || stage==2 && e.mutable()) continue;
                jobs.submit(()->{
                    if (stage==2) {
                        if (!e.valid(root.resolve(e.path))) throw new IOException("文件缺失或内容不同  "+e.path);
                        report(e.size,"校验  "+fileName(e),false);
                    } else put(e);
                    return true;
                });
                submitted++;
            }
            for (int i=0;i<submitted;i++) jobs.take().get();
        } catch (ExecutionException problem) {
            failed=true;
            Throwable e=problem.getCause();
            if (e instanceof Exception) throw (Exception)e;
            throw new IOException(e);
        } finally {
            pool.shutdownNow();
            if (!pool.awaitTermination(125,TimeUnit.SECONDS)) throw new IOException("等待文件线程退出超时");
        }
    }

    private static void noLinks(Path root) throws IOException {
        Files.walkFileTree(root,new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path p,BasicFileAttributes attr) throws IOException {
                exists(p); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes attr) throws IOException {
                exists(p); return FileVisitResult.CONTINUE;
            }
        });
    }
    void run(boolean verify) throws Exception {
        total=plan.total*(verify?1:2);
        if (verify) {
            checkPaths();
            checkMarker();
            report(0,"正在校验 SHA-256",true);
            phase(2,false);
            checkMods();
        } else {
            if (!System.getProperty("os.name","").startsWith("Windows") ||
                    !System.getProperty("os.arch","").matches("amd64|x86_64"))
                throw new IOException("完整整合包使用 Windows x64 运行时，请用 64 位 Windows Java 运行安装器");
            Files.createDirectories(root);
            checkPaths();
            Path marker=root.resolve(MARKER);
            boolean resume=exists(marker);
            if (resume) {
                checkMarker();
                if (exists(root.resolve(READY))) throw new IOException("此目录已有完整实例，请选择校验或使用空目录");
                noLinks(root);
            } else {
                try (DirectoryStream<Path> list=Files.newDirectoryStream(root)) {
                    if (list.iterator().hasNext()) throw new IOException("安装目录非空，请选择空目录");
                }
            }
            try (FileChannel file=resume?FileChannel.open(marker,READ,WRITE,NOFOLLOW_LINKS):
                       FileChannel.open(marker,CREATE_NEW,READ,WRITE,NOFOLLOW_LINKS);
                 FileLock lock=file.tryLock()) {
                if (lock==null) throw new IOException("另一个安装器正在使用此目录");
                if (exists(root.resolve(READY))) throw new IOException("此目录已有完整实例");
                if (!resume) {
                    ByteBuffer b=ByteBuffer.wrap(PlanIdentity.SHA256.getBytes(StandardCharsets.US_ASCII));
                    while (b.hasRemaining()) file.write(b);
                    file.force(true);
                }
                Files.createDirectories(root.resolve(".parts"));
                report(0,resume?"验证进度并继续安装":"准备安装 "+plan.title(),true);
                phase(0,true);
                phase(1,true);
                expand();
                checkMods();
                prepare(false);
                if (!plan.expedition()) prepare(true);
                report(0,"复核文件 SHA-256",true);
                phase(2,true);
                checkMods();
                put(plan.entries.get(READY));
            }
        }
        progress.show(100,(verify?"校验通过":"安装完成")+"  客户端 "+plan.client+" 个模组  ·  服务端 "+plan.server+" 个模组");
    }
}
