package com.imperial.client.modules;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.player.Player;

/**
 * Silent rotation: tells the server you're facing a point for a single action, then immediately tells it your
 * real rotation again on the very next packet - all without ever touching your actual camera. Your screen keeps
 * showing exactly where you (or CombatBot/another module) were already aiming; only the server-side record of
 * your rotation blips over and back.
 *
 * Why this exists: vanilla's own attack/interact packets don't check your aim angle at all (only reach
 * distance), so AutoCrystal placing/breaking without ever "looking" at the spot already works fine on this
 * server. This is here so that stays true even if the server ever gets a plugin that does check facing, and so
 * your look direction in any screen-recording always matches whatever CombatBot/your mouse is actually doing,
 * never snapping toward a crystal spot behind you.
 */
public final class Rotations {
    private Rotations() {}

    public static void silently(Minecraft mc, double x, double y, double z, Runnable action) {
        Player p = mc.player;
        if (p == null || mc.getConnection() == null) { action.run(); return; }
        float realYaw = p.getYRot(), realPitch = p.getXRot();
        float[] aim = aimAt(p.getX(), p.getEyeY(), p.getZ(), x, y, z);
        mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(aim[0], aim[1], p.onGround(), p.horizontalCollision));
        action.run();
        mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(realYaw, realPitch, p.onGround(), p.horizontalCollision));
    }

    private static float[] aimAt(double ex, double ey, double ez, double tx, double ty, double tz) {
        double dx = tx - ex, dy = ty - ey, dz = tz - ez;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, pitch};
    }
}
