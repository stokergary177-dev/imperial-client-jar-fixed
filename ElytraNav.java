package com.imperial.client.modules;

import com.imperial.client.ImperialClient;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Custom: elytra autopilot. Start gliding yourself, then /elytra <waypoint>, /elytra goto <x> <z>, or
 * /elytra goto <player name> to fly to a specific person. A player target is tracked live: their position is
 * re-read every tick while they're in your render distance, so you keep closing in even while they move. If they
 * go out of render distance it keeps flying toward wherever they were last seen instead of just stopping.
 *
 * Movement is direct velocity, the same way ElytraFly works, not simulated dive/climb physics: no fireworks
 * needed, and no pitch bobbing, since there's no dive-then-climb state to flip-flop between. It just points your
 * velocity at the target every tick and eases your facing to match, so it looks like one smooth flight line
 * instead of a bot pumping its pitch up and down to stay airborne.
 *
 * Switches itself off when you are within 25 blocks of the target. /elytra stop cancels.
 */
public final class ElytraNav extends Module {
    public static double speed = 1.6;         // matches ElytraFly's default pace
    public static double cruise = 20;         // how far above the target to fly while still far away, to clear terrain

    private static ElytraNav instance;
    private static double tx, ty, tz;
    private static boolean hasTarget;
    private static UUID trackedUuid; // non-null while following a live player instead of a fixed point
    private int idle, lostTicks;

    public ElytraNav() { super("elytra_nav", "ElytraNav", Category.MOVEMENT); instance = this; }

    @Override public boolean persist() { return false; }

    private static void go(double x, double y, double z, String label) {
        tx = x; ty = y; tz = z; hasTarget = true;
        trackedUuid = null; // a plain coordinate / waypoint target cancels any player tracking
        Minecraft mc = Minecraft.getInstance();
        ImperialClient.notify(mc, "ElytraNav -> " + label);
        if (instance != null) { instance.setEnabled(false); instance.setEnabled(true); }
    }

    private static void trackPlayer(Player target) {
        go(target.getX(), target.getY(), target.getZ(), target.getName().getString() + " (following)");
        trackedUuid = target.getUUID(); // set after go(), which clears it
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommandManager.literal("elytra")
                        .then(ClientCommandManager.literal("stop").executes(ctx -> {
                            if (instance != null) instance.setEnabled(false);
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("goto")
                                .then(ClientCommandManager.argument("x", IntegerArgumentType.integer())
                                        .then(ClientCommandManager.argument("z", IntegerArgumentType.integer()).executes(ctx -> {
                                            Minecraft mc = Minecraft.getInstance();
                                            int x = IntegerArgumentType.getInteger(ctx, "x"), z = IntegerArgumentType.getInteger(ctx, "z");
                                            go(x, mc.player.getY(), z, x + ", " + z);
                                            return 1;
                                        })))
                                .then(ClientCommandManager.argument("player", StringArgumentType.word())
                                        .suggests((c, b) -> {
                                            Minecraft mc = Minecraft.getInstance();
                                            if (mc.level != null) for (var pl : mc.level.players()) if (pl != mc.player) b.suggest(pl.getName().getString());
                                            return b.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            Minecraft mc = Minecraft.getInstance();
                                            String n = StringArgumentType.getString(ctx, "player");
                                            Player found = null;
                                            for (Player pl : mc.level.players())
                                                if (pl != mc.player && pl.getName().getString().equalsIgnoreCase(n)) { found = pl; break; }
                                            if (found != null) { trackPlayer(found); return 1; }

                                            // not in render distance: fall back to their last shared position (/sharepos, or PosBeacon)
                                            TeamPos.Entry e = TeamPos.get(n);
                                            if (e == null) {
                                                ctx.getSource().sendFeedback(Component.literal(
                                                        "[IMPERIAL] " + n + " isn't in your render distance and hasn't shared a position - have them run /sharepos, or turn on their PosBeacon"));
                                                return 0;
                                            }
                                            String here = Waypoints.dimTag(mc);
                                            if (!here.equals(e.dim())) {
                                                ctx.getSource().sendFeedback(Component.literal(
                                                        "[IMPERIAL] " + n + "'s last shared position was in the " + e.dim() + ", you're in the " + here));
                                                return 0;
                                            }
                                            long ageSec = (mc.level.getGameTime() - e.gameTime()) / 20;
                                            go(e.x(), e.y(), e.z(), n + " (last shared " + ageSec + "s ago)");
                                            return 1;
                                        })))
                        .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                .suggests((c, b) -> { for (Waypoints.Wp w : Waypoints.all()) b.suggest(w.name()); return b.buildFuture(); })
                                .executes(ctx -> {
                                    Minecraft mc = Minecraft.getInstance();
                                    String n = StringArgumentType.getString(ctx, "name");
                                    Waypoints.Wp w = Waypoints.find(mc, n);
                                    if (w == null) {
                                        ctx.getSource().sendFeedback(Component.literal("[IMPERIAL] no waypoint named " + n + " in this dimension"));
                                        return 0;
                                    }
                                    go(w.x(), w.y(), w.z(), w.name());
                                    return 1;
                                }))));
    }

    @Override protected void onEnable(Minecraft mc) { idle = 0; lostTicks = 0; }

    @Override protected void onDisable(Minecraft mc) {
        trackedUuid = null;
        lostTicks = 0;
    }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (!hasTarget) { setEnabled(false); return; }

        if (trackedUuid != null) {
            Player live = null;
            for (Player o : mc.level.players()) if (o.getUUID().equals(trackedUuid)) { live = o; break; }
            if (live != null) {
                tx = live.getX(); ty = live.getY(); tz = live.getZ();
                lostTicks = 0;
            } else if (++lostTicks == 100) { // ~5s out of render distance: say so once, keep flying toward last known spot
                ImperialClient.notify(mc, "ElytraNav: lost sight of them, flying to their last known position");
            }
        }
        if (!p.isFallFlying()) {
            if (++idle > 60) { ImperialClient.notify(mc, "ElytraNav: not gliding, stopped"); setEnabled(false); }
            return;
        }
        idle = 0;

        double dx = tx - p.getX(), dz = tz - p.getZ();
        double horizDist = Math.sqrt(dx * dx + dz * dz);
        if (horizDist < 25 && Math.abs(p.getY() - ty) < 20) {
            ImperialClient.notify(mc, "ElytraNav: arrived");
            setEnabled(false);
            return;
        }

        // Fly above the target while still far out to clear terrain, then ease down to their real height on approach.
        double aimY = horizDist > 15 ? ty + cruise : ty;
        double dy = aimY - p.getY();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4) return;
        Vec3 dir = new Vec3(dx / len, dy / len, dz / len);
        p.setDeltaMovement(dir.scale(speed));

        // Face the direction you're actually flying, eased over a few ticks so it reads as one smooth line.
        float wantYaw = (float) Math.toDegrees(Math.atan2(-dir.x, dir.z));
        float wantPitch = (float) -Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, dir.y))));
        p.setYRot(p.getYRot() + Math.max(-15f, Math.min(15f, Mth.wrapDegrees(wantYaw - p.getYRot()))));
        p.setXRot(p.getXRot() + Math.max(-8f, Math.min(8f, Mth.wrapDegrees(wantPitch - p.getXRot()))));
    }
}
