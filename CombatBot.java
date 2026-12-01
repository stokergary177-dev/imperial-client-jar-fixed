package com.imperial.client.modules;

import com.imperial.client.Friends;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Finds the nearest enemy and fights them for you. Has three play styles, pick one in Settings or leave it on
 * Auto to switch based on what's in your hand:
 *  - Sword: close distance, circle-strafe tight, swing the moment you're ready.
 *  - Mace: same movement as Sword (MaceSmash already triggers automatically on any attack you throw, so this
 *    doesn't need to do anything special for the smash itself, just get you in range and swinging).
 *  - Crystal: holds a looser 4.5-5.5 block ring instead of pressing into melee, since crystal damage does the
 *    work; it backs off if the target gets too close instead of trading punches. Pair with AutoCrystal + AirPlace.
 * Backs off instead of trading when your health drops too low, same in every style.
 *
 * Reads the opponent's swing rhythm (SwingTracker, fed by AnimateMixin off the vanilla swing-animation packet
 * every player already broadcasts) and breaks its normal circle-strafe for a sharper, larger evasive strafe
 * right when they're likely able to swing again, instead of holding a predictable orbit through their attack
 * window. See AutoDodge's doc comment for the honest limit on this: vanilla has no true "wind-up" warning, so
 * this is rhythm prediction, not a guaranteed dodge of a swing already thrown.
 *
 * On looking less like a bot: every tick-perfect, zero-variance decision is exactly what gives a bot away, so
 * this adds small randomized timing to its attacks and movement instead of always firing the instant something
 * is technically possible. That's a real tradeoff: a frame-perfect bot has a theoretical DPS/positioning edge
 * over one with human-like variance. This keeps that variance small enough that it shouldn't be a noticeable
 * loss in a real fight, while making the pattern much less obviously robotic to someone watching you play.
 *
 * Honest ceiling, still true here: this makes consistent decisions every tick with no reaction-time lag. It's
 * not a guarantee against a genuinely skilled human who reads and adapts to you mid-fight.
 */
public final class CombatBot extends Module {
    public static double engageRange = 20;
    public static double meleeRange = 3.0;
    public static double strafeSpeed = 0.25;
    public static double fleeHealth = 8;   // your hp + absorption below this: back off instead of pressing in
    public static int priority = 0;        // 0 nearest, 1 lowest health, 2 most dangerous gear
    public static int style = 0;           // 0 Auto (by held item), 1 Sword, 2 Mace, 3 Crystal

    private static LivingEntity target;
    private int strafeFlip, strafeTimer, nextStrafeFlipAt = 45;
    private int nextAttackTick, tick;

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

    private static int resolveStyle(Minecraft mc) {
        if (style != 0) return style;
        var item = mc.player.getMainHandItem();
        if (item.is(Items.MACE)) return 2;
        if (item.is(Items.END_CRYSTAL) || item.is(Items.OBSIDIAN)) return 3;
        return 1;
    }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null || p.isDeadOrDying()) return;
        tick++;

        if (target == null || !target.isAlive() || p.distanceToSqr(target) > engageRange * engageRange * 1.3)
            target = findTarget(mc);
        if (target == null) return;

        int effStyle = resolveStyle(mc);
        double ring = effStyle == 3 ? 5.0 : meleeRange; // crystal style holds further out
        double ringInner = effStyle == 3 ? 4.5 : meleeRange - 0.3;
        double ringOuter = effStyle == 3 ? 5.5 : meleeRange + 0.3;

        // face them, eased and with a touch of per-tick wobble so the tracking isn't perfectly smooth
        Vec3 to = target.position().add(0, target.getBbHeight() * 0.5, 0).subtract(p.getEyePosition());
        float wantYaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float wantPitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        float turnCap = 15f + ThreadLocalRandom.current().nextFloat() * 10f; // 15-25 deg/tick, varies instead of a fixed snap speed
        p.setYRot(p.getYRot() + Math.max(-turnCap, Math.min(turnCap, Mth.wrapDegrees(wantYaw - p.getYRot()))));
        p.setXRot(p.getXRot() + Math.max(-turnCap, Math.min(turnCap, Mth.wrapDegrees(wantPitch - p.getXRot()))));

        double dist = p.distanceTo(target);
        boolean fleeing = (p.getHealth() + p.getAbsorptionAmount()) < fleeHealth;
        Vec3 dm = p.getDeltaMovement();

        if (fleeing) {
            Vec3 away = p.position().subtract(target.position()).normalize();
            p.setDeltaMovement(away.x * strafeSpeed * 1.5, dm.y, away.z * strafeSpeed * 1.5);
        } else if (dist > ringOuter) {
            Vec3 toward = target.position().subtract(p.position()).normalize();
            p.setDeltaMovement(toward.x * strafeSpeed * 1.4, dm.y, toward.z * strafeSpeed * 1.4);
        } else if (effStyle == 3 && dist < ringInner) {
            // crystal style: too close for comfort, back off toward the ring instead of melee-pressing
            Vec3 away = p.position().subtract(target.position()).normalize();
            p.setDeltaMovement(away.x * strafeSpeed, dm.y, away.z * strafeSpeed);
        } else if (effStyle != 3 && dist <= meleeRange + 1.0 && SwingTracker.likelySwingingSoon(target.getId(), 150)) {
            // they're probably about to be able to swing again and they're in range: break the predictable
            // circle-strafe for one sharper, bigger evasive step instead (melee styles only - crystal style
            // is already holding a ring well outside their melee reach, nothing to dodge there)
            Vec3 dir = target.position().subtract(p.position()).normalize();
            Vec3 perp = new Vec3(-dir.z, 0, dir.x).scale(strafeFlip == 0 ? 1 : -1);
            p.setDeltaMovement(perp.x * strafeSpeed * 2.2, dm.y, perp.z * strafeSpeed * 2.2);
        } else {
            // circle-strafe: perpendicular to the line to the target, flip timing randomized so it's not a
            // metronome - real players don't switch orbit direction on an exact, predictable interval
            if (++strafeTimer >= nextStrafeFlipAt) {
                strafeFlip = 1 - strafeFlip;
                strafeTimer = 0;
                nextStrafeFlipAt = 30 + ThreadLocalRandom.current().nextInt(40); // 1.5-3.5s, varies
            }
            Vec3 dir = target.position().subtract(p.position()).normalize();
            Vec3 perp = new Vec3(-dir.z, 0, dir.x).scale(strafeFlip == 0 ? 1 : -1);
            p.setDeltaMovement(perp.x * strafeSpeed, dm.y, perp.z * strafeSpeed);
        }

        boolean inStrikeRange = effStyle == 3 ? dist <= ringOuter + 1.0 : dist <= ring + 0.5;
        if (fleeing || !inStrikeRange) return;
        if (p.getAttackStrengthScale(0.5f) < 0.9f) { nextAttackTick = 0; return; } // not charged: reset, no pre-scheduled swing banked up
        if (nextAttackTick == 0) nextAttackTick = tick + ThreadLocalRandom.current().nextInt(3); // 0-2 tick human-ish delay once charged
        if (tick < nextAttackTick) return;

        mc.gameMode.attack(p, target);
        p.swing(InteractionHand.MAIN_HAND);
        nextAttackTick = 0;
    }
}
