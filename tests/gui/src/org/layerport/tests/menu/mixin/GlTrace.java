package org.layerport.tests.menu.mixin;

import java.util.concurrent.atomic.AtomicInteger;
import com.mojang.blaze3d.platform.GlDebug;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sample the caller of a real GL driver callback. Never cancel it or clear GL error flags. */
@Mixin(value=GlDebug.class,remap=false)
abstract class GlTrace {
    @Unique private static final AtomicInteger layerport$reported=new AtomicInteger();

    @Inject(method="printDebugLog(IIIIIJJ)V",at=@At("HEAD"),require=1)
    private static void layerport$observe(int source,int type,int id,int severity,int length,long message,long pointer,
                                         CallbackInfo ci) {
        if (Boolean.getBoolean("layerport.livePress") && type==0x824c && source==0x8246 &&
                layerport$reported.getAndIncrement()<3) {
            System.out.printf("LP_GL_TRACE api=%d severity=%d%n",id,severity);
            StackWalker.getInstance().walk(trace -> trace.skip(1).limit(26)
                    .map(f -> "LP_GL_CALL "+f.getClassName()+"."+f.getMethodName()+":"+f.getLineNumber()).toList())
                    .forEach(System.out::println);
        }
    }
}
