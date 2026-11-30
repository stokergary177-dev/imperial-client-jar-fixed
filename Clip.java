package com.imperial.client.modules;

import com.imperial.client.ImperialClient;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.phys.Vec3;

/**
 * Clip (teleport) through walls, floors and trap roofs, up to 21 blocks.
 *  /vclip <blocks>  straight up (negative = down)       /hclip <blocks>  forward where you look
 *  ClipUp / ClipDown modules (give them a key): jump to the first open 2-block gap above / below you, past whatever
 *  is enclosing you. They switch themselves off right after, so one key press = one clip.
 * The move goes out as up to 5 packets so the server's per-tick move limit lets it through. You need free space at the
 * target or the server will pull you back.
 */
public final class Clip {
    private Clip() {}

    private static final double[] LIMITS = {9.5, 13.5, 16.5, 19.0, 21.0};
    private static final int MAX = 21;

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            dispatcher.register(ClientCommandManager.literal("vclip")
                    .then(ClientCommandManager.argument("blocks", DoubleArgumentType.doubleArg(-MAX, MAX)).executes(ctx -> {
                        teleport(Minecraft.getInstance(), 0, DoubleArgumentType.getDouble(ctx, "blocks"), 0);
                        return 1;
                    })));
            dispatcher.register(ClientCommandManager.literal("hclip")
                    .then(ClientCommandManager.argument("blocks", DoubleArgumentType.doubleArg(-MAX, MAX)).executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        double d = DoubleArgumentType.getDouble(ctx, "blocks");
                        double yaw = Math.toRadians(mc.player.getYRot());
                        teleport(mc, -Math.sin(yaw) * d, 0, Math.cos(yaw) * d);
                        return 1;
                    })));
        });
    }

    public static boolean teleport(Minecraft mc, double dx, double dy, double dz) {
        var p = mc.player;
        var conn = mc.getConnection();
        if (p == null || conn == null) return false;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 0.01) return false;
        double x = p.getX(), y = p.getY(), z = p.getZ();
        for (double limit : LIMITS) {
            double reach = Math.min(dist, limit);
            double f = reach / dist;
            conn.send(new ServerboundMovePlayerPacket.Pos(x + dx * f, y + dy * f, z + dz * f, false, p.horizontalCollision));
            if (reach >= dist) break;
        }
        p.setPos(x + dx, y + dy, z + dz);
        p.setDeltaMovement(Vec3.ZERO);
        ImperialClient.notify(mc, "Clipped " + Math.round(dist * 10) / 10.0 + " blocks");
        return true;
    }

    private static boolean solid(Minecraft mc, BlockPos c) {
        return !mc.level.getBlockState(c).getCollisionShape(mc.level, c).isEmpty();
    }

    /** A cell you can stand in: no collision and no water/lava. */
    private static boolean open(Minecraft mc, BlockPos c) {
        return !solid(mc, c) && mc.level.getFluidState(c).isEmpty();
    }

    /**
     * Clip to real open space past whatever is around you, even through a trap built from several separate
     * walls with thin air gaps between them. A single open 2-block cell right after a wall isn't trusted on its
     * own, since that's exactly what a gap between two layers looks like; it needs {@code CONFIRM} clear cells
     * in a row before it commits, which a thin between-layer pocket won't have. dir = +1 up, -1 down.
     */
    public static void smart(Minecraft mc, int dir) {
        if (mc.player == null) return;
        BlockPos base = mc.player.blockPosition();
        final int CONFIRM = 10;
        boolean sawSolid = false; // haven't reached the first wall yet
        int openRun = 0, runStart = -1;
        for (int dy = 1; dy <= MAX; dy++) {
            BlockPos feet = dir > 0 ? base.above(dy) : base.below(dy);
            BlockPos head = feet.above();
            boolean cellOpen = open(mc, feet) && open(mc, head);
            if (!cellOpen) { sawSolid = true; openRun = 0; runStart = -1; continue; }
            if (!sawSolid) continue;
            if (openRun == 0) runStart = dy;
            if (++openRun >= CONFIRM) {
                BlockPos land = dir > 0 ? base.above(runStart) : base.below(runStart);
                teleport(mc, 0, land.getY() - base.getY(), 0);
                return;
            }
        }
        ImperialClient.notify(mc, "Clip " + (dir > 0 ? "up" : "down") + ": no confirmed clear space within " + MAX + " blocks");
    }

    public static final class ClipUp extends Module {
        public ClipUp() { super("clip_up", "ClipUp", Category.MOVEMENT); }
        @Override public boolean persist() { return false; }
        @Override protected void onEnable(Minecraft mc) { if (mc.player != null) smart(mc, 1); setEnabled(false); }
    }

    public static final class ClipDown extends Module {
        public ClipDown() { super("clip_down", "ClipDown", Category.MOVEMENT); }
        @Override public boolean persist() { return false; }
        @Override protected void onEnable(Minecraft mc) { if (mc.player != null) smart(mc, -1); setEnabled(false); }
    }
}
