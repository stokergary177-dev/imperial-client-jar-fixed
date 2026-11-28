package com.imperial.client.mixin;

import com.imperial.client.modules.NoClip;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Returns your intended movement unchanged instead of the collision-adjusted one, for your own player only,
 * while NoClip is on. This is the exact method vanilla's own collision resolution calls, so skipping it here
 * is what lets you move through a block instead of stopping at its face. require=0 so a mismatch can't crash
 * the game; if this is the one that fails to compile, the method/signature in this Minecraft version differs
 * and needs to be looked up from the mappings for 1.21.11.
 */
@Mixin(Entity.class)
public abstract class EntityNoClipMixin {
    @Inject(method = "collide", at = @At("HEAD"), cancellable = true, require = 0)
    private void imperial$noClip(Vec3 vec, CallbackInfoReturnable<Vec3> cir) {
        if (NoClip.isActive() && (Entity) (Object) this == Minecraft.getInstance().player) cir.setReturnValue(vec);
    }
}
