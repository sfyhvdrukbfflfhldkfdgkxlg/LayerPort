package org.layerport.v121;

import java.io.*;
import java.util.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

/**
 * Java 25 process boundary for the original, unmodified Chunky engine.
 * No game jars, save directory, login arguments or game network connection
 * enter this VM. The parent owns all status reads and chunk requests.
 */
public final class ChunkProcess {
    private static final String PKG="org.popcraft.chunky.";
    private final BufferedReader fromGame=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
    private final String dimension;
    private final int sea,maxY,version;
    private final UUID worldId;
    private Object world,console,config;
    private int requested,loaded;
    private ChunkProcess(String dimension,int sea,int maxY,int version,UUID id) {
        this.dimension=dimension;
        this.sea=sea;
        this.maxY=maxY;
        this.version=version;
        worldId=id;
    }

    private static Class<?> type(String suffix) throws ClassNotFoundException {return Class.forName(PKG+suffix);}
    private static Object invoke(Object o,String name) throws ReflectiveOperationException {
        return o.getClass().getMethod(name).invoke(o);
    }
    private static synchronized void report(String text) {
        System.out.println("LP25 "+text);
        System.out.flush();
        if (System.out.checkError()) throw new IllegalStateException("Parent closed output");
    }

    private synchronized boolean request(String op,Object[] args) throws IOException {
        report(op+" "+args[0]+" "+args[1]);
        String response=fromGame.readLine();
        if ("YES".equals(response)) return true;
        if ("NO".equals(response) && op.equals("HAS")) return false;
        throw new IOException("Game rejected "+op+": "+response);
    }

    private Object platform(String service) throws Exception {
        Class<?> api=type("platform."+service);
        return Proxy.newProxyInstance(api.getClassLoader(),new Class<?>[]{api},(proxy,m,args)->{
            if (m.getDeclaringClass()==Object.class) return switch(m.getName()) {
                case "toString" -> "LayerPort."+service+"["+dimension+"]";
                case "equals" -> proxy==args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> throw new UnsupportedOperationException(m.toString());
            };
            if (m.isDefault()) return InvocationHandler.invokeDefault(proxy,m,args);
            return switch(service+"."+m.getName()) {
                case "Server.getWorlds" -> List.of(world);
                case "Server.getWorld" -> dimension.equals(args[0])?Optional.of(world):Optional.empty();
                case "Server.getDataVersion" -> version;
                case "Server.getConfig" -> config;
                case "Server.getMaxWorldSize" -> 29999984;
                case "Server.getConsole" -> console;
                case "World.getName","World.getKey" -> dimension;
                case "World.getUUID" -> worldId;
                case "World.getSeaLevel" -> sea;
                case "World.getMaxElevation" -> maxY;
                // This host never exposes live region files to a second VM.
                // Empty means use Chunky's async status fallback.
                case "World.getDirectory" -> Optional.empty();
                case "World.isChunkGenerated" -> {
                    boolean exists=request("HAS",args);
                    requested++;
                    yield CompletableFuture.completedFuture(exists);
                }
                case "World.getChunkAtAsync" -> {
                    request("LOAD",args);
                    loaded++;
                    yield CompletableFuture.completedFuture(null);
                }
                case "Sender.isPlayer" -> false;
                case "Sender.getName" -> "Server";
                case "Sender.getWorld" -> world;
                case "Sender.sendMessage" -> {
                    String pattern=String.valueOf(args[0]).replace('\n',' ').replace('\r',' ');
                    report("MESSAGE "+pattern+" "+Arrays.deepToString((Object[])args[2]));
                    yield null;
                }
                default -> throw new UnsupportedOperationException("Unsupported engine operation "+m);
            };
        });
    }

    @SuppressWarnings("unchecked")
    private void run(Path directory,int centerX,int centerZ,int radius,String shape) throws Exception {
        Files.createDirectories(directory);
        config=type("platform.impl.GsonConfig").getConstructor(Path.class,Path.class).newInstance(
                directory.resolve("config.json"),directory);
        world=platform("World");
        console=platform("Sender");
        Object server=platform("Server");
        Object engine=type("Chunky").getConstructor(type("platform.Server"),type("platform.Config")).newInstance(server,config);
        try {
            Object builder=invoke(engine,"getSelection");
            builder.getClass().getMethod("center",double.class,double.class).invoke(builder,(double)centerX,(double)centerZ);
            builder.getClass().getMethod("radius",double.class).invoke(builder,(double)radius);
            builder.getClass().getMethod("shape",String.class).invoke(builder,shape);
            Object choice=invoke(builder,"build");
            Object task=type("GenerationTask").getConstructor(type("Chunky"),type("Selection")).newInstance(engine,choice);
            Map<String,Object> live=(Map<String,Object>)invoke(engine,"getGenerationTasks");
            if (live.putIfAbsent(dimension,task)!=null) throw new IllegalStateException("Overlapping engine task");
            report("READY "+Runtime.version().feature()+" "+invoke(choice,"shape"));
            ((Runnable)task).run();
            Object progress=invoke(task,"getProgress");
            boolean complete=(Boolean)invoke(progress,"isComplete");
            long count=((Number)invoke(task,"getCount")).longValue();
            if (!complete || count<1 || loaded>count || requested>count)
                throw new IllegalStateException("Generation incomplete: "+complete+" "+count+" "+requested+" "+loaded);
            report("COMPLETE "+count+" "+requested+" "+loaded);
        } finally {
            invoke(engine,"disable");
        }
    }

    public static void main(String[] args) throws Exception {
        if (Runtime.version().feature()==25 && Arrays.equals(args,new String[]{"verify"})) {
            type("Chunky").getConstructor(type("platform.Server"),type("platform.Config"));
            type("GenerationTask").getConstructor(type("Chunky"),type("Selection"));
            type("GenerationTask").getMethod("run");
            type("Selection$Builder").getMethod("build");
            report("VERIFIED");
            return;
        }
        if (Runtime.version().feature()!=25 || args.length!=10) throw new IllegalStateException("Expected Chunky worker arguments on Java 25");
        ChunkProcess host=new ChunkProcess(args[1],Integer.parseInt(args[2]),Integer.parseInt(args[3]),
                Integer.parseInt(args[4]),UUID.fromString(args[5]));
        host.run(Path.of(args[0]),Integer.parseInt(args[6]),Integer.parseInt(args[7]),Integer.parseInt(args[8]),args[9]);
    }
}
