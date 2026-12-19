package org.layerport.tests;

import java.io.*;
import java.util.*;
import java.nio.*;
import java.security.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import net.minecraft.client.renderer.block.model.*;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;

/** Exercise the game face baker and sample its real texture coordinates in a small offscreen GL test.
 * Only counts and digests leave this process. This does not start a client or substitute for Flywheel. */
final class BakedModels implements AutoCloseable {
    private static final int SIZE=160;
    private static final String VERTEX="""
        #version 150 core
        in vec3 position;
        in vec2 uv;
        in vec3 normal;
        uniform mat4 view;
        out vec2 tex;
        out float shade;
        void main() {
            gl_Position=view*vec4(position,1);
            tex=uv;
            shade=0.65+0.35*max(0.0,dot(normal,normalize(vec3(0.6,1.0,0.5))));
        }
        """;
    private static final String FRAGMENT="""
        #version 150 core
        in vec2 tex;
        in float shade;
        uniform sampler2D source;
        out vec4 pixel;
        void main() {
            vec4 value=texture(source,tex);
            if(value.a<0.1) discard;
            pixel=vec4(value.rgb*shade,1);
        }
        """;

    private final int program=glCreateProgram(), framebuffer=glGenFramebuffers();
    private final int color=glGenRenderbuffers(), depth=glGenRenderbuffers();
    private final int vao=glGenVertexArrays(), buffer=glGenBuffers();
    private final Map<ResourceLocation,Surface> materials=new LinkedHashMap<>();
    private final int view;

    private static final class SingleSprite extends TextureAtlasSprite {
        SingleSprite(ResourceLocation location,SpriteContents content) {
            super(location,content,content.width(),content.height(),0,0);
        }
    }

    private record Surface(int id,SingleSprite sprite) implements AutoCloseable {
        public void close() {
            TextureUtil.releaseTextureId(id);
            sprite.contents().close();
        }
    }

    private Surface surface(ResourceLocation key) throws IOException {
        if (materials.containsKey(key)) return materials.get(key);
        if (!"create".equals(key.getNamespace())) throw new IOException("Unexpected texture "+key);
        String path="assets/create/textures/"+key.getPath()+".png";
        NativeImage image;
        try (InputStream source=BakedModels.class.getClassLoader().getResourceAsStream(path)) {
            if (source==null) throw new FileNotFoundException(path);
            image=NativeImage.read(source);
        }
        var frames=new FrameSize(image.getWidth(),image.getHeight());
        var sprite=new SingleSprite(key,new SpriteContents(key,frames,image,ResourceMetadata.EMPTY));
        int id=TextureUtil.generateTextureId();
        Surface surface=new Surface(id,sprite);
        materials.put(key,surface);
        TextureUtil.prepareImage(id,image.getWidth(),image.getHeight());
        image.upload(0,0,0,false);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        check("texture "+key);
        return surface;
    }

    private static void check(String step) {
        int error=glGetError();
        if (error!=GL_NO_ERROR) throw new AssertionError(step+" GL error "+error);
    }

    private void attach(int type,String source) {
        int shader=glCreateShader(type);
        try {
            glShaderSource(shader,source);
            glCompileShader(shader);
            if (glGetShaderi(shader,GL_COMPILE_STATUS)!=GL_TRUE) throw new AssertionError(glGetShaderInfoLog(shader));
            glAttachShader(program,shader);
        } finally { glDeleteShader(shader); }
    }

    BakedModels() {
        attach(GL_VERTEX_SHADER,VERTEX);
        attach(GL_FRAGMENT_SHADER,FRAGMENT);
        glBindAttribLocation(program,0,"position");
        glBindAttribLocation(program,1,"uv");
        glBindAttribLocation(program,2,"normal");
        glBindFragDataLocation(program,0,"pixel");
        glLinkProgram(program);
        if (glGetProgrami(program,GL_LINK_STATUS)!=GL_TRUE) throw new AssertionError(glGetProgramInfoLog(program));
        view=glGetUniformLocation(program,"view");
        glUseProgram(program);
        glUniform1i(glGetUniformLocation(program,"source"),0);
        glActiveTexture(GL_TEXTURE0);
        glBindFramebuffer(GL_FRAMEBUFFER,framebuffer);
        glBindRenderbuffer(GL_RENDERBUFFER,color);
        glRenderbufferStorage(GL_RENDERBUFFER,GL_RGBA8,SIZE,SIZE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_RENDERBUFFER,color);
        glBindRenderbuffer(GL_RENDERBUFFER,depth);
        glRenderbufferStorage(GL_RENDERBUFFER,GL_DEPTH_COMPONENT24,SIZE,SIZE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_RENDERBUFFER,depth);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
            throw new AssertionError("Incomplete offscreen framebuffer");
        glViewport(0,0,SIZE,SIZE);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glDisable(GL_DITHER);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glClearColor(0,0,0,0);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER,buffer);
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glEnableVertexAttribArray(2);
        // 1.21.1 DefaultVertexFormat.BLOCK, four packed vertices per baked quad.
        glVertexAttribPointer(0,3,GL_FLOAT,false,32,0L);
        glVertexAttribPointer(1,2,GL_FLOAT,false,32,16L);
        glVertexAttribPointer(2,3,GL_BYTE,true,32,28L);
        check("setup");
    }

    private byte[] render(Map<Surface,List<int[]>> parts,float angle) {
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        var pose=new Matrix4f().ortho(-1.25f,1.25f,-1.25f,1.25f,-8,8)
            .rotateX(.54f).rotateY(angle).translate(-.5f,-.5f,-.5f);
        glUniformMatrix4fv(view,false,pose.get(new float[16]));
        for (var entry:parts.entrySet()) {
            glBindTexture(GL_TEXTURE_2D,entry.getKey().id);
            IntBuffer vertices=BufferUtils.createIntBuffer(entry.getValue().size()*6*8);
            for (int[] quad:entry.getValue()) {
                for (int i:new int[]{0,1,2,0,2,3}) vertices.put(quad,i*8,8);
            }
            vertices.flip();
            glBufferData(GL_ARRAY_BUFFER,vertices,GL_STREAM_DRAW);
            glDrawArrays(GL_TRIANGLES,0,vertices.remaining()/8);
        }
        ByteBuffer target=BufferUtils.createByteBuffer(SIZE*SIZE*4);
        glReadPixels(0,0,SIZE,SIZE,GL_RGBA,GL_UNSIGNED_BYTE,target);
        check("read pixels");
        byte[] bytes=new byte[target.remaining()];
        target.get(bytes);
        return bytes;
    }

    void verify(String name,BlockModel model,int expected) throws Exception {
        Map<Surface,List<int[]>> parts=new LinkedHashMap<>();
        int count=0;
        for (BlockElement block:model.getElements()) {
            for (var item:block.faces.entrySet()) {
                var face=item.getValue();
                Surface texture=surface(model.getMaterial(face.texture()).texture());
                BakedQuad quad=BlockModel.bakeFace(block,face,texture.sprite,item.getKey(),BlockModelRotation.X0_Y0);
                int[] raw=quad.getVertices();
                if (raw.length!=32) throw new AssertionError("Wrong block vertex stride "+name);
                for (int index=0;index<4;index++) for (int k:new int[]{0,1,2,4,5})
                    if (!Float.isFinite(Float.intBitsToFloat(raw[index*8+k]))) throw new AssertionError("Invalid vertex");
                parts.computeIfAbsent(texture,t -> new ArrayList<>()).add(raw);
                count++;
            }
        }
        if (count!=expected) throw new AssertionError(name+" faces "+count+" expected "+expected);
        byte[] blank=render(Map.of(),0);
        if (!Arrays.equals(blank,new byte[blank.length])) throw new AssertionError("Background control");
        byte[] first=render(parts,.71f);
        byte[] second=render(parts,-.19f);
        byte[] repeat=render(parts,.71f);
        if (!Arrays.equals(first,repeat)) throw new AssertionError("Frame mismatch "+name);
        Set<Integer> palette=new HashSet<>();
        int pixels=0,changed=0;
        IntBuffer colors=ByteBuffer.wrap(first).asIntBuffer(),other=ByteBuffer.wrap(second).asIntBuffer();
        while (colors.hasRemaining()) {
            int rgba=colors.get();
            if ((rgba&255)!=0) { palette.add(rgba); pixels++; }
            if (rgba!=other.get()) changed++;
        }
        if (pixels<100 || palette.size()<8 || changed<50 || pixels==SIZE*SIZE)
            throw new AssertionError("Insufficient sampled coverage "+name+" "+pixels+"/"+palette.size()+"/"+changed);
        System.out.printf(Locale.ROOT,"LP_GPU_BAKED %s faces=%d textures=%d pixels=%d colors=%d delta=%d sha256=%s%n",
            name,count,parts.size(),pixels,palette.size(),changed,
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(first)));
    }

    @Override public void close() {
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER,0);
        glUseProgram(0);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        glBindRenderbuffer(GL_RENDERBUFFER,0);
        glBindTexture(GL_TEXTURE_2D,0);
        materials.values().forEach(Surface::close);
        glDeleteBuffers(buffer);
        glDeleteVertexArrays(vao);
        glDeleteRenderbuffers(depth);
        glDeleteRenderbuffers(color);
        glDeleteFramebuffers(framebuffer);
        glDeleteProgram(program);
        check("release");
    }
}
