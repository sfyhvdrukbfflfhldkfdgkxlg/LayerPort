package org.layerport.tests.menu;

import com.mojang.blaze3d.platform.NativeImage;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;

/** Local demo only. Both interactions go through MultiPlayerGameMode. Closing
 * the original screen sends the mod's real ConfigureTransmitterPacket. */
final class TransmitterTrial {
    private static final String TYPE="createendertransmission:item_transmitter";
    private static final String SCREEN="com.forsteri.createendertransmission.transmitUtil.TransmitterScreen";
    private volatile BlockPos at;
    private volatile boolean applied;
    private volatile boolean leaving;
    private int closedAt;
    private int phase,frames;
    private long started;
    private Object codec;
    private boolean joinedAgain;
    private boolean backup;

    boolean leaving() { return leaving; }

    static void closed() {
        try {
            String prefix="com.forsteri.createendertransmission.";
            if (Class.forName(prefix+"CreateEnderTransmission").getField("savedData").get(null)!=null)
                throw new AssertionError("Previous world remains attached");
            int count=0;
            for (String name:List.of("MatterTransmitterNetwork","energyTransmitter.EnergyNetwork")) {
                Class<?> cls=Class.forName(prefix+"blocks."+name);
                for (Object value:cls.getEnumConstants()) {
                    for (Object map:(List<?>)cls.getField("channels").get(value)) {
                        if (!((Map<?,?>)map).isEmpty()) throw new AssertionError("Previous world has channel entries");
                        count++;
                    }
                }
            }
            if (count!=30) throw new AssertionError("Channel count "+count);
            System.out.println("LP_LIVE_TX_RELEASED maps=30");
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }

    private static int channel(Level level,BlockPos pos) throws Exception {
        Object be=Objects.requireNonNull(level.getBlockEntity(pos));
        return (int)be.getClass().getMethod("getChannel").invoke(be);
    }

    private static Object field(Screen screen,String name) throws Exception {
        Field field=screen.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(screen);
    }

    void tick(ServerLevel level,ServerPlayer player) throws Exception {
        if (at==null) {
            for (int h:new int[]{1,2,0}) for (int x:new int[]{2,-2,3,-3,0}) for (int z:new int[]{0,2,-2,1,-1}) {
                if (Math.max(Math.abs(x),Math.abs(z))<2) continue;
                BlockPos pos=player.blockPosition().offset(x,h,z);
                if (!level.getBlockState(pos).isAir() || level.clip(new ClipContext(player.getEyePosition(),
                        Vec3.atCenterOf(pos),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player)).getType()!=HitResult.Type.MISS)
                    continue;
                LivePress.place(level,pos,TYPE);
                if (channel(level,pos)!=0) throw new AssertionError("Unexpected initial server channel");
                System.out.printf(Locale.ROOT,"LP_LIVE_TX_PLACED x=%d y=%d z=%d%n",pos.getX(),pos.getY(),pos.getZ());
                at=pos;
                return;
            }
            throw new AssertionError("No visible air cell in interaction range");
        }
        int value=channel(level,at);
        if (!applied && value==3) {
            System.out.println("LP_LIVE_TX_APPLIED channel=3");
            applied=true;
        } else if (value!=(applied?3:0)) throw new AssertionError("Unexpected server channel "+value);
    }

    private void interact(Minecraft mc) {
        mc.player.lookAt(EntityAnchorArgument.Anchor.EYES,Vec3.atCenterOf(at));
        BlockHitResult hit=mc.level.clip(new ClipContext(mc.player.getEyePosition(),Vec3.atCenterOf(at),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,mc.player));
        if (hit.getType()!=HitResult.Type.BLOCK || !at.equals(hit.getBlockPos()) ||
                mc.player.getEyePosition().distanceTo(hit.getLocation())>mc.player.blockInteractionRange())
            throw new AssertionError("Operator cannot reach transmitter");
        var result=mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,hit);
        if (!result.consumesAction()) throw new AssertionError("Transmitter interaction returned "+result);
        System.out.println("LP_LIVE_TX_USE hand=main phase="+phase);
    }

    private int saveReports;

    private void reportSlowSave(long elapsed) {
        if (saveReports>=3 || elapsed<(30L+60L*saveReports)*1_000_000_000L) return;
        saveReports++;
        System.out.println("LP_SAVE_WAIT session="+(joinedAgain?2:1)+" ms="+elapsed/1_000_000L);
        for (var entry:Thread.getAllStackTraces().entrySet()) {
            var thread=entry.getKey();
            String name=thread.getName();
            if (!name.equals("Server thread") && !name.startsWith("IO-Worker-") &&
                    !name.startsWith("Worker-Main-")) continue;
            System.out.println("LP_SAVE_THREAD "+name+" "+thread.getState());
            for (var frame:entry.getValue()) System.out.println("  at "+frame);
        }
    }

    boolean advance(Minecraft mc) throws Exception {
        if (started==0) started=System.nanoTime();
        long elapsed=System.nanoTime()-started;
        if (phase==6) reportSlowSave(elapsed);
        if (elapsed>(phase>=7 ? 210_000_000_000L : phase==6 ? 180_000_000_000L : 75_000_000_000L))
            throw new AssertionError("Transmitter timeout at "+phase+" screen "+mc.screen+" server="+applied);
        if (phase==4) {
            // removed() on the previous dialog sends one last settings packet.
            // Give the integrated server time to finish its reply before leaving.
            if (mc.screen!=null || mc.player.tickCount-closedAt<25) return false;
            if (channel(mc.level,at)!=3 || !applied) throw new AssertionError("Final channel changed");
            if (!joinedAgain && Boolean.getBoolean("layerport.rejoin")) {
                codec=ExtruderPages.connectedCodec(mc);
                System.out.println("LP_LIVE_TX_CODEC session=1 recipes="+(Boolean.getBoolean("layerport.liveCrafts20")?10:5));
            }
            mc.pauseGame(false);
            phase=5;
            frames=0;
            return false;
        }
        if (phase==5) {
            if (!(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen) || ++frames<4) return false;
            leaving=true;
            phase=6;
            // The disconnect call pumps render frames while waiting for the integrated server.
            // Time it separately so a slow save cannot consume the next session's budget.
            saveReports=0;
            started=System.nanoTime();
            PonderTrial.click(mc.screen,"menu.returnToMenu");
            return false;
        }
        if (phase==6) {
            if (mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen && mc.getSingleplayerServer()==null &&
                    mc.level==null && mc.getConnection()==null) {
                System.out.println("LP_LIVE_TX_SAVE session="+(joinedAgain?2:1)+" ms="+elapsed/1_000_000L);
                System.out.println("LP_LIVE_TX_RETURN title");
                if (codec!=null && !joinedAgain) {
                    phase=7;
                    frames=0;
                    started=System.nanoTime();
                    return false;
                }
                return true;
            }
            return false;
        }
        if (phase==7) {
            if (mc.getOverlay()!=null || ++frames<15) return false;
            phase=8;
            PonderTrial.click(mc.screen,"menu.playdemo");
            return false;
        }
        if (phase==8) {
            if (mc.screen instanceof net.minecraft.client.gui.screens.BackupConfirmScreen) {
                if (!backup) {
                    if (mc.level!=null || mc.getConnection()!=null || !mc.isDemo())
                        throw new AssertionError("Unexpected backup context");
                    backup=true;
                    PonderTrial.click(mc.screen,"selectWorld.backupJoinConfirmButton");
                }
                return false;
            }
            if (mc.screen instanceof net.minecraft.client.gui.screens.DemoIntroScreen) {
                PonderTrial.click(mc.screen,"demo.help.later");
                return false;
            }
            if (mc.getOverlay()!=null || mc.screen!=null || mc.level==null || mc.player==null ||
                    mc.player.tickCount<45 || mc.level.getBlockEntity(at)==null) return false;
            if (!mc.isDemo() || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished() ||
                    mc.getConnection()==null || !mc.getConnection().getConnection().isMemoryConnection())
                throw new AssertionError("Expected a second local demo session");
            if (channel(mc.level,at)!=3) throw new AssertionError("Lost stored transmitter channel");
            if (codec==ExtruderPages.connectedCodec(mc)) throw new AssertionError("Shared JEI codec across worlds");
            System.out.println("LP_LIVE_TX_CODEC session=2 recipes="+(Boolean.getBoolean("layerport.liveCrafts20")?10:5)+" channel=3");
            codec=null;
            joinedAgain=true;
            phase=4;
            closedAt=mc.player.tickCount;
            started=System.nanoTime();
            return false;
        }
        if (at==null) return false;
        if (phase==0 || phase==2) {
            if (mc.screen!=null || !BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(at).getBlock()).toString().equals(TYPE))
                return false;
            if (phase==2 && !(applied && channel(mc.level,at)==3)) return false;
            interact(mc);
            frames=0;
            phase++;
            return false;
        }
        if (mc.screen==null || ++frames<7) return false;
        Screen screen=mc.screen;
        if (!screen.getClass().getName().equals(SCREEN)) throw new AssertionError("Wrong screen "+screen);
        Object area=field(screen,"areaChannel");
        int selected=(int)area.getClass().getMethod("getState").invoke(area);
        if (selected!=(phase==1?0:3)) throw new AssertionError("Wrong visible channel "+selected);
        try (NativeImage image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int[] pixels=image.getPixelsRGBA();
            int colors=(int)Arrays.stream(pixels).distinct().limit(2048).count();
            ByteBuffer data=ByteBuffer.allocate(pixels.length*4);
            data.asIntBuffer().put(pixels);
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.array()));
            if (pixels.length<640*360 || colors<64) throw new AssertionError("Empty transmitter screen");
            System.out.printf(Locale.ROOT,"LP_LIVE_TX_SCREEN channel=%d colors=%d sha256=%s%n",selected,colors,sha);
        }
        if (phase==1) {
            area.getClass().getMethod("setState",int.class).invoke(area,3);
            AbstractWidget button=(AbstractWidget)field(screen,"confirmButton");
            if (!button.active || !button.visible || !screen.mouseClicked(button.getX()+3,button.getY()+3,0))
                throw new AssertionError("Confirm button unavailable");
            System.out.println("LP_LIVE_TX_CONFIRM channel=3");
            phase=2;
            return false;
        }
        mc.screen.onClose();
        closedAt=mc.player.tickCount;
        phase=4;
        return false;
    }
}
