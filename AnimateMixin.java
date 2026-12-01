package com.imperial.client.mixin;

import com.imperial.client.modules.SwingTracker;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds SwingTracker from the vanilla "animate" packet (arm swing), which the server already broadcasts to
 * every nearby client for every player attacking, regardless of any mod - this just records it instead of
 * letting the game throw it away after playing the animation. require = 0 so a mismatch on a future MC version
 * can't crash the game, it just silently stops feeding SwingTracker (AutoDodge/CombatBot fall back to not
 * predicting swings, nothing else breaks).
 */
@Mixin(ClientPacketListener.class)
public abstract class AnimateMixin {
    @Inject(method = "handleAnimate", at = @At("HEAD"), require = 0)
    private void imperial$animate(ClientboundAnimatePacket packet, CallbackInfo ci) {
        if (packet.getAction() == 0) SwingTracker.record(packet.getId()); // 0 = swing main hand, the attack motion
    }
}
