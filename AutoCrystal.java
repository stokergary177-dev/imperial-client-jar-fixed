package com.imperial.client.modules;

import com.imperial.client.Friends;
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
 * Hold crystals in a hand or in the hotbar (auto-swap).
 */
public final class AutoCrystal extends Module {
    public static int delay = 0;               // ticks between cycles; 0 = every tick
    public static double breakRange = 4.0;
    public static double placeRange = 4.5;
    public static double maxSelfDamage = 12;
    public static boolean onlyNearPlayers = false; // true = only when an enemy player is within 8 blocks of the crystal
    public static boolean autoSwap = true;

    private int cooldown, previousSlot = -1;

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

    private static boolean safe(Minecraft mc, Vec3 c) {
        var p = mc.player;
        double dmg = selfDamage(mc, c);
        if (dmg > maxSelfDamage || dmg >= p.getHealth() + p.getAbsorptionAmount() - 1.0) return false;
        for (Player o : mc.level.players())
            if (o != p && Friends.isFriend(o) && o.position().distanceToSqr(c) < 49) return false;
        if (onlyNearPlayers) {
            boolean enemy = false;
            for (Player o : mc.level.players())
                if (o != p && !o.isSpectator() && !Friends.isFriend(o) && o.position().distanceToSqr(c) < 64) { enemy = true; break; }
            if (!enemy) return false;
        }
        return true;
    }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null || p.isDeadOrDying()) return;
        if (cooldown-- > 0) return;
        cooldown = Math.max(0, delay);

        // 1. break every crystal in range
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof EndCrystal) || p.distanceTo(e) > breakRange) continue;
            if (!safe(mc, e.position())) continue;
            mc.gameMode.attack(p, e);
            p.swing(InteractionHand.MAIN_HAND);
        }

        // 2. place a crystal on the obsidian / bedrock you are looking at
        if (!(mc.hitResult instanceof BlockHitResult hit)) return;
        BlockPos pos = hit.getBlockPos();
        var state = mc.level.getBlockState(pos);
        if (!(state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))) return;
        if (!mc.level.getBlockState(pos.above()).isAir() || !mc.level.getBlockState(pos.above(2)).isAir()) return;
        Vec3 c = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        if (p.getEyePosition().distanceToSqr(c) > placeRange * placeRange) return;
        AABB space = new AABB(pos.getX(), pos.getY() + 1, pos.getZ(), pos.getX() + 1, pos.getY() + 3, pos.getZ() + 1);
        if (!mc.level.getEntities((Entity) null, space).isEmpty()) return;
        if (!safe(mc, c)) return;

        InteractionHand hand;
        if (p.getOffhandItem().is(Items.END_CRYSTAL)) hand = InteractionHand.OFF_HAND;
        else if (p.getMainHandItem().is(Items.END_CRYSTAL)) hand = InteractionHand.MAIN_HAND;
        else if (autoSwap) {
            int slot = -1;
            for (int i = 0; i < 9 && slot == -1; i++) if (p.getInventory().getItem(i).is(Items.END_CRYSTAL)) slot = i;
            if (slot == -1) return;
            if (previousSlot == -1) previousSlot = p.getInventory().getSelectedSlot();
            p.getInventory().setSelectedSlot(slot);
            hand = InteractionHand.MAIN_HAND;
        } else return;
        mc.gameMode.useItemOn(p, hand, new BlockHitResult(c, Direction.UP, pos, false));
        p.swing(hand);
    }
}
