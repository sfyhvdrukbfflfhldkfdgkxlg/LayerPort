using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("LayerPort • 整合包安装器")]
[assembly: System.Reflection.AssemblyProduct("LayerPort")]
[assembly: System.Reflection.AssemblyVersion("0.1.0.2")]
[assembly: System.Runtime.Versioning.TargetFramework(".NETFramework,Version=v4.8")]
namespace Gearwork {
    internal static class Program {
        internal static string Describe(Exception e) {
            var group=e as AggregateException;
            if (group!=null) return String.Join("\n",group.Flatten().InnerExceptions.Select(Describe).Distinct().Take(5));
            return e.Message;
        }
        [STAThread]
        static int Main(string[] args) {
            AppContext.SetSwitch("Switch.System.IO.UseLegacyPathHandling",false);
            AppContext.SetSwitch("Switch.System.IO.BlockLongPaths",false);
            ServicePointManager.SecurityProtocol=SecurityProtocolType.Tls12;
            ServicePointManager.DefaultConnectionLimit=8;
            try {
                var plan=Plan.Read();
                if (args.Length==0) {
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    Application.Run(new Window(plan));
                    return 0;
                }
                if (args.Length==1 && args[0]=="--info") {
                    Console.WriteLine("{0} {1} {2} client={3} server={4} files={5} bytes={6}",
                        plan.pack,plan.id,plan.Digest,plan.client,plan.server,plan.files.Length,
                        plan.files.Sum(e=>e.size));
                    return 0;
                }
                string usage=plan.Folder+"-Setup.exe --install DIR [--source DIR] [--offline] | --verify DIR | --info";
                if (args.Length<2 || (args[0]!="--install" && args[0]!="--verify"))
                    throw new ArgumentException(usage);
                bool verify=args[0]=="--verify",offline=false;
                string seed=null;
                for (int i=2;i<args.Length;i++) {
                    if (verify) throw new ArgumentException(usage);
                    if (args[i]=="--source" && i+1<args.Length && seed==null) seed=args[++i];
                    else if (args[i]=="--offline" && !offline) offline=true;
                    else throw new ArgumentException(usage);
                }
                new Installer(plan,args[1],seed,offline,(pct,msg)=>Console.WriteLine("{0,3}%  {1}",pct,msg)).Run(verify);
                return 0;
            } catch (Exception ex) {
                if (args.Length==0) MessageBox.Show(Describe(ex),"LayerPort",MessageBoxButtons.OK,MessageBoxIcon.Error);
                else Console.Error.WriteLine(Describe(ex));
                return 1;
            }
        }
    }

    internal sealed class Window : Form {
        readonly Plan plan;
        readonly TextBox path = new TextBox();
        readonly CheckBox reuse = new CheckBox();
        readonly string source;
        readonly Button browse = new Button(), install = new Button(), verify = new Button();
        readonly Label status;
        readonly ProgressBar bar = new ProgressBar();
        readonly Color ink=Color.FromArgb(22,42,45), teal=Color.FromArgb(12,101,93);
        bool busy,completed;

        Label Caption(Control parent,string label,int x,int y,int w,int h,float size,Color color,bool bold=false) {
            var view=new Label {Text=label,Bounds=new Rectangle(x,y,w,h),ForeColor=color,AutoEllipsis=true,
                UseMnemonic=false,BackColor=Color.Transparent,Font=new Font("Microsoft YaHei UI",size,bold?FontStyle.Bold:FontStyle.Regular)};
            parent.Controls.Add(view);
            return view;
        }
        void ActionButton(Button button,string title,Rectangle bounds,bool primary) {
            button.Text=title;
            button.Bounds=bounds;
            button.FlatStyle=FlatStyle.Flat;
            button.ForeColor=primary?Color.White:ink;
            button.BackColor=primary?teal:Color.White;
            button.FlatAppearance.BorderColor=primary?teal:Color.FromArgb(192,202,203);
            button.Cursor=Cursors.Hand;
            Controls.Add(button);
        }
        internal Window(Plan plan) {
            this.plan=plan;
            Text=plan.Title+"  •  LayerPort";
            Icon=Icon.ExtractAssociatedIcon(typeof(Window).Assembly.Location);
            StartPosition=FormStartPosition.CenterScreen;
            ClientSize=new Size(654,470);
            AutoScaleMode=AutoScaleMode.Dpi;
            Font=new Font("Microsoft YaHei UI",10);
            FormBorderStyle=FormBorderStyle.FixedSingle;
            MaximizeBox=false;
            BackColor=Color.FromArgb(246,248,247);
            var header=new Panel {Bounds=new Rectangle(0,0,654,130),BackColor=ink};
            Controls.Add(header);
            header.Paint+=delegate(object sender,PaintEventArgs e) {
                var g=e.Graphics;
                var state=g.Save();
                float scale=header.Height/130f;
                g.TranslateTransform(header.Width-109*scale,15*scale);
                Brand.Draw(g,83*scale);
                g.Restore(state);
            };
            Caption(header,"LAYERPORT    /    "+plan.version.ToUpperInvariant(),28,17,580,22,9,Color.FromArgb(142,219,196),true);
            Caption(header,plan.Title+(plan.Expedition?"   Expedition":"   Gearwork"),26,40,505,48,22,Color.White,true);
            Caption(header,"Minecraft "+plan.Game+"   •   客户端 "+plan.client+" 个模组   •   服务端 "+plan.server+" 个模组   •   Windows x64",
                    28,93,528,27,9.5f,Color.FromArgb(217,230,226));
            Caption(this,"实例目录",28,150,590,26,10,ink,true);
            path.Bounds=new Rectangle(30,182,496,32);
            path.Text=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"LayerPort",plan.Folder);
            Controls.Add(path);
            ActionButton(browse,"选择目录",new Rectangle(538,179,86,32),false);
            double downloads=plan.files.Where(e=>e.kind=="download").Sum(e=>e.size)/1000000000.0;
            string hint="请使用空目录，预留 4 GB。将从发布源下载游戏、模组、HMCL 和 Java，核对每个文件的哈希。\n正式游玩需要自己的正版账户。安装器不会代你接受服务端协议。";
            Caption(this,hint,28,220,607,48,9.5f,Color.FromArgb(77,96,98));
            string sibling=Path.Combine(Path.GetDirectoryName(typeof(Window).Assembly.Location),plan.Folder);
            string marker=Path.Combine(sibling,Plan.Marker);
            if (File.Exists(marker) && File.Exists(Path.Combine(sibling,Plan.Ready)) &&
                    new FileInfo(marker).Length==64 && File.ReadAllText(marker)==plan.Digest) {
                source=sibling;
                reuse.Text="复用旁边的 "+plan.Folder+" 实例，校验后复制游戏文件，跳过账号和存档";
                reuse.ForeColor=teal;
                reuse.Bounds=new Rectangle(30,266,594,24);
                reuse.Checked=true;
                Controls.Add(reuse);
            } else {
                Caption(this,String.Format("首次下载约 {0:0.00} GB。网络中断后可选择原目录继续。",downloads),
                        28,269,605,24,9.25f,teal);
            }
            status=Caption(this,"准备就绪",28,304,595,31,9.5f,ink);
            bar.Bounds=new Rectangle(30,339,594,11);
            Controls.Add(bar);
            ActionButton(verify,"校验已有实例",new Rectangle(345,391,125,43),false);
            ActionButton(install,"安装整合包",new Rectangle(484,391,140,43),true);
            Caption(this,"实验版  ·  请使用新存档",28,402,310,30,9,teal,true);
            browse.Click+=delegate {
                using (var dialog=new FolderBrowserDialog {Description="选择专用目录",ShowNewFolderButton=true}) {
                    if (Directory.Exists(path.Text)) dialog.SelectedPath=path.Text;
                    if (dialog.ShowDialog(this)==DialogResult.OK) path.Text=dialog.SelectedPath;
                }
            };
            path.TextChanged+=delegate {completed=false;install.Text="安装整合包";bar.Value=0;status.Text="准备就绪";};
            install.Click+=delegate {
                if (completed) Process.Start(new ProcessStartInfo(Plan.Root(path.Text)){UseShellExecute=true});
                else Run(false);
            };
            verify.Click+=delegate {Run(true);};
            FormClosing+=delegate(object sender,FormClosingEventArgs e) {
                if (busy) {
                    e.Cancel=true;
                    status.Text="正在处理文件，请稍候再关闭";
                }
            };
        }
        void Display(int percent,string label) {
            BeginInvoke(new Action(delegate {
                bar.Value=percent;
                status.Text=percent+"%    "+label;
            }));
        }
        async void Run(bool checking) {
            bool success=false;
            string target=path.Text;
            busy=true;
            string seed=checking || !reuse.Checked ? null : source;
            install.Enabled=verify.Enabled=browse.Enabled=path.Enabled=reuse.Enabled=false;
            try {
                await Task.Run(()=>new Installer(plan,target,seed,false,Display).Run(checking));
                success=true;
            } catch (Exception ex) {
                status.Text=checking?"校验未通过，请查看详情":"安装未完成，请查看详情";
                MessageBox.Show(this,Program.Describe(ex),plan.Title,MessageBoxButtons.OK,MessageBoxIcon.Warning);
            } finally {
                completed=success;
                install.Text=success?"打开实例目录":"安装整合包";
                install.Enabled=verify.Enabled=browse.Enabled=path.Enabled=reuse.Enabled=true;
                busy=false;
            }
        }
    }
}
