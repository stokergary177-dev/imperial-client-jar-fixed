package com.imperial.client.modules;

import java.util.HashMap;
import java.util.Map;

/**
 * Records when each entity (by network id) throws a swing animation, and learns their rough attack rhythm from
 * the gaps between swings, so AutoDodge / CombatBot can anticipate roughly when an opponent is about to be able
 * to swing again instead of only ever reacting after a hit already landed.
 *
 * Honest limit: there is no network packet that tells you someone is "winding up" a melee attack before it
 * happens - the swing animation a client sends IS the attack, arriving right alongside the damage. So this is
 * not an early-warning system; it's rhythm prediction from someone's own past attack timing (their weapon's
 * cooldown plus their own click timing), the same read a human opponent builds up by watching you fight for a
 * few seconds. Fed by AnimateMixin, which hooks the vanilla swing-animation packet that's already broadcast to
 * everyone nearby for every player regardless of any mod - this isn't reading anything the server didn't already
 * show every other player on the server.
 */
public final class SwingTracker {
    private SwingTracker() {}

    private static final class Rec {
        long lastSwing;
        double avgInterval = 600; // ms; generic guess until we've actually seen this entity swing twice
    }

    private static final Map<Integer, Rec> MAP = new HashMap<>();

    public static void record(int entityId) {
        long now = System.currentTimeMillis();
        Rec r = MAP.computeIfAbsent(entityId, k -> new Rec());
        if (r.lastSwing != 0) {
            double gap = now - r.lastSwing;
            if (gap > 150 && gap < 3000) r.avgInterval = r.avgInterval * 0.7 + gap * 0.3; // learn, ignore junk gaps
        }
        r.lastSwing = now;
    }

    /** Milliseconds since this entity last swung, or -1 if never observed this session. */
    public static long sinceLastSwing(int entityId) {
        Rec r = MAP.get(entityId);
        return r == null || r.lastSwing == 0 ? -1 : System.currentTimeMillis() - r.lastSwing;
    }

    /** True if, based on their own observed rhythm, they're likely able to swing again within the next window. */
    public static boolean likelySwingingSoon(int entityId, long windowMs) {
        Rec r = MAP.get(entityId);
        if (r == null || r.lastSwing == 0) return false;
        long since = System.currentTimeMillis() - r.lastSwing;
        return since >= r.avgInterval - windowMs && since <= r.avgInterval + windowMs;
    }
}
