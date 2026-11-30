package com.imperial.client.modules;

/**
 * Anti-knockback: knockback packets for you are dropped (see VelocityMixin).
 * Also engages automatically, without needing its own toggle on, while AutoCrystal or AirPlace is active,
 * since crystal explosions deal heavy knockback and you don't want to be shoved off your own crystal spot
 * mid-combo. Toggling Velocity itself on still works as a standalone anti-knockback for any other fight.
 */
public final class Velocity extends Module {
    private static Velocity instance;
    public Velocity() { super("velocity", "Velocity", Category.COMBAT); instance = this; }
    public static boolean active() {
        return (instance != null && instance.isEnabled()) || AutoCrystal.active() || AirPlace.active();
    }
}
