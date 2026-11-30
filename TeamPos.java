package com.imperial.client.modules;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Lets your team find each other no matter how far apart you are. Render distance means your client never learns
 * someone's position once they're out of range, no packet trick changes that, so instead everyone broadcasts
 * their own position in chat (a short tag line, visible to everyone on the server, including non-modded
 * players) and every Imperial client quietly parses and remembers whatever it sees. /elytra goto <name> falls
 * back to this when that person isn't currently in your render distance.
 *
 * /sharepos sends your position once. The PosBeacon module sends it automatically on an interval (30s default)
 * while it's on, so your team always has a reasonably fresh fix on you without anyone needing to remember.
 */
public final class TeamPos {
    private TeamPos() {}

    private static final String TAG = "#IMPPOS#";
    public record Entry(double x, double y, double z, String dim, long gameTime) {}
    private static final Map<String, Entry> LAST = new HashMap<>();

    public static Entry get(String name) {
        for (var e : LAST.entrySet()) if (e.getKey().equalsIgnoreCase(name)) return e.getValue();
        return null;
    }

    public static void broadcast(Minecraft mc) {
        var p = mc.player;
        if (p == null || mc.getConnection() == null) return;
        String dim = Waypoints.dimTag(mc);
        String msg = TAG + p.getName().getString() + "#" + p.getX() + "#" + p.getY() + "#" + p.getZ() + "#" + dim;
        mc.getConnection().sendChat(msg);
    }

    public static void register() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            try {
                String text = message.getString();
                int i = text.indexOf(TAG);
                if (i < 0) return;
                String[] f = text.substring(i + TAG.length()).split("#");
                if (f.length < 5) return;
                Minecraft mc = Minecraft.getInstance();
                long now = mc.level != null ? mc.level.getGameTime() : 0;
                LAST.put(f[0], new Entry(Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), f[4], now));
            } catch (Exception ignored) {
                // a chat line that happens to contain the tag text but doesn't parse cleanly; ignore it, don't crash chat
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommandManager.literal("sharepos").executes(ctx -> {
                    broadcast(Minecraft.getInstance());
                    ctx.getSource().sendFeedback(Component.literal("[IMPERIAL] shared your position in chat"));
                    return 1;
                })));
    }

    /** Broadcasts your position automatically every few seconds, so your team can always find you with /elytra goto. */
    public static final class PosBeacon extends Module {
        public static int intervalTicks = 600; // 30s
        private int t;
        public PosBeacon() { super("pos_beacon", "PosBeacon", Category.PLAYER); }
        @Override public boolean persist() { return false; }
        @Override protected void onEnable(Minecraft mc) { t = intervalTicks; } // share immediately on toggle-on
        @Override public void onTick(Minecraft mc) {
            if (++t >= intervalTicks) { t = 0; broadcast(mc); }
        }
    }
}
