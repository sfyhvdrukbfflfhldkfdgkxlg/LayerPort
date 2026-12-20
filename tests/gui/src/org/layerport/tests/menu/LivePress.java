package org.layerport.tests.menu;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Test-only in-world machine. The integrated server owns all block and item placement.
 * The client reads its own replicated block entities, frame buffer and Flywheel state.
 */
final class LivePress {
    private static final String SHEET="create:iron_sheet",INGOT="minecraft:iron_ingot";
    private static final String API="dev.engine_room.flywheel.api.";
    private static final boolean EXTRUSION=Boolean.getBoolean("layerport.liveExtruder20");
    private static final String MACHINE="create_mechanical_extruder:mechanical_extruder";
    private double poleMin=Double.POSITIVE_INFINITY,poleMax=Double.NEGATIVE_INFINITY;
    private int poleSamples;
    private volatile int madeBasalt;
    private volatile MinecraftServer requested;
    private volatile BlockPos base;
    private volatile boolean feed,confirmed,stop,stopped,start,restarted;
    private volatile Throwable failure;
    private int serverTicks,placed,fed,completed,disconnect,reconnect;
    private boolean inputOnServer;
    private int frames,phase,settle,baseline,visuals;
    private long started;
    private boolean clientInput,extended,returned,instanced;
    private int initialDraws;
    private double peak;
    private final PonderTrial details;

    LivePress(PonderTrial owner) {
        details=owner;
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class,this::afterTick);
        if (Boolean.getBoolean("layerport.liveTransmitter20"))
            NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                    net.neoforged.neoforge.event.server.ServerStoppedEvent.class,
                    event -> TransmitterTrial.closed());
    }

    private static Object read(Object object,String method) throws ReflectiveOperationException {
        return object.getClass().getMethod(method).invoke(object);
    }

    static void place(ServerLevel level,BlockPos pos,String state) throws Exception {
        if (!level.getBlockState(pos).isAir()) throw new AssertionError("Occupied test cell "+pos);
        var parsed=BlockStateParser.parseForBlock(level.registryAccess().lookupOrThrow(Registries.BLOCK),state,true);
        if (!new BlockInput(parsed.blockState(),parsed.properties().keySet(),parsed.nbt()).place(level,pos,3))
            throw new AssertionError("Failed to place "+state);
    }

    private static BlockPos choose(ServerLevel level,ServerPlayer player) {
        // Spawn varies by world. Check the actual footprint and three sight lines
        // without clearing terrain, changing game mode or moving the player.
        for (int height=0;height<=8;height++) for (int distance : new int[]{4,-4,5,-5,6,-6,7,-7})
            for (int dx : new int[]{0,1,-1,2,-2,3,-3}) {
            BlockPos depot=player.blockPosition().offset(dx,height,distance);
            boolean valid=true;
            for (BlockPos p : BlockPos.betweenClosed(depot.west(2),depot.offset(1,2,1))) {
                if (!level.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4) || !level.getBlockState(p).isAir()) {
                    valid=false;
                    break;
                }
            }
            if (!valid) continue;
            if (EXTRUSION) for (BlockPos p : BlockPos.betweenClosed(depot.offset(2,0,-1),depot.offset(5,2,1))) {
                if (!level.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4) || !level.getBlockState(p).isAir()) {
                    valid=false;
                    break;
                }
            }
            if (!valid) continue;
            for (int y=0;y<3;y++) {
                var ray=new ClipContext(player.getEyePosition(),Vec3.atCenterOf(depot.above(y)),
                        ClipContext.Block.VISUAL,ClipContext.Fluid.NONE,player);
                if (level.clip(ray).getType()!=HitResult.Type.MISS) { valid=false; break; }
            }
            if (valid) return depot;
        }
        throw new AssertionError("No unobstructed space near demo spawn");
    }

    private static String held(Level level,BlockPos depot) throws Exception {
        Object entity=level.getBlockEntity(depot);
        if (entity==null) return "absent";
        ItemStack stack=(ItemStack)read(entity,"getHeldItem");
        if (!stack.isEmpty() && stack.getCount()!=1) throw new AssertionError("Wrong stack size "+stack);
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static BlockPos extruder(BlockPos depot) { return depot.east(3).above(); }

    private static void buildExtruder(ServerLevel level,BlockPos depot) throws Exception {
        BlockPos at=extruder(depot), fluid=at.east();
        place(level,at.below(),"minecraft:soul_soil");
        place(level,at,MACHINE+"[facing=south]");
        place(level,at.west(),"minecraft:blue_ice");
        for (BlockPos p:List.of(fluid.east(),fluid.above(),fluid.below(),fluid.north(),fluid.south()))
            place(level,p,"minecraft:glass");
        place(level,fluid,"minecraft:lava");
        place(level,at.north(),"create:creative_motor[facing=south]{ScrollValue:128}");
    }

    private void sampleExtruder(Level level) throws Exception {
        BlockPos pos=extruder(base);
        if (speed(level,pos)!=128) return;
        Object be=level.getBlockEntity(pos);
        var behaviour=read(be,"getExtrudingBehaviour");
        double d=((Number)behaviour.getClass().getMethod("getRenderedPoleOffset",float.class)
                .invoke(behaviour,0.5f)).doubleValue();
        if (!Double.isFinite(d)) throw new AssertionError("Invalid pole position "+d);
        poleSamples++;
        poleMin=Math.min(poleMin,d);
        poleMax=Math.max(poleMax,d);
    }

    private static int speed(Level level,BlockPos pos) throws Exception {
        Object machine=level.getBlockEntity(pos);
        if (machine==null) return Integer.MIN_VALUE;
        float rpm=((Number)read(machine,"getSpeed")).floatValue();
        if (!Float.isFinite(rpm) || rpm!=Math.rint(rpm)) throw new AssertionError("Invalid speed "+rpm);
        return (int)rpm;
    }

    private void afterTick(ServerTickEvent.Post event) {
        MinecraftServer server=event.getServer();
        TransmitterTrial active=transmitter;
        if (server!=requested || failure!=null || (restarted && (active==null || active.leaving()))) return;
        try {
            if (!server.isSameThread() || server.isPublished() || !server.isDemo() || server.getPlayerCount()!=1)
                throw new AssertionError("Expected local integrated demo only");
            ServerLevel level=server.overworld();
            if (restarted) {
                TransmitterTrial current=transmitter;
                if (current!=null) current.tick(level,server.getPlayerList().getPlayers().getFirst());
                return;
            }
            int tick=++serverTicks;
            if (base==null) {
                BlockPos depot=choose(level,server.getPlayerList().getPlayers().getFirst());
                BlockPos press=depot.above(2);
                place(level,press.west(2),"create:creative_motor[facing=east]{ScrollValue:128}");
                place(level,press.west(),"create:shaft[axis=x]");
                place(level,press,"create:mechanical_press[facing=east]");
                place(level,depot,"create:depot");
                place(level,press.east(),"create:cogwheel[axis=x]");
                place(level,press.east().south(),"create:cogwheel[axis=x]");
                if (EXTRUSION) buildExtruder(level,depot);
                placed=tick;
                base=depot;
                System.out.printf(Locale.ROOT,"LP_LIVE_PLACED x=%d y=%d z=%d%n",depot.getX(),depot.getY(),depot.getZ());
                return;
            }
            BlockPos press=base.above(2);
            if (tick-placed<15) return;
            if (tick>1100) throw new AssertionError("Machine was not synchronized in time");
            int rpm=speed(level,press);
            if (EXTRUSION && madeBasalt==0) {
                BlockPos pos=extruder(base);
                if (speed(level,pos)!=128) throw new AssertionError("Extruder is not spinning");
                var handler=level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,pos,null);
                if (handler==null) throw new AssertionError("Missing server extruder inventory");
                var out=handler.getStackInSlot(0);
                if (!out.isEmpty()) {
                    if (!out.is(Items.BASALT)) throw new AssertionError("Wrong extruder output "+out);
                    madeBasalt=out.getCount();
                }
            }
            if (fed==0) {
                if (rpm!=128 || speed(level,press.east().south())!=-128)
                    throw new AssertionError("Unexpected server speed "+rpm);
                if (!feed) return;
                ItemEntity input=new ItemEntity(level,base.getX()+0.5,base.getY()+1.2,base.getZ()+0.5,
                        new ItemStack(Items.IRON_INGOT),0,0,0);
                if (!level.addFreshEntity(input)) throw new AssertionError("Input rejected");
                fed=tick;
                System.out.println("LP_LIVE_FEED rpm=128 gear=-128 item="+INGOT);
            }
            String item=held(level,base);
            if (item.equals(INGOT)) inputOnServer=true;
            if (completed==0 && item.equals(SHEET)) {
                if (!inputOnServer) throw new AssertionError("No ingot before sheet");
                completed=tick;
                System.out.println("LP_LIVE_MADE item="+item+" ticks="+(completed-fed));
            }
            if (completed==0) {
                if (tick-fed>210) throw new AssertionError("Missing sheet, held="+item);
                return;
            }
            if (!item.equals(SHEET)) throw new AssertionError("Lost sheet during synchronization");
            if (tick-completed>=15 && !confirmed) {
                if (!level.getEntitiesOfClass(ItemEntity.class,new AABB(base).inflate(1.75)).isEmpty())
                    throw new AssertionError("Overflow in test cell");
                confirmed=true;
            }
            if (stop && disconnect==0) {
                if (!level.removeBlock(press.west(),false)) throw new AssertionError("Shaft removal failed");
                disconnect=tick;
            } else if (disconnect!=0 && tick-disconnect>=15 && !stopped) {
                if (rpm!=0) throw new AssertionError("Server still driving press");
                System.out.println("LP_LIVE_SERVER rpm=0");
                stopped=true;
            }
            if (start && reconnect==0) {
                place(level,press.west(),"create:shaft[axis=x]");
                reconnect=tick;
            } else if (reconnect!=0 && tick-reconnect>=15) {
                if (rpm!=128) throw new AssertionError("Server did not resume");
                System.out.println("LP_LIVE_SERVER rpm=128");
                restarted=true;
            }
        } catch (Throwable ex) {
            failure=ex;
            throw new IllegalStateException("Live press server check failed",ex);
        }
    }

    private static int count(Level level) throws Exception {
        Class<?> manager=Class.forName(API+"visualization.VisualizationManager");
        Object instance=manager.getMethod("getOrThrow",net.minecraft.world.level.LevelAccessor.class).invoke(null,level);
        Object blocks=manager.getMethod("blockEntities").invoke(instance);
        return (Integer)Class.forName(API+"visualization.VisualManager").getMethod("visualCount").invoke(blocks);
    }

    private static String backend() throws Exception {
        Class<?> backend=Class.forName(API+"backend.Backend"),manager=Class.forName(API+"backend.BackendManager");
        Object rendering=manager.getMethod("currentBackend").invoke(null);
        return Class.forName(API+"registry.IdRegistry").getMethod("getIdOrThrow",Object.class)
                .invoke(backend.getField("REGISTRY").get(null),rendering).toString();
    }

    private static void bufferCheck() throws Exception {
        Class<?> factory=Class.forName("dev.engine_room.flywheel.backend.gl.buffer.Buffer");
        Object implementation=factory.getField("IMPL").get(null);
        final int target=org.lwjgl.opengl.GL31.GL_COPY_WRITE_BUFFER;
        int previous=org.lwjgl.opengl.GL11.glGetInteger(target);
        int sentinel=org.lwjgl.opengl.GL15.glGenBuffers(),created=0;
        try {
            org.lwjgl.opengl.GL15.glBindBuffer(target,sentinel);
            created=(Integer)factory.getMethod("create").invoke(implementation);
            boolean live=org.lwjgl.opengl.GL15.glIsBuffer(created);
            boolean retained=org.lwjgl.opengl.GL11.glGetInteger(target)==sentinel;
            if (created==0 || created==sentinel || !retained) throw new AssertionError("Corrupt buffer state");
            System.out.printf(Locale.ROOT,"LP_LIVE_BUFFER factory=%s initialized=%b retained=%b%n",
                    implementation.getClass().getName(),live,retained);
        } finally {
            org.lwjgl.opengl.GL15.glBindBuffer(target,previous);
            if (created!=0 && created!=sentinel) org.lwjgl.opengl.GL15.glDeleteBuffers(created);
            org.lwjgl.opengl.GL15.glDeleteBuffers(sentinel);
        }
    }

    private ExtruderPages pages;
    private volatile TransmitterTrial transmitter;
    private void finishOrTestChannel(Minecraft client) {
        if (Boolean.getBoolean("layerport.liveTransmitter20")) transmitter=new TransmitterTrial();
        else {
            phase=4;
            client.stop();
        }
    }
    boolean finished() { return phase==4; }

    void advance(Minecraft client) throws Exception {
        if (failure!=null) throw new IllegalStateException("Server check",failure);
        if (transmitter!=null) {
            if (transmitter.advance(client)) {
                transmitter=null;
                phase=4;
                client.stop();
            }
            return;
        }
        if (pages!=null) {
            if (pages.advance(client)) finishOrTestChannel(client);
            return;
        }
        if (client.level==null || client.player==null || client.screen!=null || client.getConnection()==null ||
                !client.getConnection().getConnection().isMemoryConnection()) throw new AssertionError("Lost demo level");
        if (requested==null) {
            MinecraftServer server=Objects.requireNonNull(client.getSingleplayerServer());
            if (!client.isDemo() || !server.isDemo() || server.isPublished()) throw new AssertionError("Local demo required");
            if (org.lwjgl.opengl.GL.getCapabilities().GL_KHR_debug) {
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS);
            }
            bufferCheck();
            if (Boolean.getBoolean("layerport.livePowerIcons")) PowerIcons.verify();
            instanced=(Boolean)Class.forName(API+"visualization.VisualizationManager")
                    .getMethod("supportsVisualization",net.minecraft.world.level.LevelAccessor.class)
                    .invoke(null,client.level);
            if (!instanced && !RenderChecks.SHADERS) throw new AssertionError("Unexpected fallback renderer");
            baseline=instanced ? count(client.level) : 0;
            initialDraws=RenderChecks.heads();
            System.out.printf(Locale.ROOT,"LP_LIVE_FLYWHEEL backend=%s before=%d%n",backend(),baseline);
            started=System.nanoTime();
            requested=server;
            return;
        }
        if (System.nanoTime()-started>65_000_000_000L) throw new AssertionError("Stuck in live press phase "+phase);
        if (base==null) return;
        frames++;
        var level=client.level;
        if (EXTRUSION) sampleExtruder(level);
        BlockPos press=base.above(2);
        client.player.lookAt(EntityAnchorArgument.Anchor.EYES,Vec3.atCenterOf(base.above()));
        int rpm=speed(level,press);
        String item=held(level,base);
        if (frames%90==0) System.out.printf(Locale.ROOT,"LP_LIVE_SAMPLE phase=%d rpm=%d held=%s frames=%d%n",phase,rpm,item,frames);
        if (phase==0) {
            if (rpm==128 && speed(level,press.east().south())==-128 && item.equals("minecraft:air") &&
                    (instanced ? count(level)>baseline : RenderChecks.heads()>initialDraws) && ++settle>=25) {
                visuals=instanced ? count(level) : 0;
                details.capture(client,"running",frames);
                System.out.printf(Locale.ROOT,"LP_LIVE_CLIENT rpm=128 gear=-128 visuals=%d%n",visuals);
                phase=1;
                feed=true;
            }
            return;
        }
        var behaviour=read(level.getBlockEntity(press),"getPressingBehaviour");
        double offset=((Number)behaviour.getClass().getMethod("getRenderedHeadOffset",float.class)
                .invoke(behaviour,0.5f)).doubleValue();
        if (!Double.isFinite(offset) || offset<0 || offset>1.1) throw new AssertionError("Invalid press offset "+offset);
        peak=Math.max(peak,offset);
        if (phase==1 && item.equals(INGOT) && !clientInput) {
            clientInput=true;
            details.capture(client,"ingot",frames);
        } else if (phase==1 && clientInput && !extended && offset>=0.5) {
            extended=true;
            details.capture(client,"stroke",frames);
        } else if (phase==1 && extended && offset<=0.05 && item.equals(SHEET) && confirmed) {
            returned=true;
            details.capture(client,"sheet",frames);
            System.out.println("LP_LIVE_CLIENT item="+item);
            phase=2;
            stop=true;
        } else if (phase==2 && stopped && rpm==0 && level.getBlockState(press.west()).isAir()) {
            details.capture(client,"stopped",frames);
            System.out.println("LP_LIVE_CLIENT rpm=0");
            phase=3;
            start=true;
        } else if (phase==3 && restarted && rpm==128 && item.equals(SHEET) && speed(level,press.east().south())==-128) {
            if (EXTRUSION) {
                if (madeBasalt<1 || poleSamples<20 || poleMax-poleMin<0.25) {
                    if (frames%40==0) System.out.printf(Locale.ROOT,
                            "LP_LIVE_POLE samples=%d min=%.4f max=%.4f made=%d%n",poleSamples,poleMin,poleMax,madeBasalt);
                    return;
                }
                long recipes=client.getConnection().getRecipeManager().getRecipes().stream()
                        .filter(r->r.id().getNamespace().equals("create_mechanical_extruder")).count();
                if (recipes!=6) throw new AssertionError("Wrong client extruder recipe count "+recipes);
                System.out.printf(Locale.ROOT,
                        "LP_LIVE_EXTRUDER rpm=128 recipes=%d samples=%d min=%.4f max=%.4f item=minecraft:basalt%n",
                        recipes,poleSamples,poleMin,poleMax);
            }
            details.capture(client,"restored",frames);
            if (!clientInput || !returned || peak<0.5 ||
                    (instanced ? visuals<=baseline : RenderChecks.heads()-initialDraws<25))
                throw new AssertionError("Incomplete live observations");
            System.out.printf(Locale.ROOT,"LP_LIVE_RESULT rpm=128 frames=%d peak=%.3f visuals=%d%n",frames,peak,visuals);
            if (Boolean.getBoolean("layerport.liveCrafts20") || (EXTRUSION && Boolean.getBoolean("layerport.liveJEI"))) {
                pages=new ExtruderPages();
                return;
            }
            finishOrTestChannel(client);
        }
    }
}
