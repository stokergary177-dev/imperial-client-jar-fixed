package com.imperial.client.modules;

import com.imperial.client.Friends;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Places obsidian next to the nearest enemy even with nothing solid nearby to click against, so AutoCrystal
 * always has a spot to work with. Ticks right before AutoCrystal in the module list, so a spot placed this
 * tick is already there for AutoCrystal's scan the same tick.
 *
 * How it works: the game normally only lets you place next to a block you can actually click, because your
 * own client won't let you aim at empty air and place. This sends the placement as if you clicked the face of
 * a block that isn't really there. The server mostly checks "is the target cell free and in reach," not
 * "does the block you claim to have clicked exist," so a server that skips that check accepts it. A server
 * with real anti-cheat almost certainly has a floating-block check specifically for this and will reject or
 * flag it; plain vanilla and lightly-moderated servers generally will not.
 *
 * Only places once per target: if they already have a real obsidian/bedrock block nearby (including one this
 * module placed a moment ago), it leaves it alone instead of spamming more.
 */
public final class AirPlace extends Module {
    public static double targetRange = 6.0;

    private int previousSlot = -1;
    private static AirPlace instance;

    public AirPlace() { super("air_place", "AirPlace", Category.COMBAT); instance = this; }
    @Override public boolean persist() { return false; }

    /** True while AirPlace is on. Velocity checks this so anti-knockback engages automatically while you're setting up a crystal spot. */
    public static boolean active() { return instance != null && instance.isEnabled(); }

    @Override protected void onDisable(Minecraft mc) {
        if (mc != null && mc.player != null && previousSlot != -1) mc.player.getInventory().setSelectedSlot(previousSlot);
        previousSlot = -1;
    }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null || p.isDeadOrDying()) return;

        Player target = null;
        double bestD = targetRange * targetRange;
        for (Player o : mc.level.players()) {
            if (o == p || o.isSpectator() || !o.isAlive() || Friends.isFriend(o)) continue;
            double d = p.distanceToSqr(o);
            if (d < bestD) { bestD = d; target = o; }
        }
        if (target == null) return;

        BlockPos tp = target.blockPosition();
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = -1; dy <= 2; dy++)
                for (int dz = -2; dz <= 2; dz++) {
                    var st = mc.level.getBlockState(tp.offset(dx, dy, dz));
                    if (st.is(Blocks.OBSIDIAN) || st.is(Blocks.BEDROCK)) return; // already has a spot, don't place more
                }

        BlockPos best = null;
        for (BlockPos cand : new BlockPos[]{tp, tp.north(), tp.south(), tp.east(), tp.west(), tp.above()}) {
            if (!mc.level.getBlockState(cand).canBeReplaced()) continue;
            if (!mc.level.getBlockState(cand.above()).isAir()) continue;
            Vec3 c = new Vec3(cand.getX() + 0.5, cand.getY() + 0.5, cand.getZ() + 0.5);
            if (p.getEyePosition().distanceToSqr(c) > 4.5 * 4.5) continue;
            AABB space = new AABB(cand.getX(), cand.getY() + 1, cand.getZ(), cand.getX() + 1, cand.getY() + 3, cand.getZ() + 1);
            if (!mc.level.getEntities((Entity) null, space).isEmpty()) continue;
            best = cand;
            break;
        }
        if (best == null) return;

        InteractionHand hand;
        if (p.getOffhandItem().is(Items.OBSIDIAN)) hand = InteractionHand.OFF_HAND;
        else if (p.getMainHandItem().is(Items.OBSIDIAN)) hand = InteractionHand.MAIN_HAND;
        else {
            int slot = -1;
            for (int i = 0; i < 9 && slot == -1; i++) if (p.getInventory().getItem(i).is(Items.OBSIDIAN)) slot = i;
            if (slot == -1) return; // no obsidian on you; silent, same as AutoCrystal's own "no crystals" case did before feedback existed
            if (previousSlot == -1) previousSlot = p.getInventory().getSelectedSlot();
            p.getInventory().setSelectedSlot(slot);
            hand = InteractionHand.MAIN_HAND;
        }
        // Claim we clicked the top face of the block below the target cell, even though nothing solid is really there.
        BlockPos fakeClicked = best.below();
        Vec3 loc = new Vec3(best.getX() + 0.5, best.getY(), best.getZ() + 0.5);
        mc.gameMode.useItemOn(p, hand, new BlockHitResult(loc, Direction.UP, fakeClicked, false));
        p.swing(hand);
    }
}
