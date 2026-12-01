package com.imperial.client.mixin;

import com.imperial.client.modules.Velocity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drops knockback packets for your own player. Two separate packet types carry knockback, and both are handled
 * here: the plain "set velocity" packet (regular hits) via handleSetEntityMotion, and the EXPLOSION packet
 * (crystal / TNT knockback) via handleExplosion. These are genuinely different packets - hooking only the first
 * one (as this file used to) stops normal hit knockback but does nothing for your own crystal explosions, which
 * is why Velocity.active() reporting true while AutoCrystal was running still let you get thrown around: nothing
 * was ever dropping the explosion packet itself. Cancelling it for yourself only skips the knockback + explosion
 * particles/sound on your end; your health is still tracked and synced by the server regardless.
 * require = 0 everywhere so a mismatch on a future MC version can't crash the game, it just silently no-ops.
 */
@Mixin(ClientPacketListener.class)
public abstract class VelocityMixin {
    @Inject(method = "handleSetEntityMotion", at = @At("HEAD"), cancellable = true, require = 0)
    private void imperial$velocity(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (Velocity.active() && mc.player != null && packet.getId() == mc.player.getId()) ci.cancel();
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"), cancellable = true, require = 0)
    private void imperial$explosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (Velocity.active() && mc.player != null) ci.cancel();
    }
}
