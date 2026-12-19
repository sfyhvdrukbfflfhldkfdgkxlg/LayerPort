package org.layerport.tests.menu.mixin;

import org.layerport.tests.menu.RenderChecks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count an actual head submission after Create's non-instanced path draws it.
 * The early return used by the instanced path cannot reach this injection.
 */
@Mixin(targets="com.simibubi.create.content.kinetics.press.MechanicalPressRenderer",remap=false)
abstract class PressDraw {
    @Inject(method="renderSafe(Lcom/simibubi/create/content/kinetics/press/MechanicalPressBlockEntity;F"+
            "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V",
            at=@At(value="INVOKE",shift=At.Shift.AFTER,
                    target="Lnet/createmod/catnip/render/SuperByteBuffer;renderInto("+
                            "Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V"),
            require=1)
    private void layerport$recordHead(CallbackInfo ci) {
        RenderChecks.headDrawn();
    }
}
