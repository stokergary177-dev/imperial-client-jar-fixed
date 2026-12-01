package com.imperial.client.modules;

import com.imperial.client.Friends;
import com.imperial.client.ImperialClient;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Crystal aura. Every tick it (1) breaks every end crystal in range and (2) places a new crystal on the
 * obsidian or bedrock block you are looking at, so you can spam crystals wherever you aim.
 * No self-damage check: it places and breaks regardless of what it would do to your own health, same as Meteor's
 * CrystalAura, so pair it with AutoTotem / AutoGapple / Panic (already in this client) to stay alive, or watch your
 * own hp. The only guard left is friends: it does nothing if a friend (see /imperial friend add) is within 7
 * blocks of the crystal, since that one protects other people on your server, not you.
 * Hold crystals in a hand or in the hotbar (auto-swap). If it is not placing, it tells you why in chat every
 * few seconds instead of doing nothing silently: aim at the obsidian/bedrock face, not at the crystal spot itself.
 * Every place/break now reports a real look angle at the target spot to the server for that one action, then
 * snaps straight back to your true rotation on the next packet (see Rotations.java) - your camera never moves,
 * it just keeps a legitimate-looking rotation on record in case anything ever validates facing.
 */
public final class AutoCrystal extends Module {
    public static int delay = 0;               // ticks between cycles; 0 = every tick
    public static double breakRange = 4.5;
    public static double placeRange = 4.5;
    public static double targetRange = 6.0;     // how far away an enemy can be before it looks for a crystal spot near them
    public static boolean autoTarget = true;    // true = find a valid block near the nearest enemy itself; false = only where you aim
    public static boolean onlyNearPlayers = false; // (manual-aim mode only) true = only when an enemy player is within 8 blocks of the crystal
    public static boolean autoSwap = true;

    private static final int NOTIFY_EVERY = 60; // ~3 seconds

    private int cooldown, previousSlot = -1, sinceNotify;
    private static AutoCrystal instance;

    public AutoCrystal() { super("auto_crystal", "AutoCrystal", Category.COMBAT); instance = this; }

    /** True while AutoCrystal is on. Velocity checks this so anti-knockback engages automatically while you're crystalling. */
    public static boolean active() { return instance != null && instance.isEnabled(); }

    @Override public boolean persist() { return false; }

    @Override protected void onDisable(Minecraft mc) {
        if (mc != null && mc.player != null && previousSlot != -1) mc.player.getInventory().setSelectedSlot(previousSlot);
        previousSlot = -1;
    }

    /** null = okay to place/break here; otherwise the reason it was blocked. Friends only: no self-damage check. */
    private static String unsafeReason(Minecraft mc, Vec3 c) {
        var p = mc.player;
        for (Player o : mc.level.players())
            if (o != p && Friends.isFriend(o) && o.position().distanceToSqr(c) < 49) return "a friend is within 7 blocks of it";
        if (!autoTarget && onlyNearPlayers) {
            boolean enemy = false;
            for (Player o : mc.level.players())
                if (o != p && !o.isSpectator() && !Friends.isFriend(o) && o.position().distanceToSqr(c) < 64) { enemy = true; break; }
            if (!enemy) return "\"only near players\" is on and no enemy is within 8 blocks";
        }
        return null;
    }

    private static boolean clearAbove(Minecraft mc, BlockPos pos) {
        return mc.level.getBlockState(pos.above()).isAir() && mc.level.getBlockState(pos.above(2)).isAir();
    }

    private static boolean spaceClear(Minecraft mc, BlockPos pos) {
        AABB space = new AABB(pos.getX(), pos.getY() + 1, pos.getZ(), pos.getX() + 1, pos.getY() + 3, pos.getZ() + 1);
        return mc.level.getEntities((Entity) null, space).isEmpty();
    }

    /**
     * Finds the nearest non-friend player within targetRange and the best obsidian/bedrock block near them
     * (closest to their body, so the explosion does the most damage) that you can reach from where you are
     * standing right now, with no need to aim your crosshair at it. Returns null if nothing qualifies.
     */
    private static BlockPos findAutoSpot(Minecraft mc) {
        var p = mc.player;
        Player target = null;
        double bestD = targetRange * targetRange;
        for (Player o : mc.level.players()) {
            if (o == p || o.isSpectator() || !o.isAlive() || Friends.isFriend(o)) continue;
            double d = p.distanceToSqr(o);
            if (d < bestD) { bestD = d; target = o; }
        }
        if (target == null) return null;

        BlockPos tp = target.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = -1; dy <= 2; dy++)
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos bp = tp.offset(dx, dy, dz);
                    var state = mc.level.getBlockState(bp);
                    if (!(state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))) continue;
                    if (!clearAbove(mc, bp) || !spaceClear(mc, bp)) continue;
                    Vec3 c = new Vec3(bp.getX() + 0.5, bp.getY() + 1.0, bp.getZ() + 0.5);
                    if (p.getEyePosition().distanceToSqr(c) > placeRange * placeRange) continue;
                    if (unsafeReason(mc, c) != null) continue;
                    double dist = target.position().distanceToSqr(c);
                    if (dist < bestDist) { bestDist = dist; best = bp; }
                }
        return best;
    }

    private void note(Minecraft mc, String reason) {
        if (reason == null) { sinceNotify = 0; return; }
        if (++sinceNotify >= NOTIFY_EVERY) {
            sinceNotify = 0;
            if (mc.player != null) mc.player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("\u00a75[IMPERIAL] \u00a7fAutoCrystal: not placing - " + reason), false);
        }
    }

    @Override public void onTick(Minecraft mc) {
        try {
            tick(mc);
            crashed = false;
        } catch (Throwable t) {
            // If anything above throws, this stops it from ever being silent: it tells you the real error
            // instead of just doing nothing, and stops it from possibly breaking other modules' ticks too.
            if (!crashed || ++sinceNotify >= NOTIFY_EVERY) {
                sinceNotify = 0;
                crashed = true;
                ImperialClient.notify(mc, "AutoCrystal error: " + t);
            }
        }
    }

    private boolean crashed;

    private void tick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null) return;
        if (p.isDeadOrDying()) { note(mc, "you are dead"); return; }
        if (cooldown-- > 0) return;
        cooldown = Math.max(0, delay);

        // 1. break every crystal in range
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof EndCrystal) || p.distanceTo(e) > breakRange) continue;
            if (unsafeReason(mc, e.position()) != null) continue;
            Vec3 ePos = e.position();
            Rotations.silently(mc, ePos.x, ePos.y, ePos.z, () -> {
                mc.gameMode.attack(p, e);
                p.swing(InteractionHand.MAIN_HAND);
            });
        }

        // 2. find where to place: auto-target scans near the nearest enemy, manual mode uses your crosshair
        BlockPos pos;
        if (autoTarget) {
            pos = findAutoSpot(mc);
            if (pos == null) { note(mc, "no enemy with a clear obsidian/bedrock spot within range"); return; }
        } else {
            if (!(mc.hitResult instanceof BlockHitResult hit)) { note(mc, "not looking at a block"); return; }
            pos = hit.getBlockPos();
            var state = mc.level.getBlockState(pos);
            if (!(state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))) { note(mc, "aim at obsidian or bedrock, not at " + state.getBlock().getName().getString()); return; }
            if (!clearAbove(mc, pos)) { note(mc, "no 2 blocks of air above the block you're aiming at"); return; }
            Vec3 c0 = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
            if (p.getEyePosition().distanceToSqr(c0) > placeRange * placeRange) { note(mc, "out of place range, get closer"); return; }
            if (!spaceClear(mc, pos)) { note(mc, "something is already standing in that space"); return; }
            String why = unsafeReason(mc, c0);
            if (why != null) { note(mc, why); return; }
        }
        Vec3 c = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);

        InteractionHand hand;
        if (p.getOffhandItem().is(Items.END_CRYSTAL)) hand = InteractionHand.OFF_HAND;
        else if (p.getMainHandItem().is(Items.END_CRYSTAL)) hand = InteractionHand.MAIN_HAND;
        else if (autoSwap) {
            int slot = -1;
            for (int i = 0; i < 9 && slot == -1; i++) if (p.getInventory().getItem(i).is(Items.END_CRYSTAL)) slot = i;
            if (slot == -1) { note(mc, "no end crystals in your hotbar or hands"); return; }
            if (previousSlot == -1) previousSlot = p.getInventory().getSelectedSlot();
            p.getInventory().setSelectedSlot(slot);
            hand = InteractionHand.MAIN_HAND;
        } else { note(mc, "not holding an end crystal and auto-swap is off"); return; }
        InteractionHand finalHand = hand;
        Rotations.silently(mc, c.x, c.y, c.z, () -> {
            mc.gameMode.useItemOn(p, finalHand, new BlockHitResult(c, Direction.UP, pos, false));
            p.swing(finalHand);
        });
        note(mc, null);
    }
}
