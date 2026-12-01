package com.imperial.client.modules;

import com.imperial.client.Friends;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;

/**
 * The actual "break through a totem" combo. Finds the nearest enemy on its own every tick - you don't need to be
 * looking at them, same proximity-based targeting AutoCrystal/CombatBot already use - and when one's in range,
 * fires two real attacks back to back in the same tick: first with a mace (triggering MaceSmash's fake-fall
 * trick for the smash bonus), then an immediate swap to your best spear for a second hit before the tick ends.
 * The actual mechanic being used: Totem of Undying only ever saves you from the ONE killing blow it catches - if
 * a second lethal hit lands in that same tick before a replacement totem can be re-equipped, it still finishes
 * them. That's a real, known timing combo, not something unique to this client.
 *
 * Honest limits, worth knowing before you rely on this:
 *  1. The second swing in the same tick does NOT get full attack-cooldown damage - Minecraft's own attack-speed
 *     system scales melee damage down the faster you swing, nothing here bypasses that. The real burst comes from
 *     MaceSmash's fall-damage bonus on the first hit, not from the second swing hitting "full strength."
 *  2. This is not a guaranteed kill through every totem regardless of their armor/absorption - it's the fastest
 *     legitimate combo the game's own mechanics allow, not a 100% promise.
 *  3. Needs a mace AND a spear somewhere in your hotbar at the same time to do anything; if either is missing it
 *     just does nothing that tick instead of attacking with the wrong weapon.
 *  4. Puts your originally-selected slot back right after, so it doesn't leave you stuck on a combat item.
 */
public final class TotemBreak extends Module {
    public static double range = 4.0;
    public static int cooldownTicks = 10; // don't re-fire on the same target every single tick once it's gone off

    private int cooldown;

    public TotemBreak() { super("totem_break", "TotemBreak", Category.COMBAT); }
    @Override public boolean persist() { return false; }

    @Override public void onTick(Minecraft mc) {
        var p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null) return;
        if (cooldown > 0) { cooldown--; return; }

        Player target = null;
        double bestD = range * range;
        for (Player o : mc.level.players()) {
            if (o == p || o.isSpectator() || !o.isAlive() || Friends.isFriend(o)) continue;
            double d = p.distanceToSqr(o);
            if (d < bestD) { bestD = d; target = o; }
        }
        if (target == null) return;

        int maceSlot = -1, spearSlot = -1, bestSpearTier = -1;
        int originalSlot = p.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            var item = p.getInventory().getItem(i);
            if (item.is(Items.MACE)) maceSlot = i;
            int t = AutoSpear.tier(item);
            if (t > bestSpearTier) { bestSpearTier = t; spearSlot = i; }
        }
        if (maceSlot == -1 || spearSlot == -1) return; // need both in the hotbar to run the combo at all

        var conn = mc.getConnection();

        // hit 1: mace, with MaceSmash's fake-fall trick for the smash bonus
        p.getInventory().setSelectedSlot(maceSlot);
        conn.send(new ServerboundSetCarriedItemPacket(maceSlot));
        MaceSmash.trigger(mc);
        mc.gameMode.attack(p, target);
        p.swing(InteractionHand.MAIN_HAND);

        // hit 2: spear, same tick, immediately after
        p.getInventory().setSelectedSlot(spearSlot);
        conn.send(new ServerboundSetCarriedItemPacket(spearSlot));
        mc.gameMode.attack(p, target);
        p.swing(InteractionHand.MAIN_HAND);

        // back to whatever you really had selected
        p.getInventory().setSelectedSlot(originalSlot);
        conn.send(new ServerboundSetCarriedItemPacket(originalSlot));

        cooldown = cooldownTicks;
    }
}
