package io.layerport;

import org.spongepowered.asm.service.*;

/** Interface additions in the 0.17.x Fabric build of Mixin. */
public final class StandardMixinService extends MixinHost {
    public IFeatureValidator getFeatureValidator() { return IFeatureValidator.ALLOW_ALL; }
    public IAdviceProvider getAdviceProvider() { return IAdviceProvider.GENERIC; }
}
