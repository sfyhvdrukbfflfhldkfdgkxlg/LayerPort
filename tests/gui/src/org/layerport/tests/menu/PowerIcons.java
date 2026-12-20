package org.layerport.tests.menu;

import com.mojang.blaze3d.vertex.*;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.resources.ResourceLocation;

/** Inspect the meshes emitted by the add-on itself, before GPU upload. */
final class PowerIcons {
    private static final int[] X={0,0,1,1},Y={0,1,1,0};
    private static final int[] COLOR={0x28,0x69,0x9d,255};

    private PowerIcons() {}

    private static void require(boolean condition,String field) {
        if (!condition) throw new AssertionError("Power Loader icon "+field);
    }

    private static void check(MeshData mesh,RenderType type,int tile,MessageDigest digest) {
        var state=mesh.drawState();
        require(state.vertexCount()==4 && state.indexCount()==6 && state.mode()==VertexFormat.Mode.QUADS,"quad");
        var format=state.format();
        require(format==type.format(),"format");
        int stride=format.getVertexSize();
        int pos=format.getOffset(VertexFormatElement.POSITION);
        int color=format.getOffset(VertexFormatElement.COLOR);
        int uv=format.getOffset(VertexFormatElement.UV0);
        int light=format.getOffset(VertexFormatElement.UV2);
        ByteBuffer data=mesh.vertexBuffer().slice().order(ByteOrder.nativeOrder());
        require(data.remaining()==stride*4 && pos>=0 && color>=0 && uv>=0 && light>=0,"size");
        for (int i=0;i<4;i++) {
            int base=i*stride;
            require(data.getFloat(base+pos)==2+X[i]*3 && data.getFloat(base+pos+4)==-4+Y[i]*2 &&
                    data.getFloat(base+pos+8)==7,"matrix "+tile+"/"+i);
            for (int j=0;j<4;j++) require(Byte.toUnsignedInt(data.get(base+color+j))==COLOR[j],"rgba "+tile+"/"+j);
            require(data.getFloat(base+uv)==(tile+X[i])/3f && data.getFloat(base+uv+4)==Y[i]/3f,"uv "+tile+"/"+i);
            require(data.getInt(base+light)==LightTexture.FULL_BRIGHT,"light "+tile+"/"+i);
        }
        digest.update(data);
    }

    static void verify() throws Exception {
        Class<?> icons=Class.forName("com.hlysine.create_power_loader.CPLIcons");
        var render=icons.getMethod("render",PoseStack.class,MultiBufferSource.class,int.class);
        ResourceLocation atlas=(ResourceLocation)icons.getField("ICON_ATLAS").get(null);
        require(atlas.toString().equals("create_power_loader:textures/gui/icons.png"),"texture name");
        var sha=MessageDigest.getInstance("SHA-256");
        String texture;
        try (InputStream in=Minecraft.getInstance().getResourceManager().open(atlas)) {
            texture=HexFormat.of().formatHex(sha.digest(in.readAllBytes()));
        }
        var type=RenderType.text(atlas);
        var pose=new PoseStack();
        pose.translate(2,-4,7);
        pose.scale(3,2,1);
        int tile=0;
        for (String key:new String[]{"I_1x1","I_3x3","I_5x5"}) {
            Object icon=icons.getField(key).get(null);
            try (var memory=new ByteBufferBuilder(1024)) {
                var builder=new BufferBuilder(memory,type.mode(),type.format());
                MultiBufferSource source=layer->{
                    require(layer==type,"render layer");
                    return builder;
                };
                render.invoke(icon,pose,source,0xff28699d);
                try (MeshData mesh=builder.buildOrThrow()) {
                    check(mesh,type,tile++,sha);
                }
            }
        }
        System.out.println("LP_LIVE_POWER_ICONS tiles="+tile+" vertices=12 atlas="+texture+
                " mesh="+HexFormat.of().formatHex(sha.digest()));
    }
}
