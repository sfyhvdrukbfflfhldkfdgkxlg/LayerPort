package org.layerport.tests.menu.mixin;

import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observe the caller chain only. The original codec and logger keep their full behavior. */
@Mixin(value=ItemStack.class,remap=false)
abstract class ItemReadTrace {
    @Inject(method="parse(Lnet/minecraft/core/HolderLookup$Provider;Lnet/minecraft/nbt/Tag;)Ljava/util/Optional;",
            at=@At("HEAD"),require=1)
    private static void layerport$trace(HolderLookup.Provider regs,Tag tag,CallbackInfoReturnable<Optional<ItemStack>> ci) {
        if (Boolean.getBoolean("layerport.ponderTrial") && tag instanceof CompoundTag data &&
                data.getString("id").equals("minecraft:air")) {
            System.out.println("LP_ITEM_TRACE air legacyCount="+data.getInt("Count")+" count="+data.getInt("count"));
            StackWalker.getInstance().forEach(step -> {
                if (step.getClassName().startsWith("com.simibubi.") || step.getClassName().startsWith("net.createmod."))
                    System.out.println("LP_ITEM_CALL "+step.getClassName()+"."+step.getMethodName()+":"+step.getLineNumber());
            });
        }
    }
}
