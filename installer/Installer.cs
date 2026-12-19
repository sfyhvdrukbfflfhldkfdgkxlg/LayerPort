using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace Gearwork {
    internal sealed class Installer {
        readonly Plan plan;
        readonly string root, seed;
        readonly bool offline, instanceSource;
        readonly Action<int,string> progress;
        long work, total;
        long lastUpdate;
        readonly Stopwatch timer = Stopwatch.StartNew();
        readonly object reportLock = new object();
        readonly ParallelOptions parallel = new ParallelOptions {MaxDegreeOfParallelism = 5};

        internal Installer(Plan plan, string dir, string seed, bool offline, Action<int,string> progress) {
            this.plan = plan;
            this.root = Plan.Root(dir);
            this.seed = seed==null ? null : Path.GetFullPath(seed);
            this.offline = offline;
            this.progress = progress;
            this.instanceSource = seed!=null && File.Exists(Plan.Below(this.seed,Plan.Ready));
        }
        string Dest(string relative) { return Plan.Below(root,relative); }
        void Report(long amount, string label, bool force=false) {
            long done=Interlocked.Add(ref work,amount);
            lock (reportLock) {
                if (!force && timer.ElapsedMilliseconds-lastUpdate<175) return;
                lastUpdate=timer.ElapsedMilliseconds;
                int percent=(int)Math.Min(99,100*done/total);
                progress(percent, label);
            }
        }
        // Every target is inside a fresh instance. On retry the on-disk manifest
        // fingerprint must still match. No replacing modified files or following links.
        void CheckPaths() {
            var parents = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var e in plan.files) {
                var file=Dest(e.path);
                Plan.Plain(file);
                for (string dir=Path.GetDirectoryName(file); dir!=root && parents.Add(dir);
                     dir=Path.GetDirectoryName(dir)) Plan.Plain(dir);
            }
            Plan.Plain(Dest(Plan.Marker));
            Plan.Plain(Dest(Plan.Ready));
            Plan.Plain(Dest(".parts"));
        }
        static void ValidateTree(string dir) {
            foreach (var file in Directory.EnumerateFileSystemEntries(dir)) {
                Plan.Plain(file);
                if (Directory.Exists(file)) ValidateTree(file);
            }
        }
        FileStream Begin() {
            if (seed!=null && !Directory.Exists(seed)) throw new DirectoryNotFoundException(seed);
            if ((seed!=null && String.Equals(seed.TrimEnd('\\'),root,StringComparison.OrdinalIgnoreCase))
                 || root.IndexOfAny(new char[]{'\r','\n','"'})!=-1)
                throw new IOException("请为新实例选择独立目录");
            Directory.CreateDirectory(root);
            string marker=Dest(Plan.Marker);
            Plan.Plain(marker);
            bool restart=File.Exists(marker);
            if (restart) {
                if (File.Exists(Dest(Plan.Ready)))
                    throw new IOException("此处已有安装完成的实例，请使用校验功能，或另选空目录");
                if (File.ReadAllText(marker)!=plan.Digest)
                    throw new IOException("安装版本不同，请另选空目录");
                ValidateTree(root);
            } else if (Directory.EnumerateFileSystemEntries(root).Any()) {
                throw new IOException("安装目录非空。请选择新目录，已有文件不会被覆盖");
            }
            CheckPaths();
            var handle=new FileStream(marker,restart?FileMode.Open:FileMode.CreateNew,
                                        FileAccess.ReadWrite,FileShare.None);
            try {
                if (!restart) {
                    var bytes=Encoding.ASCII.GetBytes(plan.Digest);
                    handle.Write(bytes,0,bytes.Length);
                    handle.Flush(true);
                }
                Directory.CreateDirectory(Dest(".parts"));
                return handle;
            } catch { handle.Dispose(); throw; }
        }
        static void Transfer(Stream from, Stream to, long expected) {
            byte[] buf = new byte[65536];
            int count;
            long actual=0;
            while ((count=from.Read(buf,0,buf.Length))>0) {
                actual+=count;
                if (actual>expected) throw new InvalidDataException("源文件超出清单长度");
                to.Write(buf,0,count);
            }
            if (actual!=expected) throw new EndOfStreamException("传输不完整");
        }
        void Save(Entry e, Stream input) {
            string target=Dest(e.path);
            Directory.CreateDirectory(Path.GetDirectoryName(target));
            string temp=Dest(".parts/"+Guid.NewGuid().ToString("N"));
            try {
                using (var output = new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None))
                    Transfer(input,output,e.size);
                if (!e.Valid(temp)) throw new InvalidDataException("文件摘要不符 " + e.path);
                File.Move(temp,target);
            } finally { if (File.Exists(temp)) File.Delete(temp); }
        }
        bool Existing(Entry e) {
            string path=Dest(e.path);
            if (!File.Exists(path)) return false;
            if (e.kind!="initial" && !e.Valid(path))
                throw new InvalidDataException("已存在不同文件，未覆盖 " + e.path);
            return true;
        }
        void Download(Entry e) {
            if (offline) throw new FileNotFoundException("离线来源缺少文件 " + e.source);
            if (!e.url.StartsWith("https://",StringComparison.Ordinal)) throw new InvalidDataException(e.path);
            for (int attempt=0;;attempt++) {
                try {
                    var request=(HttpWebRequest)WebRequest.Create(e.url);
                    request.UserAgent="LayerPort-Gearwork/0.1 (Windows; pack installer)";
                    request.Timeout=90000;
                    request.ReadWriteTimeout=90000;
                    request.AllowAutoRedirect=true;
                    using (var response=(HttpWebResponse)request.GetResponse()) {
                        if (response.ResponseUri.Scheme!="https" || response.StatusCode!=HttpStatusCode.OK ||
                            (response.ContentLength>=0 && response.ContentLength!=e.size))
                            throw new InvalidDataException("服务器返回不符 " + e.url);
                        using (Stream stream=response.GetResponseStream()) Save(e,stream);
                    }
                    return;
                } catch (Exception ex) {
                    if (attempt>=3 || !(ex is WebException || ex is IOException || ex is InvalidDataException))
                        throw new IOException("获取失败 " + e.url+"  "+ex.Message,ex);
                    Thread.Sleep(1000<<attempt);
                }
            }
        }
        bool Import(Entry e) {
            if (seed==null) return false;
            string source=Plan.Below(seed,instanceSource?e.path:e.source);
            if (!File.Exists(source)) return false;
            using (var stream=File.OpenRead(source)) Save(e,stream);
            return true;
        }
        void Put(Entry e) {
            if (!Existing(e)) {
                switch (e.kind) {
                    case "fixed": case "initial":
                        using (var data=new MemoryStream(Convert.FromBase64String(e.data))) Save(e,data);
                        break;
                    case "embedded":
                        using (var data=Plan.Resource("loader")) Save(e,data);
                        break;
                    case "download":
                        if (!Import(e)) Download(e);
                        break;
                    case "copy":
                        using (var data=File.OpenRead(Dest(e.source))) Save(e,data);
                        break;
                    case "profile":
                        if (!Import(e) && offline)
                            throw new FileNotFoundException("离线来源缺少游戏 API 文件 " + e.source);
                        break;
                    default: throw new InvalidDataException(e.kind);
                }
            }
            string label=e.kind=="profile" ? "准备游戏 API 组件" :
                e.path.StartsWith(".minecraft/assets/objects/") ? "安装声音、语言和其他游戏资源" :
                "安装  "+Path.GetFileName(e.path);
            Report(e.size,label);
        }
        void Unpack() {
            foreach (var group in plan.files.Where(e=>e.kind=="member").GroupBy(e=>e.archive)) {
                using (var zip=ZipFile.OpenRead(Dest(group.Key))) {
                    foreach (var e in group) {
                        if (!Existing(e)) {
                            var item=zip.GetEntry(e.entry);
                            if (item==null || item.Length!=e.size) throw new InvalidDataException(e.path);
                            using (var data=item.Open()) Save(e,data);
                        }
                        Report(e.size,"展开  "+Path.GetFileName(e.path));
                    }
                }
            }
        }

        // All Java arguments are catalog constants and relative to the instance.
        // Never invoke a shell or put the user's destination path on a command line.
        void Prepare(bool client) {
            string profile=client?"客户端":"服务端";
            string arguments="-Xmx768m -Dfile.encoding=UTF-8 -Dlayerport.cache=cache "+
                "-Dlayerport.java25=runtime/25 -jar "+plan.loader+" prepare-api --target 1.21.1"+
                (client?" --side client --classpath "+plan.clientJar:"")+(offline?" --offline":"");
            if (plan.Expedition) {
                if (client) throw new InvalidOperationException("探索包不使用 API121");
                arguments="-Xmx672m -Dfile.encoding=UTF-8 -Dlayerport.cache=cache -jar "+plan.loader+
                    " check --target "+plan.Game+" --offline --dir server";
            }
            arguments="-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 "+arguments;
            var config=new ProcessStartInfo(Dest(plan.Expedition?"runtime/25/bin/java.exe":"runtime/21/bin/java.exe"),arguments) {
                WorkingDirectory=root, UseShellExecute=false, CreateNoWindow=true,
                RedirectStandardOutput=true,RedirectStandardError=true,
                StandardOutputEncoding=Encoding.UTF8,StandardErrorEncoding=Encoding.UTF8
            };
            Report(0,plan.Expedition?"离线验证服务端依赖与模组链接":"生成并验证"+profile+" API，首次联网需要几分钟",true);
            var errors=new StringBuilder();
            var causes=new StringBuilder();
            using (var p=new Process {StartInfo=config}) {
                p.OutputDataReceived+=(s,args)=>{
                    if (!String.IsNullOrWhiteSpace(args.Data))
                        Report(0,profile+"  "+args.Data,true);
                };
                p.ErrorDataReceived+=(s,args)=>{
                    if (args.Data!=null) {
                        if (causes.Length<3000 && (args.Data.Contains("]   ! ") ||
                                args.Data.StartsWith("Caused by:",StringComparison.Ordinal)))
                            causes.AppendLine(args.Data);
                        errors.AppendLine(args.Data);
                        if (errors.Length>6000) errors.Remove(0,errors.Length-6000);
                    }
                    if (args.Data!=null && args.Data.StartsWith("[LayerPort] API ",StringComparison.Ordinal))
                        Report(0,profile+"  "+args.Data,true);
                };
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
                p.WaitForExit();
                if (p.ExitCode!=0)
                    throw new IOException(profile+" 准备失败，退出码 "+p.ExitCode+"\n"+causes+errors);
            }
        }
        void AssertMods() {
            var mods=plan.files.Where(e=>e.path.StartsWith("server/mods/",StringComparison.Ordinal) ||
                    e.path.StartsWith(".minecraft/versions/"+plan.id+"/mods/",StringComparison.Ordinal))
                    .Select(e=>Dest(e.path)).ToArray();
            foreach (var dir in mods.Select(Path.GetDirectoryName).Distinct()) {
                foreach (var file in Directory.EnumerateFiles(dir,"*.jar",SearchOption.TopDirectoryOnly))
                    if (!mods.Contains(file,StringComparer.OrdinalIgnoreCase))
                        throw new InvalidDataException("发现清单外的模组 "+Path.GetFileName(file));
            }
        }
        void Inspect(bool installing) {
            Report(0,"核对安装文件的 SHA-256",true);
            Parallel.ForEach(plan.files.Where(e=>e.kind!="initial" && !(installing && e.path==Plan.Ready)),
                parallel,e=>{
                    if (!e.Valid(Dest(e.path))) throw new InvalidDataException("文件缺失或内容不同  "+e.path);
                    Report(e.size,e.path.StartsWith(".minecraft/assets/objects/") ?
                           "校验游戏资源" : "校验  "+Path.GetFileName(e.path));
                });
            AssertMods();
        }
        internal void Run(bool verify) {
            total=plan.files.Sum(e=>e.size)*(verify?1:2);
            if (verify) {
                CheckPaths();
                if (!File.Exists(Dest(Plan.Marker)) || File.ReadAllText(Dest(Plan.Marker))!=plan.Digest)
                    throw new IOException("未找到匹配本安装器的实例");
                Inspect(false);
            } else {
                using (var handle=Begin()) {
                    Report(0,"准备安装  "+plan.client+" 个客户端模组",true);
                    var items=plan.files.Where(e=>e.kind!="member" && e.kind!="copy" && e.path!=Plan.Ready);
                    Parallel.ForEach(items,parallel,Put);
                    Parallel.ForEach(plan.files.Where(e=>e.kind=="copy"),parallel,Put);
                    Unpack();
                    AssertMods();
                    Prepare(false);
                    if (!plan.Expedition) Prepare(true);
                    Inspect(true);
                    Put(plan.files.Single(e=>e.path==Plan.Ready));
                }
            }
            progress(100,(verify?"校验通过":"安装完成")+"  "+plan.client+" 个客户端模组  ·  "+plan.server+" 个服务端模组");
        }
    }
}
