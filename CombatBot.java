package com.imperial.client.modules;

import com.imperial.client.Friends;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Finds the nearest enemy and fights them for you: closes the distance, circle-strafes once in range so you
 * aren't a stationary target, swings the instant your attack is charged, and backs off instead of trading when
 * your health drops too low. It doesn't duplicate what your other combat modules already do - it just attacks
 * the normal way, so MaceSmash (fall-smash on every hit) and Criticals (critical hit on every hit) still fire
 * automatically if you also have them on, the same as they would for a hit you threw yourself. Pair it with
 * AutoCrystal + AirPlace (they already auto-target the nearest enemy on their own) and AutoGapple / AutoTotem /
 * Panic for survival, and this is the closest thing to a full automated fighter the client has.
 *
 * Honest ceiling: this makes consistent, un-flinching decisions every tick with no reaction-time lag. It is not
 * a guarantee against a genuinely skilled human, who reads and adapts to you mid-fight in ways a fixed rule set
 * can't. Treat it as a strong, tireless baseline, not an unbeatable one.
 */
public final class CombatBot extends Module {
    public static double engageRange = 20;
    public static double meleeRange = 3.0;
    public static double strafeSpeed = 0.25;
    public static double fleeHealth = 8;   // your hp + absorption below this: back off instead of pressing in
    public static int priority = 0;        // 0 nearest, 1 lowest health, 2 most dangerous gear

    private static LivingEntity target;
    private int strafeFlip, t;

    public CombatBot() { super("combat_bot", "CombatBot", Category.COMBAT); }
    @Override public boolean persist() { return false; }
    @Override protected void onDisable(Minecraft mc) { target = null; }

    private static LivingEntity findTarget(Minecraft mc) {
        var p = mc.player;
        LivingEntity best = null;
        double bestKey = -Double.MAX_VALUE;
        double maxD = engageRange * engageRange;
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Player o) || o == p || !o.isAlive() || o.isSpectator() || Friends.isFriend(o)) continue;
            double d = p.distanceToSqr(o);
            if (d > maxD) continue;
            double key = priority == 1 ? -(o.getHealth() + o.getAbsorptionAmount())
                    : priority == 2 ? Gear.threat(o) * 1000.0 - d
                    : -d;
            if (key > bestKey) { bestKey = key; best = o; }
        }
        return best;
    }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null || p.isDeadOrDying()) return;

        if (target == null || !target.isAlive() || p.distanceToSqr(target) > engageRange * engageRange * 1.3)
            target = findTarget(mc);
        if (target == null) return;

        // face them, eased so it doesn't snap
        Vec3 to = target.position().add(0, target.getBbHeight() * 0.5, 0).subtract(p.getEyePosition());
        float wantYaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float wantPitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        p.setYRot(p.getYRot() + Math.max(-20f, Math.min(20f, Mth.wrapDegrees(wantYaw - p.getYRot()))));
        p.setXRot(p.getXRot() + Math.max(-20f, Math.min(20f, Mth.wrapDegrees(wantPitch - p.getXRot()))));

        double dist = p.distanceTo(target);
        boolean fleeing = (p.getHealth() + p.getAbsorptionAmount()) < fleeHealth;
        Vec3 dm = p.getDeltaMovement();

        if (fleeing) {
            Vec3 away = p.position().subtract(target.position()).normalize();
            p.setDeltaMovement(away.x * strafeSpeed * 1.5, dm.y, away.z * strafeSpeed * 1.5);
        } else if (dist > meleeRange) {
            Vec3 toward = target.position().subtract(p.position()).normalize();
            p.setDeltaMovement(toward.x * strafeSpeed * 1.4, dm.y, toward.z * strafeSpeed * 1.4);
        } else {
            // circle-strafe: perpendicular to the line to the target, flipping direction every couple seconds
            if (++t % 50 == 0) strafeFlip = 1 - strafeFlip;
            Vec3 dir = target.position().subtract(p.position()).normalize();
            Vec3 perp = new Vec3(-dir.z, 0, dir.x).scale(strafeFlip == 0 ? 1 : -1);
            p.setDeltaMovement(perp.x * strafeSpeed, dm.y, perp.z * strafeSpeed);
        }

        if (!fleeing && dist <= meleeRange + 0.5 && p.getAttackStrengthScale(0.5f) >= 0.9f) {
            mc.gameMode.attack(p, target);
            p.swing(InteractionHand.MAIN_HAND);
        }
    }
}
