package io.layerport;

import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import io.layerport.EditEngine.Pos;

/** Pre-Brigadier server commands, bound to verified 1.7.10 and 1.12.2 descriptors. */
final class ClassicEditor implements GameLoader.Pass,Opcodes {
    private static final String SERVER="net.minecraft.server.MinecraftServer";
    private static final String TARGET="io/layerport/RuntimeHost";
    private static final String NAME="we6";
    private final GameLoader loader;
    private final boolean seven;
    private final String manager;
    private volatile Object running;
    private volatile Thread thread;

    ClassicEditor(GameLoader loader,String version) throws IOException {
        this.loader=loader;
        seven="1.7.10".equals(version);
        if (!seven && !"1.12.2".equals(version)) throw new IllegalArgumentException(version);
        manager=seven?"bl":"dh";
        for (String name:Arrays.asList(manager,SERVER)) {
            if (loader.loaded(name)) throw new IOException("错过命令初始化 "+name);
            try { apply(name,loader.read(name)); }
            catch (ClassNotFoundException ex) { throw new IOException(ex); }
            loader.transform.add(name);
        }
        loader.passes.add(this);
    }

    @Override public byte[] apply(String name,byte[] bytes) {
        if (!name.equals(SERVER) && !name.equals(manager)) return bytes;
        ClassNode node=new ClassNode();
        new ClassReader(bytes).accept(node,0);
        int matches=0;
        for (MethodNode m:node.methods) {
            if (name.equals(SERVER) && m.name.equals("run") && m.desc.equals("()V") && (m.access&ACC_STATIC)==0) {
                InsnList insns=new InsnList();
                insns.add(new VarInsnNode(ALOAD,0));
                insns.add(new MethodInsnNode(INVOKESTATIC,TARGET,"classicServer","(Ljava/lang/Object;)V",false));
                m.instructions.insert(insns);
                matches++;
            }
            if (name.equals(manager) && m.name.equals("<init>") &&
                    m.desc.equals(seven?"()V":"(Lnet/minecraft/server/MinecraftServer;)V")) {
                for (AbstractInsnNode n:m.instructions.toArray()) if (n.getOpcode()==RETURN) {
                    InsnList insns=new InsnList();
                    insns.add(new VarInsnNode(ALOAD,0));
                    insns.add(new MethodInsnNode(INVOKESTATIC,TARGET,"classicCommands","(Ljava/lang/Object;)V",false));
                    m.instructions.insertBefore(n,insns);
                    matches++;
                }
            }
        }
        if (matches!=1) throw new IllegalStateException("Classic command hook sites "+name+" "+matches);
        ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    void running(Object server) {
        running=server;
        thread=Thread.currentThread();
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        Class<?> c=Class.forName(name,false,loader);
        if (c.getClassLoader()!=loader) throw new IllegalStateException("Foreign game class "+name);
        return c;
    }

    void register(Object source) throws Exception {
        Class<?> parent=type(seven?"z":"bj");
        Map<?,?> known=(Map<?,?>)parent.getMethod(seven?"a":"b").invoke(source);
        if (known.containsKey(NAME)) throw new IllegalStateException("Command already registered "+NAME);
        Command command=new Command();
        Object proxy=Proxy.newProxyInstance(loader,new Class<?>[]{command.iface},command);
        Object result=parent.getMethod("a",command.iface).invoke(source,proxy);
        if (result!=proxy || known.get(NAME)!=proxy) throw new IllegalStateException("Unregistered "+NAME);
        Main.log("Classic command %s registered in %s",NAME,manager);
    }

    private final class Command implements InvocationHandler {
        final Class<?> iface=type(seven?"aa":"bk"),sender=type(seven?"ac":"bn"),
                text=type(seven?"fq":"ho"),world=type(seven?"ahb":"amu"),block=type(seven?"aji":"aow");
        final Method permission=sender.getMethod("a",int.class,String.class),
                getWorld=sender.getMethod(seven?"d":"e"),getName=sender.getMethod(seven?"b_":"h_"),
                send=sender.getMethod("a",type(seven?"fj":"hh")),
                server=type(seven?"mt":"oo").getMethod(seven?"q":"u"),
                provider=world.getMethod(seven?"L":"B"),
                loaded=type(seven?"apu":"axr").getMethod("a",int.class,int.class),
                byId=block.getMethod(seven?"e":"c",int.class);
        final Constructor<?> chat=text.getConstructor(String.class);
        final Field dimension=world.getField(seven?"t":"s");
        final Method read,write,tile,metadata,border,inside,state;
        final Constructor<?> pos;
        private final Map<Integer,Object> values=new HashMap<>();
        private final Map<Object,Integer> ids=new IdentityHashMap<>();
        private EditEngine engine;

        Command() throws ReflectiveOperationException {
            if (seven) {
                read=world.getMethod("a",int.class,int.class,int.class);
                metadata=world.getMethod("e",int.class,int.class,int.class);
                write=world.getMethod("d",int.class,int.class,int.class,block,int.class,int.class);
                tile=world.getMethod("o",int.class,int.class,int.class);
                pos=null;border=null;inside=null;state=null;
            } else {
                Class<?> p=type("et");
                pos=p.getConstructor(int.class,int.class,int.class);
                read=world.getMethod("o",p);
                write=world.getMethod("a",p,type("awt"),int.class);
                tile=world.getMethod("r",p);
                border=world.getMethod("al");
                inside=type("axn").getMethod("a",p);
                state=block.getMethod("a",int.class);
                metadata=null;
            }
        }

        private void init() throws Exception {
            if (engine!=null) return;
            Map<Object,Integer> checked=new IdentityHashMap<>();
            for (int id:EditEngine.TYPES.keySet()) {
                Object b=byId.invoke(null,id);
                Object value=seven?b:state.invoke(b,0);
                if (value==null || checked.put(value,id)!=null)
                    throw new IllegalStateException("Ambiguous block "+id);
                values.put(id,value);
            }
            ids.putAll(checked);
            engine=new EditEngine(loader);
        }

        private final class Access implements EditEngine.Target {
            private final Object level;
            private final String dimensionName;
            Access(Object sender) throws Exception {
                level=getWorld.invoke(sender);
                if (level==null || server.invoke(level)!=running || thread!=Thread.currentThread())
                    throw new IllegalStateException("Not the active server thread");
                Object d=dimension.get(level);
                dimensionName="DIM"+(seven?type("aqo").getField("i").getInt(d):
                        type("ayn").getMethod("a").invoke(type("aym").getMethod("q").invoke(d)));
            }
            @Override public String name() { return dimensionName; }
            @Override public Object world() { return level; }
            @Override public int maxY() { return 255; }
            private Object at(Pos p) throws Exception { return pos.newInstance(p.x,p.y,p.z); }
            @Override public void check(Pos p) throws Exception {
                if (p.y<0 || p.y>255 || p.x< -30000000 || p.z< -30000000 || p.x>=30000000 || p.z>=30000000 ||
                        (!seven && !(boolean)inside.invoke(border.invoke(level),at(p))))
                    throw new IllegalArgumentException("Out-of-range "+p);
                Object chunk=loaded.invoke(provider.invoke(level),p.x>>4,p.z>>4);
                if (seven ? !Boolean.TRUE.equals(chunk) : chunk==null)
                    throw new IllegalArgumentException("Unloaded position "+p);
            }
            @Override public int read(Pos p) throws Exception {
                Object current;
                if (seven) {
                    if ((int)metadata.invoke(level,p.x,p.y,p.z)!=0 || tile.invoke(level,p.x,p.y,p.z)!=null)
                        throw new IllegalArgumentException("Protected block data at "+p);
                    current=read.invoke(level,p.x,p.y,p.z);
                } else {
                    Object at=at(p);
                    if (tile.invoke(level,at)!=null) throw new IllegalArgumentException("Protected block entity at "+p);
                    current=read.invoke(level,at);
                }
                Integer key=ids.get(current);
                if (key==null) throw new IllegalArgumentException("Protected block at "+p);
                return key;
            }
            @Override public boolean write(Pos p,int id) throws Exception {
                Object value=values.get(id);
                return (boolean)(seven?write.invoke(level,p.x,p.y,p.z,value,0,3):write.invoke(level,at(p),value,3));
            }
        }

        private boolean allowed(Object who) throws Exception { return (boolean)permission.invoke(who,2,NAME); }
        private void execute(Object who,String[] args) throws Exception {
            if (!allowed(who)) throw new IllegalArgumentException("Permission denied");
            String result;
            try {
                Access target=new Access(who);
                init();
                String key="sender:"+getName.invoke(who);
                if (!seven) {
                    Object actor=sender.getMethod("f").invoke(who);
                    if (actor!=null) key="entity:"+type("vg").getMethod("bn").invoke(actor);
                }
                int count=executeArgs(engine,target,key,args);
                result="WorldEdit6 changed="+count+" op="+args[0];
            } catch (Exception ex) {
                result="WorldEdit6 refused "+EditEngine.cause(ex);
            }
            send.invoke(who,chat.newInstance(result));
        }

        @Override public Object invoke(Object proxy,Method method,Object[] args) throws Throwable {
            String name=method.getName();
            if (name.equals("equals")) return proxy==args[0];
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("toString")) return NAME;
            if (name.equals("compareTo")) return NAME.compareTo((String)iface.getMethod("c").invoke(args[0]));
            String d=org.objectweb.asm.Type.getMethodDescriptor(method);
            if (d.equals("()Ljava/lang/String;")) return NAME;
            if (d.equals("()Ljava/util/List;")) return Collections.emptyList(); // No aliases.
            if (d.equals("([Ljava/lang/String;I)Z")) return false; // No player selector positions.
            if (d.endsWith(")Ljava/lang/String;")) return "/we6 <sphere|hsphere|set|replace|undo|redo> ...";
            int index=seven?0:1;
            if (d.endsWith(")Z")) return allowed(args[index]);
            if (d.endsWith(")V")) { execute(args[index],(String[])args[index+1]);return null; }
            if (d.endsWith(")Ljava/util/List;")) {
                String[] words=(String[])args[index+1];
                if (words.length==0 || !allowed(args[index])) return Collections.emptyList();
                List<String> choices=new ArrayList<>();
                Collection<String> options=words.length==1?Arrays.asList("set","replace","sphere","hsphere","undo","redo"):
                        EditEngine.TYPES.values();
                for (String value:options) if (value.startsWith(words[words.length-1])) choices.add(value);
                return choices;
            }
            throw new UnsupportedOperationException("Unknown command operation "+method);
        }
    }

    private static Pos position(String[] args,int i) {
        return new Pos(Integer.parseInt(args[i]),Integer.parseInt(args[i+1]),Integer.parseInt(args[i+2]));
    }

    static int executeArgs(EditEngine engine,EditEngine.Target target,String key,String[] args) throws Exception {
        if (args.length==0) throw new IllegalArgumentException("Missing action");
        String op=args[0];
        if ((op.equals("undo") || op.equals("redo")) && args.length==1)
            return engine.execute(target,key,op,null,null,null,null,0);
        if ((op.equals("sphere") || op.equals("hsphere")) && args.length==6)
            return engine.execute(target,key,op,position(args,3),null,args[1],null,Integer.parseInt(args[2]));
        if (op.equals("set") && args.length==8 || op.equals("replace") && args.length==9)
            return engine.execute(target,key,op,position(args,1),position(args,4),args[args.length-1],
                    op.equals("replace")?args[7]:null,0);
        throw new IllegalArgumentException("Invalid arguments for "+op);
    }
}
