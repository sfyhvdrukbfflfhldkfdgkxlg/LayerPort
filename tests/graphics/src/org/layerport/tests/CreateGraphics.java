package org.layerport.tests;

import java.io.*;
import java.util.*;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.neoforged.fml.loading.ImmediateWindowHandler;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;

/** A hidden GL context, actual Minecraft model parser and texture upload/download. No session or screenshots. */
public final class CreateGraphics {
    private static InputStream resource(String name) throws IOException {
        var stream=CreateGraphics.class.getClassLoader().getResourceAsStream("assets/create/"+name);
        if (stream == null) throw new FileNotFoundException(name);
        return stream;
    }

    private static void model(BakedModels renderer,String name, int count, int quads) throws Exception {
        try (Reader in = new InputStreamReader(resource("models/block/"+name+".json"),java.nio.charset.StandardCharsets.UTF_8)) {
            BlockModel model=BlockModel.fromStream(in);
            if (model.getElements().size() != count) throw new AssertionError("Unexpected topology "+name);
            long faces=model.getElements().stream().mapToInt(e -> e.faces.size()).sum();
            if (faces<1) throw new AssertionError("Empty faces "+name);
            System.out.printf(Locale.ROOT,"LP_GPU_MODEL %s elements=%d faces=%d%n",name,count,faces);
            renderer.verify(name,model,quads);
        }
    }

    private static void texture(String name) throws Exception {
        try (InputStream input=resource("textures/"+name+".png"); NativeImage src=NativeImage.read(input);
             NativeImage copy=new NativeImage(src.getWidth(),src.getHeight(),true)) {
            int id=TextureUtil.generateTextureId();
            try {
                TextureUtil.prepareImage(id,src.getWidth(),src.getHeight());
                src.upload(0,0,0,false);
                glFinish();
                int err=glGetError();
                if (err!=GL_NO_ERROR) throw new AssertionError("Upload GL "+err);
                copy.downloadTexture(0,false);
                err=glGetError();
                if (err!=GL_NO_ERROR) throw new AssertionError("Readback GL "+err);
                if (src.getPixelsRGBA().length<1 || !Arrays.equals(src.getPixelsRGBA(),copy.getPixelsRGBA()))
                    throw new AssertionError("Pixels differ for "+name);
                System.out.printf(Locale.ROOT,"LP_GPU_TEXTURE %s %dx%d exact%n",name,src.getWidth(),src.getHeight());
            } finally { TextureUtil.releaseTextureId(id); }
        }
    }

    public static void test() throws Exception {
        if (!RenderSystem.isOnRenderThread()) RenderSystem.initRenderThread();
        RenderSystem.beginInitialization();
        GLFWErrorCallback error=GLFWErrorCallback.createPrint(System.err).set();
        long window=0;
        try {
            if (!glfwInit()) throw new IllegalStateException("GLFW initialization failed");
            glfwDefaultWindowHints();
            glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
            glfwWindowHint(GLFW_FOCUSED,GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
            glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
            glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT,GLFW_TRUE);
            window=ImmediateWindowHandler.setupMinecraftWindow(() -> 96,() -> 96,
                    () -> "LayerPort GL probe", () -> 0L);
            if (window==0 || glfwGetWindowAttrib(window,GLFW_VISIBLE)!=GLFW_FALSE)
                throw new IllegalStateException("Hidden window handoff failed");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            System.out.printf(Locale.ROOT,"LP_GPU_DRIVER %s / %s / %s%n",glGetString(GL_VENDOR),
                glGetString(GL_RENDERER),glGetString(GL_VERSION));
            texture("item/iron_sheet");
            texture("block/mechanical_press_side");
            texture("block/mechanical_press_head");
            texture("block/cogwheel_axis");
            texture("block/large_cogwheel");
            try (BakedModels renderer=new BakedModels()) {
                model(renderer,"cogwheel",7,42);
                model(renderer,"large_cogwheel",16,92);
                model(renderer,"mechanical_press/block",4,19);
                model(renderer,"mechanical_press/head",7,29);
                model(renderer,"depot/block",2,11);
            }
            RenderSystem.finishInitialization();
            System.out.println("LP_GPU_RESULT exact");
        } finally {
            if (window!=0) glfwDestroyWindow(window);
            glfwTerminate();
            glfwSetErrorCallback(null);
            error.close();
        }
    }
}
