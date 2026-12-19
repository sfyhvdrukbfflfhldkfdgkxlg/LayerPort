using System;
using System.IO;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;

// The original Gearwork mark is generated at build time. There are no game textures in the installer.
namespace Gearwork {
    internal static class Brand {
        static readonly Color Ink=Color.FromArgb(22,42,45);

        static void Wheel(Graphics g,float x,float y,float radius,int teeth,Color color) {
            var points=new PointF[4*teeth];
            double step=Math.PI*2/teeth;
            for (int k=0;k<points.Length;k++) {
                double angle=(k/4+(new double[]{-.30,-.20,.20,.30})[k%4])*step;
                float r=radius*((k%4==0 || k%4==3)?.76f:1f);
                points[k]=new PointF(x+r*(float)Math.Cos(angle),y+r*(float)Math.Sin(angle));
            }
            using (var fill=new SolidBrush(color)) g.FillPolygon(fill,points);
            float hub=.36f*radius;
            using (var fill=new SolidBrush(Ink)) g.FillEllipse(fill,x-hub,y-hub,2*hub,2*hub);
        }

        internal static void Draw(Graphics g,float size) {
            GraphicsState state=g.Save();
            g.SmoothingMode=SmoothingMode.AntiAlias;
            g.PixelOffsetMode=PixelOffsetMode.HighQuality;
            g.ScaleTransform(size/100f,size/100f);
            using (var path=new GraphicsPath())
            using (var fill=new SolidBrush(Ink)) {
                path.AddArc(0,0,36,36,180,90);
                path.AddArc(64,0,36,36,270,90);
                path.AddArc(64,64,36,36,0,90);
                path.AddArc(0,64,36,36,90,90);
                path.CloseFigure();
                g.FillPath(fill,path);
            }
            Wheel(g,38,61,31,8,Color.FromArgb(133,222,193));
            Wheel(g,73,25,18,6,Color.FromArgb(250,193,111));
            g.Restore(state);
        }
#if ICON_WRITER
        static void Main(string[] args) {
            int[] sizes={16,24,32,48,64,128,256};
            using (var file=new BinaryWriter(File.Create(args[0]))) {
                file.Write((ushort)0);
                file.Write((ushort)1);
                file.Write((ushort)sizes.Length);
                int offset=6+sizes.Length*16;
                using (var entries=new MemoryStream()) {
                    foreach (int side in sizes) {
                        using(var image=new Bitmap(side,side,PixelFormat.Format32bppArgb))
                        using(var g=Graphics.FromImage(image)) {
                            Draw(g,side);
                            int pos=(int)entries.Position;
                            using (var png=new MemoryStream()) {
                                image.Save(png,ImageFormat.Png);
                                png.WriteTo(entries);
                            }
                            file.Write((byte)(side%256));
                            file.Write((byte)(side%256));
                            file.Write((ushort)0);
                            file.Write((ushort)1);
                            file.Write((ushort)32);
                            file.Write((int)entries.Position-pos);
                            file.Write(offset+pos);
                        }
                    }
                    file.Write(entries.ToArray());
                }
            }
        }
#endif
    }
}
