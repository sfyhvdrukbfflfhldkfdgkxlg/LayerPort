// Windows x64, .NET Framework 4.8. The only embedded executable is the project's loader.
using System;
using System.IO;
using System.Linq;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;

namespace Gearwork {
    internal sealed class Entry {
        public string path { get; set; }
        public string kind { get; set; }
        public long size { get; set; }
        public string sha { get; set; }
        public string source { get; set; }
        public string url { get; set; }
        public string archive { get; set; }
        public string entry { get; set; }
        public string data { get; set; }
        public bool Valid(string file) {
            var info = new FileInfo(file);
            return info.Exists && info.Length == size && Plan.HashFile(file) == sha;
        }
    }

    internal sealed class Plan {
        public string id { get; set; }
        public string pack { get; set; }
        public string version { get; set; }
        public string loader { get; set; }
        public string clientJar { get; set; }
        internal bool Expedition { get {return pack.StartsWith("expedition-",StringComparison.Ordinal);} }
        internal string Game { get {return id.Split('-')[0];} }
        internal string Folder { get {return Expedition?"Expedition-"+Game:"Gearwork"+client;} }
        internal string Title { get {return Expedition?"八代远行":"八代工坊 "+client;} }
        public int client { get; set; }
        public int server { get; set; }
        public Entry[] files { get; set; }
        internal string Digest;
        internal const string Marker = ".gearwork-install";
        internal const string Ready = "Gearwork.json";

        internal static Stream Resource(string key) {
            var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(key);
            if (stream == null) throw new InvalidDataException(key);
            return stream;
        }
        internal static string Hash(Stream stream) {
            using (var hash = SHA256.Create())
                return BitConverter.ToString(hash.ComputeHash(stream)).Replace("-", "").ToLowerInvariant();
        }
        internal static string HashFile(string file) {
            using (var stream = File.OpenRead(file)) return Hash(stream);
        }
        internal static Plan Read() {
            using (var packed = Resource("catalog"))
            using (var data = new GZipStream(packed, CompressionMode.Decompress))
            using (var memory = new MemoryStream()) {
                data.CopyTo(memory);
                var parser = new JavaScriptSerializer {MaxJsonLength = 16*1024*1024};
                var plan = parser.Deserialize<Plan>(Encoding.UTF8.GetString(memory.ToArray()));
                if (plan.Expedition && plan.Game!="26.4" && plan.Game!="26.1.2") throw new InvalidDataException("未知探索包版本");
                memory.Position = 0;
                plan.Digest = Hash(memory);
                if (plan.files.Select(e => e.path).Distinct(StringComparer.OrdinalIgnoreCase).Count()!=plan.files.Length)
                    throw new InvalidDataException("安装清单包含重复文件");
                return plan;
            }
        }
        internal static string Below(string root, string relative) {
            if (String.IsNullOrEmpty(relative) || relative.Contains(":") || Path.IsPathRooted(relative))
                throw new InvalidDataException("无效的相对路径 " + relative);
            string full = Path.GetFullPath(Path.Combine(root,relative.Replace('/','\\')));
            if (!full.StartsWith(root.TrimEnd('\\')+"\\", StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("路径超出实例目录 " + relative);
            return full;
        }
        internal static void Plain(string file) {
            if ((File.Exists(file) || Directory.Exists(file)) &&
                    (File.GetAttributes(file) & FileAttributes.ReparsePoint) != 0)
                throw new IOException("请使用无目录链接的独立安装位置 " + file);
        }
        internal static string Root(string directory) {
            if (String.IsNullOrWhiteSpace(directory)) throw new IOException("请选择一个空的安装目录");
            string full=Path.GetFullPath(directory).TrimEnd('\\');
            if (full.Length<4 || full[1]!=':' || full[2]!='\\' || full.Contains(";"))
                throw new IOException("请使用本机磁盘上的独立子目录，路径中不能包含分号");
            for (var dir=new DirectoryInfo(full); dir!=null; dir=dir.Parent) Plain(dir.FullName);
            return full;
        }
    }
}
