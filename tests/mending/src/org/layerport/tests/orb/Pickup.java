package org.layerport.tests.orb;

import java.util.UUID;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Exercise the game's real pickup path on the server thread in a throwaway test cell. */
@Mixin(ExperienceOrb.class)
abstract class Pickup {
    @Inject(method="tick()V",at=@At("TAIL"),require=1)
    private void layerport$pickup(CallbackInfo ci) {
        if (!Boolean.getBoolean("layerport.isolatedMending")) return;
        ExperienceOrb orb=(ExperienceOrb)(Object)this;
        if (orb.isRemoved() || !(orb.level() instanceof ServerLevel level) || orb.distanceToSqr(12.5,71.2,12.5)>9) return;
        BlockPos trigger=new BlockPos(12,69,12);
        var state=level.getBlockState(trigger);
        boolean plain=state.is(Blocks.IRON_BLOCK);
        int before=state.is(Blocks.GOLD_BLOCK) ? 10 : 100;
        if (!plain && before!=10 && !state.is(Blocks.EMERALD_BLOCK)) return;
        if (!level.setBlockAndUpdate(trigger,Blocks.AIR.defaultBlockState()))
            throw new IllegalStateException("Could not consume test marker");
        // This player is never logged in, added to a player list, or saved to disk.
        ServerPlayer player=new ServerPlayer(level.getServer(),level,
                new GameProfile(UUID.randomUUID(),"OrbTest"),ClientInformation.createDefault());
        ItemStack pick=new ItemStack(Items.DIAMOND_PICKAXE);
        pick.setDamageValue(before);
        if (!plain) pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.MENDING),1);
        player.setItemSlot(EquipmentSlot.MAINHAND,pick);
        orb.playerTouch(player);
        System.out.println("LP_MEND "+before+" "+!plain+" "+
                player.getMainHandItem().getDamageValue()+" "+player.totalExperience+" "+orb.isRemoved());
    }
}
