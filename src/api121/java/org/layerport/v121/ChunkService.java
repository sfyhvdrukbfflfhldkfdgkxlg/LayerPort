package org.layerport.v121;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import static net.minecraft.commands.Commands.*;

/** A bounded, operator-only bridge between the 26.4 selection engine and a
 * running 1.21.1 ServerLevel. The game thread never waits for the worker. */
final class ChunkService {
    private static List<String> command;
    private static final Map<MinecraftServer,Job> jobs=new ConcurrentHashMap<>();
    static void bind(List<String> value) { command=List.copyOf(value); }

    static void install() {
        Objects.requireNonNull(command);
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class,ChunkService::register);
        NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, event->{
            Job job=jobs.remove(event.getServer());
            if (job!=null) job.cancel();
        });
    }

    private static void register(RegisterCommandsEvent event) {
        var root=literal("chunky").requires(s->s.hasPermission(2));
        var start=literal("start");
        for (String shape:List.of("square","circle"))
            start.then(literal(shape).then(argument("x",IntegerArgumentType.integer(-29999983,29999983))
                    .then(argument("z",IntegerArgumentType.integer(-29999983,29999983))
                    .then(argument("radius",IntegerArgumentType.integer(1,512))
                    .executes(ctx->begin(ctx,shape))))));
        root.then(start);
        root.then(literal("progress").executes(ctx->{
            CommandSourceStack s=ctx.getSource();
            Job job=jobs.get(s.getServer());
            s.sendSuccess(()->Component.literal(job==null?"Chunky idle":"Chunky checked="+job.checked+" generated="+job.generated),false);
            return job==null?0:1;
        }));
        root.then(literal("cancel").executes(ctx->{
            CommandSourceStack s=ctx.getSource();
            Job job=jobs.get(s.getServer());
            if (job==null) {s.sendFailure(Component.literal("Chunky idle"));return 0;}
            job.cancel();
            s.sendSuccess(()->Component.literal("Chunky stopping"),true);
            return 1;
        }));
        event.getDispatcher().register(root);
    }

    private static int begin(CommandContext<CommandSourceStack> ctx,String shape) {
        CommandSourceStack source=ctx.getSource();
        int x=IntegerArgumentType.getInteger(ctx,"x"),z=IntegerArgumentType.getInteger(ctx,"z");
        int radius=IntegerArgumentType.getInteger(ctx,"radius");
        var border=source.getLevel().getWorldBorder();
        if (!border.isWithinBounds(x-radius,z-radius) || !border.isWithinBounds(x+radius,z+radius)) {
            source.sendFailure(Component.literal("Chunky selection outside the world border"));
            return 0;
        }
        Job job=new Job(source,shape,x,z,radius);
        if (jobs.putIfAbsent(source.getServer(),job)!=null) {
            source.sendFailure(Component.literal("Chunky already running"));
            return 0;
        }
        source.sendSuccess(()->Component.literal("Chunky starting "+shape+" at "+x+" "+z+" radius="+radius),true);
        Thread.ofPlatform().name("LayerPort-Chunky").daemon(true).start(job);
        return 1;
    }

    private static final class Job implements Runnable {
        final ServerLevel level;
        final MinecraftServer server;
        final CommandSourceStack source;
        final List<String> args;
        final Set<Long> queried=new HashSet<>(),pending=new HashSet<>();
        final int cx,cz,range;
        final String shape;
        volatile Process worker;
        volatile boolean cancelled;
        volatile int checked,generated;

        Job(CommandSourceStack source,String shape,int x,int z,int radius) {
            this.source=source;
            this.server=source.getServer();
            this.level=source.getLevel();
            this.shape=shape;
            cx=x>>4;
            cz=z>>4;
            range=(radius+15)/16;
            String dimension=level.dimension().location().toString();
            UUID world=UUID.nameUUIDFromBytes((server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()+
                    "/"+dimension).getBytes(StandardCharsets.UTF_8));
            args=new ArrayList<>(command);
            args.addAll(List.of("job",dimension,Integer.toString(level.getSeaLevel()),Integer.toString(level.getMaxBuildHeight()-1),
                    Integer.toString(SharedConstants.getCurrentVersion().getDataVersion().getVersion()),world.toString(),
                    Integer.toString(x),Integer.toString(z),Integer.toString(radius),shape));
        }

        void cancel() {
            cancelled=true;
            Process p=worker;
            if (p!=null && p.isAlive()) p.destroyForcibly();
        }

        private boolean access(boolean load,int x,int z) throws Exception {
            if (Math.abs((long)x-cx)>range || Math.abs((long)z-cz)>range)
                throw new IOException("Chunky request outside selected region "+x+" "+z);
            ChunkPos pos=new ChunkPos(x,z);
            long key=pos.toLong();
            if (load?!pending.remove(key):!queried.add(key)) throw new IOException("Unpaired Chunky request "+pos);
            CompletableFuture<Boolean> result=server.submit(()->{
                if (cancelled || !server.isRunning() || !level.getWorldBorder().isWithinBounds(pos))
                    throw new IllegalStateException("World stopped or outside border "+pos);
                var chunks=level.getChunkSource();
                if (load) return chunks.getChunkFuture(x,z,ChunkStatus.FULL,true).thenApply(record->{
                    var chunk=record.orElse(null);
                    if (chunk==null || !chunk.getPos().equals(pos) || !chunk.getPersistedStatus().isOrAfter(ChunkStatus.FULL))
                        throw new IllegalStateException("Cannot generate "+pos);
                    return true;
                });
                if (chunks.getChunkNow(x,z)!=null) return CompletableFuture.completedFuture(true);
                return chunks.chunkMap.read(pos).thenApply(tag->tag.map(n->{
                    if (n.getInt("xPos")!=x || n.getInt("zPos")!=z)
                        throw new IllegalStateException("Wrong stored chunk "+pos);
                    return "minecraft:full".equals(n.getString("Status"));
                }).orElse(false));
            }).thenCompose(f->f);
            boolean ok=result.get(150,TimeUnit.SECONDS);
            if (load) generated++;
            else {
                checked++;
                if (!ok) pending.add(key);
            }
            return ok;
        }

        private void execute(Path work) throws Exception {
            boolean ready=false,complete=false;
            worker=new ProcessBuilder(args).directory(work.toFile()).redirectErrorStream(true).start();
            if (cancelled) throw new CancellationException();
            try (BufferedReader input=worker.inputReader(StandardCharsets.UTF_8);
                 BufferedWriter reply=worker.outputWriter(StandardCharsets.UTF_8)) {
                String line;
                while ((line=input.readLine())!=null) {
                    if (cancelled) throw new CancellationException();
                    if (!line.startsWith("LP25 ")) {
                        System.err.println("[Chunky/25] "+line);
                        continue;
                    }
                    String[] words=line.split(" ");
                    switch(words[1]) {
                        case "READY" -> {
                            if (ready || !line.equals("LP25 READY 25 "+shape)) throw new IOException(line);
                            ready=true;
                        }
                        case "LOAD","HAS" -> {
                            if (!ready || complete || words.length!=4) throw new IOException(line);
                            boolean ok=access(words[1].equals("LOAD"),Integer.parseInt(words[2]),Integer.parseInt(words[3]));
                            reply.write(ok?"YES\n":"NO\n");
                            reply.flush();
                        }
                        case "MESSAGE" -> System.out.println("[Chunky/25] "+line.substring(13));
                        case "COMPLETE" -> {
                            if (!ready || complete || !pending.isEmpty() || checked==0 ||
                                    !line.equals("LP25 COMPLETE "+checked+" "+checked+" "+generated))
                                throw new IOException("Chunky accounting mismatch "+line);
                            complete=true;
                        }
                        default -> throw new IOException("Unsupported request "+line);
                    }
                }
            }
            if (!worker.waitFor(15,TimeUnit.SECONDS) || worker.exitValue()!=0 || !complete)
                throw new IOException("Chunky process did not complete");
        }

        @Override public void run() {
            Path work=null;
            String message;
            boolean success=false;
            try {
                work=Files.createTempDirectory("layerport-chunky-");
                execute(work);
                message="Chunky finished "+shape+" checked="+checked+" generated="+generated+" existing="+(checked-generated);
                success=true;
            } catch (Exception ex) {
                if (!cancelled) ex.printStackTrace(System.err);
                message=cancelled?"Chunky cancelled":"Chunky failed "+ex.getMessage();
            } finally {
                if (worker!=null && worker.isAlive()) worker.destroyForcibly();
                if (work!=null) {
                    // Only the private job directory created in this method.
                    try (var files=Files.walk(work)) {
                        for (Path file:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
                    } catch (IOException ex) { System.err.println("[LayerPort] Could not clear Chunky job "+ex); }
                }
                jobs.remove(server,this);
            }
            String text=message;
            boolean completed=success;
            if (server.isRunning()) server.execute(()->{
                if (completed) source.sendSuccess(()->Component.literal(text),true);
                else source.sendFailure(Component.literal(text));
            });
        }
    }
}
