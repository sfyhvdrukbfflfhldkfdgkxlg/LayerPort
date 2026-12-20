package org.layerport.tests.menu;

import com.mojang.blaze3d.platform.NativeImage;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Only added to the diagnostic menu fixture. No new models or packs are registered. */
@EventBusSubscriber(modid="layerport_menutest")
public final class PaletteSample {
    private static boolean done;
    private record Icon(String id,ItemStack stack) {}
    private static final List<Icon> icons=new ArrayList<>();

    @SubscribeEvent
    public static void afterReload(RenderFrameEvent.Post event) {
        Minecraft mc=Minecraft.getInstance();
        if (done || !(mc.screen instanceof TitleScreen) || mc.getOverlay()!=null) return;
        if (!mc.isDemo() || mc.level!=null || mc.getConnection()!=null)
            throw new AssertionError("Expected a local demo menu");
        done=true;
        for (String color:("red amber aqua beige coral forest ginger indigo maroon mint navy olive "+
                "rose slate tan teal verdant").split(" ")) {
            for (String name:("autocrafter autocrafter_manager autocrafting_monitor cable constructor controller "+
                    "crafting_grid creative_controller destructor detector disk_interface exporter external_storage "+
                    "grid importer network_receiver network_transmitter pattern_grid relay security_manager "+
                    "wireless_transmitter").split(" "))
                item(mc,"refinedstorage",color+"_"+name);
            for (String name:"postbox seat table_cloth toolbox valve_handle".split(" "))
                item(mc,"create",color+"_"+name);
            item(mc,"supplementaries","awning_"+color);
            item(mc,"supplementaries","bunting_"+color);
            item(mc,"suppsquared","sack_"+color);
            ResourceLocation id=ResourceLocation.fromNamespaceAndPath("create",color+"_valve_handle");
            var state=BuiltInRegistries.BLOCK.getOptional(id);
            record(mc,"create:block/"+id.getPath(),state.isEmpty() ? null :
                   mc.getBlockRenderer().getBlockModel(state.get().defaultBlockState()));
            ResourceLocation lid=ResourceLocation.parse("create:block/toolbox/lid/"+color);
            record(mc,lid.toString(),mc.getModelManager().getModel(ModelResourceLocation.standalone(lid)));
        }
    }

    private static void item(Minecraft mc,String namespace,String path) {
        var item=BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(namespace,path));
        String key=namespace+":item/"+path;
        item.ifPresent(value->icons.add(new Icon(key,value.getDefaultInstance())));
        record(mc,key,item.isEmpty() ? null :
               mc.getItemRenderer().getModel(item.get().getDefaultInstance(),null,null,0));
    }

    /** Measure the actual GUI draw calls separately from a model's particle texture. */
    @SubscribeEvent
    public static void drawIcons(ScreenEvent.Render.Post event) {
        Minecraft mc=Minecraft.getInstance();
        if (!done || icons.isEmpty() || !(event.getScreen() instanceof TitleScreen) || mc.getOverlay()!=null) return;
        GuiGraphics g=event.getGuiGraphics();
        int scale=(int)mc.getWindow().getGuiScale();
        int columns=g.guiWidth()/20, rows=g.guiHeight()/20, capacity=columns*rows;
        if (capacity==0 || scale<1 || scale!=mc.getWindow().getGuiScale())
            throw new AssertionError("Unexpected menu scale");
        // Use a new frame for each batch. An identical second icon at the same
        // depth could otherwise leave the framebuffer unchanged.
        int count=Math.min(capacity,icons.size());
        g.pose().pushPose();
        try {
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            g.pose().translate(0,0,480);
            g.fill(0,0,columns*20,rows*20,0xff517b9d);
            g.flush();
            try (NativeImage before=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                for (int i=0;i<count;i++)
                    g.renderFakeItem(icons.get(i).stack(),2+i%columns*20,2+i/columns*20);
                g.flush();
                try (NativeImage after=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    for (int i=0;i<count;i++) {
                        int x=scale*(2+i%columns*20),y=scale*(2+i/columns*20);
                        measure(icons.get(i).id(),before,after,x,y,16*scale,hash);
                    }
                }
            }
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        } finally {
            g.pose().popPose();
        }
        icons.subList(0,count).clear();
    }

    private static void measure(String id,NativeImage before,NativeImage after,int x,int y,int size,MessageDigest hash) {
        int drawn=0,dark=0,pink=0;
        for (int j=y;j<y+size;j++) for (int i=x;i<x+size;i++) {
            if (before.getPixelRGBA(i,j)!=before.getPixelRGBA(1,1))
                throw new AssertionError("Non-uniform test background at "+i+","+j);
            int pixel=after.getPixelRGBA(i,j);
            boolean changed=(pixel&0xffffff)!=(before.getPixelRGBA(i,j)&0xffffff);
            if (!changed) pixel=0;
            int r=pixel&255,g=(pixel>>8)&255,b=(pixel>>16)&255;
            hash.update((byte)(changed ? 1 : 0));
            hash.update((byte)r);
            hash.update((byte)g);
            hash.update((byte)b);
            if (!changed) continue;
            drawn++;
            if (Math.max(r,Math.max(g,b))<20) dark++;
            if (r>=80 && g<20 && Math.abs(r-b)<25) pink++;
        }
        System.out.println("LP_ICONCHECK "+id+" "+size+" "+drawn+" "+dark+" "+pink+" "+
                           HexFormat.of().formatHex(hash.digest()));
    }

    private static void record(Minecraft mc,String key,BakedModel model) {
        String result;
        if (model==null) result="absent";
        else if (model==mc.getModelManager().getMissingModel()) result="missing";
        else if (model.isCustomRenderer()) result="custom";
        else if (model.getParticleIcon()==null ||
                 model.getParticleIcon().contents().name().toString().equals("minecraft:missingno"))
            result="missing_particle";
        else result="baked";
        System.out.println("LP_PALETTE "+key+" "+result);
    }
}
