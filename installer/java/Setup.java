package io.layerport.setup;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Executable setup JAR. GUI and CLI share the same installer and manifest. */
public final class Setup {
    private static String usage() {
        return "java -jar <Setup.jar> [--info | --verify DIR | --install DIR [--source DIR] [--offline]]\n"+
               "不传参数打开图形界面。完整整合包适用于 Windows x64，安装器需要 64 位 Java 8 或更高版本。";
    }
    private static String cause(Throwable problem) {
        StringBuilder s=new StringBuilder();
        for (Throwable x=problem;x!=null && s.length()<7000;x=x.getCause()) {
            String part=x.getMessage();
            if (part==null || part.isEmpty()) part=x.getClass().getName();
            if (s.indexOf(part)<0) {
                if (s.length()>0) s.append("\n");
                s.append(part);
            }
        }
        return s.toString();
    }
    public static void main(String[] args) {
        boolean gui=args.length==0 && !GraphicsEnvironment.isHeadless();
        try {
            if (args.length==1 && "--help".equals(args[0])) { System.out.println(usage()); return; }
            Plan plan=Plan.read();
            if (!gui) { cli(plan,args); return; }
            SwingUtilities.invokeLater(()->new Setup(plan).open());
        } catch (Exception e) {
            if (gui) JOptionPane.showMessageDialog(null,cause(e),"LayerPort",JOptionPane.ERROR_MESSAGE);
            else System.err.println(cause(e));
            System.exit(1);
        }
    }

    private static void cli(Plan plan,String[] args) throws Exception {
        if (args.length==0) throw new IllegalArgumentException(usage());
        if (args.length==1 && args[0].equals("--info")) { System.out.println(plan.summary()); return; }
        boolean verify=args[0].equals("--verify"), offline=false;
        if (args.length<2 || !(verify || args[0].equals("--install")) || args[1].startsWith("--"))
            throw new IllegalArgumentException(usage());
        Path source=null;
        for (int i=2;i<args.length;i++) {
            if (!verify && args[i].equals("--source") && source==null && i+1<args.length && !args[i+1].startsWith("--"))
                source=Paths.get(args[++i]);
            else if (!verify && args[i].equals("--offline") && !offline) offline=true;
            else throw new IllegalArgumentException(usage());
        }
        if (offline && source==null) throw new IllegalArgumentException("离线安装须指定 --source DIR");
        PrintStream out=new PrintStream(System.out,true,"UTF-8");
        new Install(plan,Paths.get(args[1]),source,offline,(n,s)->out.printf(Locale.ROOT,"%3d%%  %s%n",n,s)).run(verify);
    }

    private final Plan plan;
    private final JFrame window=new JFrame();
    private final JTextField path=new JTextField(32), from=new JTextField(32);
    private final JLabel line=new JLabel("选择一个新目录。已有完整实例可直接校验。");
    private final JCheckBox offline=new JCheckBox("只读本机来源，离线安装");
    private final JButton install=new JButton("安装到此目录"), verify=new JButton("校验已有实例");
    private final JButton browse=new JButton("浏览…"), choose=new JButton("浏览…"), open=new JButton("打开安装目录");
    private final JProgressBar bar=new JProgressBar(0,100);
    private boolean running;
    private Path result;
    private static final Color INK=new Color(26,42,52), MUTED=new Color(74,94,105);
    private static final Color ACCENT=new Color(0,111,101);

    Setup(Plan plan) { this.plan=plan; }
    private static JLabel label(String s,int size,Color color,boolean bold) {
        JLabel l=new JLabel(s);
        l.setForeground(color);
        l.setFont(l.getFont().deriveFont(bold?Font.BOLD:Font.PLAIN,(float)size));
        return l;
    }
    private static void row(JPanel parent,Component child,int top) {
        GridBagConstraints c=new GridBagConstraints();
        c.gridx=0; c.gridy=GridBagConstraints.RELATIVE; c.weightx=1;
        c.fill=GridBagConstraints.HORIZONTAL; c.insets=new Insets(top,0,0,0);
        parent.add(child,c);
    }
    private JPanel field(JTextField input,JButton button) {
        JPanel p=new JPanel(new BorderLayout(8,0));
        p.setOpaque(false);
        input.setMargin(new Insets(7,8,7,8));
        p.add(input,BorderLayout.CENTER); p.add(button,BorderLayout.EAST);
        button.addActionListener(event->{
            JFileChooser pick=new JFileChooser();
            pick.setDialogTitle(input==path?"选择安装或校验目录":"选择已经安装的同版实例或缓存");
            pick.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            pick.setAcceptAllFileFilterUsed(false);
            if (pick.showOpenDialog(window)==JFileChooser.APPROVE_OPTION)
                input.setText(pick.getSelectedFile().getAbsolutePath());
        });
        return p;
    }
    private Path suggested() {
        String folder=plan.folder();
        Path home=Paths.get(System.getProperty("user.home"),"Games");
        try {
            Path jar=Paths.get(Setup.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path sibling=jar.resolveSibling(folder);
            if (Files.isRegularFile(sibling.resolve(Plan.READY),LinkOption.NOFOLLOW_LINKS) &&
                    Files.isRegularFile(sibling.resolve(Plan.MARKER),LinkOption.NOFOLLOW_LINKS) &&
                    Files.size(sibling.resolve(Plan.MARKER))==64 &&
                    PlanIdentity.SHA256.equals(new String(Files.readAllBytes(sibling.resolve(Plan.MARKER)),StandardCharsets.US_ASCII)))
                from.setText(sibling.toAbsolutePath().toString());
        } catch (Exception e) { line.setText("无法自动识别同目录的实例，可手动指定安装来源。"); }
        return home.resolve(folder);
    }
    void open() {
        window.setTitle("LayerPort   /   "+plan.title()+"   ·   "+plan.game());
        window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (running) JOptionPane.showMessageDialog(window,"请等待文件写入及校验完成。","LayerPort",JOptionPane.INFORMATION_MESSAGE);
                else window.dispose();
            }
        });
        JPanel page=new JPanel(new BorderLayout());
        JPanel header=new JPanel(new GridBagLayout());
        header.setBackground(INK);
        header.setBorder(new EmptyBorder(22,28,21,28));
        row(header,label("LAYERPORT     /     JAVA  INSTALLER",13,new Color(106,224,193),true),0);
        row(header,label(plan.title()+"    "+plan.game(),27,Color.WHITE,true),7);
        row(header,label("客户端  "+plan.client+" 个模组     /     独立服务端  "+plan.server+
            " 个模组     /     Windows x64",14,new Color(219,232,237),false),8);
        page.add(header,BorderLayout.NORTH);
        JPanel body=new JPanel(new GridBagLayout());
        body.setBackground(Color.WHITE); body.setBorder(new EmptyBorder(18,28,22,28));
        row(body,label("实例目录",15,INK,true),0);
        path.setText(suggested().toString());
        row(body,field(path,browse),5);
        row(body,label("本机来源（可选）",15,INK,true),16);
        row(body,field(from,choose),5);
        from.setToolTipText("可以选择同版本的实例。仅复用校验通过的文件，不会复制存档、设置或账号。");
        offline.setOpaque(false); offline.setForeground(MUTED);
        row(body,offline,4);
        row(body,label("默认从上游下载并逐项校验。请预留至少 4 GB 空间，使用新世界。",13,MUTED,false),9);
        row(body,label("安装器不会代你登录或接受 Minecraft EULA。",13,MUTED,false),4);
        bar.setForeground(ACCENT); bar.setStringPainted(true);
        bar.setPreferredSize(new Dimension(100,20));
        row(body,bar,18);
        line.setForeground(MUTED); line.setPreferredSize(new Dimension(480,24));
        row(body,line,4);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        actions.setOpaque(false);
        for (JButton b:new JButton[]{open,verify,install}) {
            b.setMargin(new Insets(8,15,8,15)); b.setFocusPainted(true); actions.add(b);
        }
        open.setEnabled(false); open.addActionListener(e->{
            try { Desktop.getDesktop().open(result.toFile()); }
            catch (Exception x) { error(x); }
        });
        install.setBackground(ACCENT); install.setForeground(Color.WHITE); install.setOpaque(true);
        verify.addActionListener(e->run(true));
        install.addActionListener(e->run(false));
        row(body,actions,12);
        page.add(body,BorderLayout.CENTER);
        window.setContentPane(page);
        window.pack(); window.setMinimumSize(window.getSize());
        window.setLocationRelativeTo(null); window.setVisible(true);
    }
    private void busy(boolean value) {
        running=value;
        for (JComponent c:new JComponent[]{install,verify,path,from,browse,choose,offline}) c.setEnabled(!value);
        open.setEnabled(!value && result!=null && Desktop.isDesktopSupported());
    }
    private void error(Throwable e) {
        JTextArea text=new JTextArea(cause(e),8,42);
        text.setEditable(false); text.setLineWrap(true); text.setWrapStyleWord(true); text.setCaretPosition(0);
        JOptionPane.showMessageDialog(window,new JScrollPane(text),"LayerPort  ·  操作未完成",JOptionPane.ERROR_MESSAGE);
    }
    private void run(boolean checking) {
        if (running) return;
        final Path directory,source;
        final boolean local=!checking && offline.isSelected();
        try {
            directory=Paths.get(path.getText().trim());
            source=checking || from.getText().trim().isEmpty()?null:Paths.get(from.getText().trim());
            if (local && source==null) throw new IOException("请选择同版实例或完整缓存作为离线来源");
        } catch (Exception problem) { error(problem); return; }
        result=null; busy(true); bar.setValue(0);
        line.setText(checking?"读取实例清单…":"正在准备安装…");
        SwingWorker<Void,Void> task=new SwingWorker<Void,Void>() {
            @Override protected Void doInBackground() throws Exception {
                new Install(plan,directory,source,local,(n,s)->SwingUtilities.invokeLater(()->{
                    bar.setValue(n); line.setText(s); line.setToolTipText(s);
                })).run(checking);
                return null;
            }
            @Override protected void done() {
                try {
                    get(); result=directory;
                    if (!checking) JOptionPane.showMessageDialog(window,"请先读 0-使用说明.txt，再运行 1-HMCL.cmd 或 2-Demo.cmd。",
                        "安装完成",JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception problem) {
                    line.setText("未完成。请查看错误信息。"); error(problem);
                } finally { busy(false); }
            }
        };
        task.execute();
    }
}
