package com.imperial.client.modules;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Walk/fly straight through blocks. While on, your collision is skipped (EntityNoClipMixin) and you move
 * like Flight (WASD relative to where you look, Space/Shift for up/down) so you are not stuck falling once
 * you are no longer resting on anything solid.
 *
 * This works by exploiting the server's own lack of a block-overlap check, not a client trick that fools it:
 * vanilla (and most anarchy servers without a movement-check plugin such as NoCheatPlus, Vulcan or Grim) only
 * checks that you did not move too far in one tick, not whether your position overlaps a block. If your server
 * runs one of those plugins, it will likely snap you back or flag you.
 *
 * Suffocation damage is usually dealt server-side as part of the normal entity tick, separate from any
 * anti-cheat plugin, so do not sit inside a block for a long time even with this on; pass through and keep moving.
 */
public final class NoClip extends Module {
    public static double speed = 0.5;
    private static boolean active;

    public NoClip() { super("no_clip", "NoClip", Category.MOVEMENT); }

    @Override public boolean persist() { return false; }
    public static boolean isActive() { return active; }

    @Override protected void onEnable(Minecraft mc) { active = true; }
    @Override protected void onDisable(Minecraft mc) { active = false; }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        double f = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
        double s = (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
        double yaw = Math.toRadians(p.getYRot());
        double vx = -Math.sin(yaw) * f + Math.cos(yaw) * s;
        double vz = Math.cos(yaw) * f + Math.sin(yaw) * s;
        double len = Math.sqrt(vx * vx + vz * vz);
        if (len > 1e-4) { vx = vx / len * speed; vz = vz / len * speed; } else { vx = 0; vz = 0; }
        double vy = (mc.options.keyJump.isDown() ? speed : 0) - (mc.options.keyShift.isDown() ? speed : 0);
        p.setDeltaMovement(new Vec3(vx, vy, vz));
        p.fallDistance = 0;
    }
}
