package io.layerport;

import java.lang.reflect.*;
import java.util.*;

/**
 * WorldEdit 6's original EditSession and patterns on synchronous server extents.
 * This boundary is shared by Java 8 through 25. Never pass a game object to a
 * different game's loader. Position and material values alone cross the boundary.
 */
public final class EditEngine {
    public static final int LIMIT=32768;
    public static final Map<Integer,String> TYPES;
    static {
        Map<Integer,String> m=new LinkedHashMap<>();
        m.put(0,"air");m.put(1,"stone");m.put(3,"dirt");m.put(4,"cobblestone");
        m.put(5,"oak_planks");m.put(20,"glass");m.put(22,"lapis_block");
        m.put(24,"sandstone");m.put(41,"gold_block");m.put(42,"iron_block");
        m.put(45,"bricks");m.put(47,"bookshelf");m.put(48,"mossy_cobblestone");
        m.put(49,"obsidian");m.put(57,"diamond_block");m.put(80,"snow_block");
        m.put(82,"clay");m.put(87,"netherrack");m.put(89,"glowstone");
        m.put(98,"stone_bricks");m.put(112,"nether_bricks");m.put(121,"end_stone");
        m.put(133,"emerald_block");m.put(152,"redstone_block");m.put(155,"quartz_block");
        m.put(159,"white_terracotta");m.put(172,"terracotta");m.put(173,"coal_block");
        TYPES=Collections.unmodifiableMap(m);
    }

    public static final class Pos {
        public final int x,y,z;
        public Pos(int x,int y,int z) { this.x=x;this.y=y;this.z=z; }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Pos)) return false;
            Pos p=(Pos)other;
            return p.x==x && p.y==y && p.z==z;
        }
        @Override public int hashCode() { return ((x*31)+z)*31+y; }
        @Override public String toString() { return "["+x+", "+y+", "+z+"]"; }
    }

    public interface Target {
        Object world();
        String name();
        int maxY();
        void check(Pos p) throws Exception;
        int read(Pos p) throws Exception;
        boolean write(Pos p,int id) throws Exception;
    }

    private final ClassLoader loader;
    private Class<?> type(String name) throws ReflectiveOperationException {
        Class<?> found=Class.forName("com.sk89q.worldedit."+name,true,loader);
        if (found.getClassLoader()!=loader) throw new IllegalStateException("Foreign WorldEdit engine class");
        return found;
    }

    private final Class<?> world,actor,event,stage;
    private final Object bus;
    private final Constructor<?> create,vector,single,base,box;
    private final Method x,y,z,id,data,nbt,flush,undo,redo,sphere,fill,replace;
    private static final class History {
        final Object level,session;
        final boolean undone;
        final Map<Pos,Integer> expected;
        History(Object level,Object session,boolean undone,Map<Pos,Integer> expected) {
            this.level=level;this.session=session;this.undone=undone;
            this.expected=Collections.unmodifiableMap(new LinkedHashMap<>(expected));
        }
    }
    private final LinkedHashMap<String,History> histories=new LinkedHashMap<>();

    public EditEngine(ClassLoader loader) throws ReflectiveOperationException {
        this.loader=loader;
        Class<?> engine=type("EditSession"),vec=type("Vector"),block=type("blocks.BaseBlock"),
                pattern=type("patterns.Pattern"),region=type("regions.Region"),events=type("util.eventbus.EventBus");
        world=type("world.World");actor=type("extension.platform.Actor");
        event=type("event.extent.EditSessionEvent");stage=type("EditSession$Stage");
        bus=events.getConstructor().newInstance();
        create=engine.getDeclaredConstructor(events,world,int.class,type("extent.inventory.BlockBag"),event);
        create.setAccessible(true);
        vector=vec.getConstructor(int.class,int.class,int.class);
        single=type("patterns.SingleBlockPattern").getConstructor(block);
        base=block.getConstructor(int.class,int.class);
        box=type("regions.CuboidRegion").getConstructor(world,vec,vec);
        x=vec.getMethod("getBlockX");y=vec.getMethod("getBlockY");z=vec.getMethod("getBlockZ");
        id=block.getMethod("getType");data=block.getMethod("getData");nbt=block.getMethod("hasNbtData");
        flush=engine.getMethod("flushQueue");undo=engine.getMethod("undo",engine);redo=engine.getMethod("redo",engine);
        sphere=engine.getMethod("makeSphere",vec,pattern,double.class,boolean.class);
        fill=engine.getMethod("setBlocks",region,block);
        replace=engine.getMethod("replaceBlocks",region,Set.class,block);
    }

    private final class Change implements InvocationHandler {
        final Target target;
        final Object adapter;
        final Map<Pos,Integer> before=new LinkedHashMap<>(), after=new LinkedHashMap<>();
        Change(Target target) {
            this.target=target;
            adapter=Proxy.newProxyInstance(loader,new Class<?>[]{world},this);
        }
        Object session() throws Exception {
            Object start=event.getConstructor(world,actor,int.class,stage).newInstance(adapter,null,LIMIT,null);
            return create.newInstance(bus,adapter,LIMIT,null,start);
        }
        Pos at(Object v) throws Exception {
            Pos p=new Pos((int)x.invoke(v),(int)y.invoke(v),(int)z.invoke(v));
            target.check(p);
            return p;
        }
        int read(Pos p) throws Exception {
            Integer staged=after.get(p);
            if (staged!=null) return staged;
            int state=target.read(p);
            if (!TYPES.containsKey(state)) throw new IllegalArgumentException("Protected block at "+p);
            return state;
        }
        boolean stage(Pos pos,Object value) throws Exception {
            if ((boolean)nbt.invoke(value) || (int)data.invoke(value)!=0)
                throw new IllegalArgumentException("Unmapped metadata or NBT");
            int type=(int)id.invoke(value);
            if (!TYPES.containsKey(type)) throw new IllegalArgumentException("Unknown legacy block "+type);
            int current=read(pos);
            if (current==type) return false;
            before.putIfAbsent(pos,current);
            if (before.get(pos)==type) {
                after.remove(pos);
                before.remove(pos);
            } else after.put(pos,type);
            if (after.size()>LIMIT) throw new IllegalArgumentException("Edit limit "+LIMIT);
            return true;
        }

        @Override public Object invoke(Object proxy,Method method,Object[] args) throws Throwable {
            switch (method.getName()) {
                case "getName": return target.name();
                case "getMaxY": return target.maxY();
                case "getBlock": case "getLazyBlock": return base.newInstance(read(at(args[0])),0);
                case "getBlockType": return read(at(args[0]));
                case "getBlockData": read(at(args[0]));return 0;
                case "isValidBlockType": return TYPES.containsKey((Integer)args[0]);
                case "setBlock": return stage(at(args[0]),args[1]);
                case "checkLoadedChunk": at(args[0]);return null;
                case "commit":
                    // This synchronous extent has no outstanding asynchronous Operation.
                    validate(before);
                    return null;
                case "equals":return proxy==args[0];
                case "hashCode":return System.identityHashCode(proxy);
                case "toString":return "LayerPort("+target.name()+")";
                default:throw new UnsupportedOperationException("Unsupported WorldEdit operation "+method);
            }
        }

        void validate(Map<Pos,Integer> expected) throws Exception {
            for (Map.Entry<Pos,Integer> pair:expected.entrySet()) {
                target.check(pair.getKey());
                if (target.read(pair.getKey())!=pair.getValue())
                    throw new IllegalArgumentException("Block changed since edit "+pair.getKey());
            }
        }

        void apply() throws Exception {
            validate(before);
            List<Pos> done=new ArrayList<>();
            try {
                for (Map.Entry<Pos,Integer> change:after.entrySet()) {
                    Pos p=change.getKey();
                    target.check(p);
                    if (target.read(p)!=before.get(p)) throw new IllegalStateException("Block changed during edit "+p);
                    done.add(p);
                    if (!target.write(p,change.getValue())) throw new IllegalStateException("Cannot place block "+p);
                }
                validate(after);
            } catch (Exception error) {
                Collections.reverse(done);
                for (Pos p:done) try {
                    target.check(p);
                    int current=target.read(p);
                    if (current==before.get(p)) continue;
                    if (current!=after.get(p) || !target.write(p,before.get(p)) || target.read(p)!=before.get(p))
                        throw new IllegalStateException("Failed to restore "+p);
                } catch (Exception restore) {
                    error.addSuppressed(restore);
                }
                throw error;
            }
        }
    }

    private Object block(String name) throws Exception {
        for (Map.Entry<Integer,String> entry:TYPES.entrySet())
            if (entry.getValue().equals(name)) return base.newInstance(entry.getKey(),0);
        throw new IllegalArgumentException("Unmapped material "+name);
    }

    private Object vector(Pos pos) throws Exception { return vector.newInstance(pos.x,pos.y,pos.z); }

    static void volume(Pos a,Pos b) {
        long dx=Math.abs((long)a.x-b.x)+1,dy=Math.abs((long)a.y-b.y)+1,dz=Math.abs((long)a.z-b.z)+1;
        if (dx>LIMIT || dy>LIMIT || dz>LIMIT || dx*dy*dz>LIMIT)
            throw new IllegalArgumentException("Edit volume exceeds "+LIMIT);
    }

    public int execute(Target target,String actor,String op,Pos start,Pos end,String material,String old,int radius)
            throws Exception {
        String key=actor+"@"+target.name();
        Change change=new Change(target);
        Object session=change.session(),record=session;
        boolean undone=false;
        if (op.equals("undo") || op.equals("redo")) {
            History last=histories.get(key);
            undone=op.equals("undo");
            if (last==null || last.level!=target.world() || last.undone==undone)
                throw new IllegalArgumentException("No matching history");
            change.validate(last.expected);
            record=last.session;
            (undone ? undo : redo).invoke(record,session);
        } else if (op.equals("sphere") || op.equals("hsphere")) {
            if (radius<1 || radius>14) throw new IllegalArgumentException("Radius outside 1..14");
            target.check(start);
            sphere.invoke(session,vector(start),single.newInstance(block(material)),(double)radius,op.equals("sphere"));
        } else if (op.equals("set") || op.equals("replace")) {
            volume(start,end);
            target.check(start);target.check(end);
            Object area=box.newInstance(change.adapter,vector(start),vector(end));
            if (op.equals("set")) fill.invoke(session,area,block(material));
            else replace.invoke(session,area,new HashSet<>(Collections.singleton(block(old))),block(material));
        } else throw new IllegalArgumentException("Unknown edit "+op);
        flush.invoke(session);
        change.apply();
        int count=change.after.size();
        if (count>0) {
            histories.remove(key);
            if (histories.size()>=16) histories.remove(histories.keySet().iterator().next());
            histories.put(key,new History(target.world(),record,undone,change.after));
        }
        return count;
    }

    public void clear() { histories.clear(); }

    public static Throwable cause(Exception ex) {
        Throwable cause=ex;
        while ((cause instanceof InvocationTargetException || cause instanceof UndeclaredThrowableException)
                && cause.getCause()!=null) cause=cause.getCause();
        if (!(cause instanceof IllegalArgumentException) || cause.getSuppressed().length>0)
            cause.printStackTrace(System.err);
        return cause;
    }
}
