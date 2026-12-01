package com.imperial.client.modules;

import com.imperial.client.Friends;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * "Reads" nearby enemies (via SwingTracker's learned rhythm, fed by AnimateMixin) and nudges you sideways right
 * when one is both facing you in range AND likely able to swing again, instead of standing still and eating
 * every hit. Works alongside anything else you're doing - CombatBot, AutoCrystal, manual play - it only adds a
 * sideways push on top of whatever movement you already have, it never takes over your steering.
 *
 * Honest limit, same one SwingTracker documents: vanilla melee has no "wind-up" packet, the swing packet IS the
 * hit, arriving at basically the same time as the damage. So this can't truly dodge an already-thrown swing.
 * What it actually does is anticipate an opponent's attack rhythm and reposition right as their cooldown is
 * about to let them swing again - the same instinct a good player uses when circling someone, automated. It also
 * can't know which side a swing arc is sweeping toward (that information isn't sent either), so the dodge
 * direction is randomized rather than a real read of swing direction - don't oversell it as a guaranteed avoid.
 */
public final class AutoDodge extends Module {
    public static double range = 4.0;
    public static double strength = 0.33;
    public static long predictWindowMs = 140;

    public AutoDodge() { super("auto_dodge", "AutoDodge", Category.COMBAT); }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (p == null || mc.level == null) return;

        Player threat = null;
        double bestD = range * range;
        for (Player o : mc.level.players()) {
            if (o == p || o.isSpectator() || !o.isAlive() || Friends.isFriend(o)) continue;
            double d = p.distanceToSqr(o);
            if (d < bestD) { bestD = d; threat = o; }
        }
        if (threat == null) return;

        // only bother if they're roughly facing us (within ~50 degrees of looking our way)
        Vec3 towardUs = p.position().subtract(threat.position()).normalize();
        double facing = threat.getLookAngle().dot(towardUs);
        if (facing < 0.6) return;

        if (!SwingTracker.likelySwingingSoon(threat.getId(), predictWindowMs)) return;

        Vec3 dir = threat.position().subtract(p.position()).normalize();
        Vec3 perp = new Vec3(-dir.z, 0, dir.x);
        double side = Math.random() < 0.5 ? 1 : -1; // no info on which way their swing sweeps, so this is unpredictable on purpose
        Vec3 dm = p.getDeltaMovement();
        p.setDeltaMovement(dm.x + perp.x * side * strength, dm.y, dm.z + perp.z * side * strength);
    }
}
