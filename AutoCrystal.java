package com.imperial.client.modules;

import com.imperial.client.Friends;
import com.imperial.client.ImperialClient;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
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
 * Two safety checks stop it from killing you or your friends:
 *  - it estimates the blast damage YOU would take (worst case, no wall cover) and does nothing if that is above
 *    your "max self damage" setting or would drop you to under 1 hp;
 *  - it does nothing if a friend (see /imperial friend add) is within 7 blocks of the crystal.
 * Hold crystals in a hand or in the hotbar (auto-swap). If it is not placing, it tells you why in chat every
 * few seconds instead of doing nothing silently: aim at the obsidian/bedrock face, not at the crystal spot itself.
 */
public final class AutoCrystal extends Module {
    public static int delay = 0;               // ticks between cycles; 0 = every tick
    public static double breakRange = 4.0;
    public static double placeRange = 4.5;
    public static double maxSelfDamage = 12;
    public static boolean onlyNearPlayers = false; // true = only when an enemy player is within 8 blocks of the crystal
    public static boolean autoSwap = true;

    private static final int NOTIFY_EVERY = 60; // ~3 seconds

    private int cooldown, previousSlot = -1, sinceNotify;

    public AutoCrystal() { super("auto_crystal", "AutoCrystal", Category.COMBAT); }

    @Override public boolean persist() { return false; }

    @Override protected void onDisable(Minecraft mc) {
        if (mc != null && mc.player != null && previousSlot != -1) mc.player.getInventory().setSelectedSlot(previousSlot);
        previousSlot = -1;
    }

    /** Estimated damage to you from a crystal explosion at {@code c}: worst case (full exposure), hard difficulty, armor only. */
    private static double selfDamage(Minecraft mc, Vec3 c) {
        var p = mc.player;
        double dist = p.position().distanceTo(c);
        if (dist >= 12) return 0;
        double impact = 1.0 - dist / 12.0;
        double raw = ((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0) * 1.5;
        double armor = p.getArmorValue();
        double toughness = p.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        double f = Math.max(armor * 0.2, Math.min(20.0, armor - raw / (2.0 + toughness / 4.0)));
        return raw * (1.0 - f / 25.0);
    }

    /** null = safe to place/break here; otherwise the reason it was blocked. */
    private static String unsafeReason(Minecraft mc, Vec3 c) {
        var p = mc.player;
        double dmg = selfDamage(mc, c);
        if (dmg > maxSelfDamage) return String.format(java.util.Locale.ROOT,
                "would deal you ~%.0f dmg (limit %.0f) - raise \"AutoCrystal max self dmg\" in Settings or get better armor", dmg, maxSelfDamage);
        if (dmg >= p.getHealth() + p.getAbsorptionAmount() - 1.0) return "would leave you under 1 hp";
        for (Player o : mc.level.players())
            if (o != p && Friends.isFriend(o) && o.position().distanceToSqr(c) < 49) return "a friend is within 7 blocks of it";
        if (onlyNearPlayers) {
            boolean enemy = false;
            for (Player o : mc.level.players())
                if (o != p && !o.isSpectator() && !Friends.isFriend(o) && o.position().distanceToSqr(c) < 64) { enemy = true; break; }
            if (!enemy) return "\"only near players\" is on and no enemy is within 8 blocks";
        }
        return null;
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
            mc.gameMode.attack(p, e);
            p.swing(InteractionHand.MAIN_HAND);
        }

        // 2. place a crystal on the obsidian / bedrock you are looking at
        if (!(mc.hitResult instanceof BlockHitResult hit)) { note(mc, "not looking at a block"); return; }
        BlockPos pos = hit.getBlockPos();
        var state = mc.level.getBlockState(pos);
        if (!(state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))) { note(mc, "aim at obsidian or bedrock, not at " + state.getBlock().getName().getString()); return; }
        if (!mc.level.getBlockState(pos.above()).isAir() || !mc.level.getBlockState(pos.above(2)).isAir()) { note(mc, "no 2 blocks of air above the block you're aiming at"); return; }
        Vec3 c = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        if (p.getEyePosition().distanceToSqr(c) > placeRange * placeRange) { note(mc, "out of place range, get closer"); return; }
        AABB space = new AABB(pos.getX(), pos.getY() + 1, pos.getZ(), pos.getX() + 1, pos.getY() + 3, pos.getZ() + 1);
        if (!mc.level.getEntities((Entity) null, space).isEmpty()) { note(mc, "something is already standing in that space"); return; }
        String why = unsafeReason(mc, c);
        if (why != null) { note(mc, why); return; }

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
        mc.gameMode.useItemOn(p, hand, new BlockHitResult(c, Direction.UP, pos, false));
        p.swing(hand);
        note(mc, null);
    }
}
