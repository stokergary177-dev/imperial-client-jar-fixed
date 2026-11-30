package com.imperial.client.modules;

import com.imperial.client.ImperialClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.Map;

/**
 * Highlights chunks that have barely been visited by anyone: vanilla tracks how long a chunk has had a player
 * standing in it (its "inhabited time"), and a chunk with a very low value has likely never been explored. This
 * is a base/stash finder in its own right: new terrain means no one has grabbed what's there yet.
 * A chunk flashes bright the moment you load it with low inhabited time, then fades to a marker as it ages.
 */
public final class NewChunks extends Module {
    public static long threshold = 1200; // ticks (60s of someone standing in it); below this counts as "new"

    private final Map<Long, Integer> seen = new HashMap<>(); // chunk key -> ticks since first seen
    private int ticks;

    public NewChunks() { super("new_chunks", "NewChunks", Category.WORLD); }

    @Override protected void onDisable(Minecraft mc) { seen.clear(); }

    @Override public void onTick(Minecraft mc) {
        if (ticks++ % 10 != 0) return;
        int px = mc.player.chunkPosition().x, pz = mc.player.chunkPosition().z;
        int r = Math.min(mc.options.getEffectiveRenderDistance(), 16);
        for (int cx = px - r; cx <= px + r; cx++)
            for (int cz = pz - r; cz <= pz + r; cz++) {
                long key = ChunkPos.asLong(cx, cz);
                if (seen.containsKey(key)) continue;
                var c = mc.level.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
                if (c instanceof LevelChunk lc && lc.getInhabitedTime() < threshold) seen.put(key, 0);
            }
        seen.replaceAll((k, v) -> v + 10);
        seen.values().removeIf(v -> v > 6000); // forget after 5 minutes so the HUD list doesn't grow forever
    }

    @Override public void onHud(GuiGraphics g, Minecraft mc, float delta) {
        if (seen.isEmpty()) return;
        int right = ImperialClient.PROJECTOR.width() - 4, y = 10;
        String header = "NEW CHUNKS (" + seen.size() + ")";
        g.drawString(mc.font, header, right - mc.font.width(header), y, 0xFF7CFFB5, true);
    }
}
