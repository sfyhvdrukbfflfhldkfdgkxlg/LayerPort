package org.layerport.v26;

import com.mojang.serialization.MapCodec;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionSet;

/** Preserve an old constant-false command guard. Even owners must be denied.
 * Brigadier filters this node out before producing the player's command tree. */
public final class UnavailableCommand implements PermissionCheck {
    public static final PermissionCheck DENIED=new UnavailableCommand();
    private static final MapCodec<PermissionCheck> CODEC=MapCodec.unit(DENIED);
    private UnavailableCommand() {}
    @Override public boolean check(PermissionSet permissions) { return false; }
    @Override public MapCodec<? extends PermissionCheck> codec() { return CODEC; }
}
