package com.imperial.client.modules;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Places blocks every tick while you hold right-click, instead of vanilla's small delay between placements.
 * Works the same way Scaffold does (which you've already confirmed works): it just calls useItemOn on whatever
 * block your crosshair is on, every tick, with no extra delay of its own.
 */
public final class FastPlace extends Module {
    public FastPlace() { super("fast_place", "FastPlace", Category.PLAYER); }
    @Override public boolean persist() { return false; }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (mc.screen != null || mc.gameMode == null || !mc.options.keyUse.isDown()) return;
        if (!(p.getMainHandItem().getItem() instanceof BlockItem) && !(p.getOffhandItem().getItem() instanceof BlockItem)) return;
        if (!(mc.hitResult instanceof BlockHitResult hit)) return;
        InteractionHand hand = p.getMainHandItem().getItem() instanceof BlockItem ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        mc.gameMode.useItemOn(p, hand, hit);
        p.swing(hand);
    }
}
