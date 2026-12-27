package com.imperial.client.modules;

import com.imperial.client.ImperialClient;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.class_1923;
import net.minecraft.class_2338;
import net.minecraft.class_2561;
import net.minecraft.class_2586;
import net.minecraft.class_2587;
import net.minecraft.class_2589;
import net.minecraft.class_2595;
import net.minecraft.class_2601;
import net.minecraft.class_2609;
import net.minecraft.class_2611;
import net.minecraft.class_2614;
import net.minecraft.class_2625;
import net.minecraft.class_2627;
import net.minecraft.class_2636;
import net.minecraft.class_2680;
import net.minecraft.class_2791;
import net.minecraft.class_2806;
import net.minecraft.class_2818;
import net.minecraft.class_2826;
import net.minecraft.class_310;
import net.minecraft.class_332;
import net.minecraft.class_3719;
import net.minecraft.class_3722;
import net.minecraft.class_638;
import net.minecraft.class_7716;
import net.minecraft.class_7923;
import net.minecraft.class_8172;
import net.minecraft.class_8887;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * StashHound (module id stays "base_finder", so your keybind and saved on/off state carry over).
 *
 * How it finds things, and why it beats a poll-the-nearby-chunks finder:
 *  - Event driven. Every chunk the server sends is queued the moment it loads (Fabric chunk-load event), so nothing
 *    is missed while you elytra past at 200 blocks a second. There is no 24-chunk cap: it uses everything the
 *    server gives you. A slow sweep every few seconds is only a safety net.
 *  - Time budgeted. Scanning stops after a fixed slice of each tick (default 2.5 ms, /stash set budget <tenths of ms>),
 *    and a whole 24-section chunk is skipped in microseconds when its palette holds nothing interesting.
 *  - Scores what matters. Block entities are read straight from the chunk (chests, barrels, shulkers, ender chests,
 *    hoppers, furnaces, droppers, crafters...), shulkers count the most. Player-only blocks (concrete, glazed
 *    terracotta, redstone parts, beacons, netherite blocks...) add a smaller base score.
 *  - Ignores natural loot. Dungeon chests (next to a spawner), ancient cities, bastions, villages, trial chambers,
 *    strongholds, fortresses and end cities each get a per-chunk allowance that is subtracted before scoring.
 *  - Merges chunks into one stash. Neighbouring chunks (gaps of up to 2 chunks) become a single cluster with a real
 *    centroid (x, y, z) and a breakdown, so a stash that spans a dozen chunks is one entry, not twelve.
 *  - Remembers. Results are kept after chunks unload and saved per server and dimension, so a long flight builds a
 *    map you keep. Clustering runs on a background thread.
 *
 * Commands: /stash, /stash list [n], /stash wp <n>, /stash export, /stash clear, /stash set <name> <value>
 *   set names: minstash, minbase, alert, list, budget, blocks (0/1), markers (0/1), sort (0 best, 1 nearest)
 *
 * Needs nothing else: this one file replaces BaseFinder.java.
 */
public final class BaseFinder extends Module {
    // ---- settings (change in game with /stash set) ----
    public static int minStash = 40;     // container score a cluster needs to be listed as a STASH (chest 4, shulker 12)
    public static int minBase = 150;     // block score a cluster needs to be listed as a BASE
    public static int alert = 80;        // announce new clusters at or above this total score
    public static int listSize = 8;      // lines on the HUD
    public static int budget = 25;       // scan time per tick in tenths of a millisecond
    public static boolean blocks = true; // also score player-made blocks
    public static boolean markers = true;
    public static boolean sortNearest = false;

    // ---- scoring ----
    private static final int K_CHEST = 0, K_SHULKER = 1, K_ENDER = 2, K_HOPPER = 3, K_OTHER = 4, K_MINOR = 5;
    private static final int F_CITY = 1, F_BASTION = 2, F_VILLAGE = 4, F_TRIAL = 8, F_FORTRESS = 16, F_PURPUR = 32, F_STRONGHOLD = 64;
    private static final int KEEP_BLOCKS = 8; // a chunk with fewer block points than this and no containers is not stored

    /** What one scanned chunk contributed. Never changed after it is created, so the worker thread may read it. */
    private static final class Rec {
        final int cont, chests, shulkers, enders, hoppers, other, blocks, flags, n, bn;
        final long sx, sy, sz, bx, by, bz;
        Rec(int cont, int chests, int shulkers, int enders, int hoppers, int other, int blocks, int flags,
            long sx, long sy, long sz, int n, long bx, long by, long bz, int bn) {
            this.cont = cont; this.chests = chests; this.shulkers = shulkers; this.enders = enders; this.hoppers = hoppers;
            this.other = other; this.blocks = blocks; this.flags = flags; this.sx = sx; this.sy = sy; this.sz = sz; this.n = n;
            this.bx = bx; this.by = by; this.bz = bz; this.bn = bn;
        }
        String line(long key) {
            return (int) (key >> 32) + "," + (int) key + "," + cont + "," + chests + "," + shulkers + "," + enders + "," + hoppers + ","
                    + other + "," + blocks + "," + flags + "," + sx + "," + sy + "," + sz + "," + n + "," + bx + "," + by + "," + bz + "," + bn;
        }
        static Rec parse(String[] t) {
            return new Rec(i(t, 2), i(t, 3), i(t, 4), i(t, 5), i(t, 6), i(t, 7), i(t, 8), i(t, 9),
                    Long.parseLong(t[10]), Long.parseLong(t[11]), Long.parseLong(t[12]), i(t, 13),
                    Long.parseLong(t[14]), Long.parseLong(t[15]), Long.parseLong(t[16]), i(t, 17));
        }
        private static int i(String[] t, int k) { return Integer.parseInt(t[k]); }
    }

    /** Several neighbouring chunks merged into one stash or base. */
    static final class Cluster {
        final int cont, blocks, chests, shulkers, enders, hoppers, other, chunks, total;
        final double x, y, z;
        Cluster(int cont, int blocks, int chests, int shulkers, int enders, int hoppers, int other, int chunks, double x, double y, double z) {
            this.cont = cont; this.blocks = blocks; this.chests = chests; this.shulkers = shulkers; this.enders = enders;
            this.hoppers = hoppers; this.other = other; this.chunks = chunks; this.x = x; this.y = y; this.z = z;
            this.total = cont + blocks / 4;
        }
        boolean isStash() { return cont >= minStash; }
        boolean listed() { return cont >= minStash || blocks >= minBase; }
        String tier() { return total >= 600 ? "S" : total >= 250 ? "A" : total >= 100 ? "B" : "C"; }
        int color() { return total >= 600 ? 0xFFFFD700 : total >= 250 ? 0xFFFF7CFF : total >= 100 ? 0xFF55DDFF : 0xFFBBBBBB; }
        String key() { return Math.round(x / 64) + "," + Math.round(z / 64); }
    }

    // ---- state (main thread unless marked) ----
    private static BaseFinder instance;
    private static final IdentityHashMap<class_2680, Integer> CLASS_CACHE = new IdentityHashMap<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "stashhound");
        t.setDaemon(true);
        return t;
    });

    private final Map<Long, Rec> recs = new HashMap<>();
    private final Set<Long> scanned = new HashSet<>();   // chunks scanned while they are still loaded
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    private final Set<String> announced = new HashSet<>();
    private final List<Cluster> visible = new ArrayList<>();
    private final AtomicBoolean building = new AtomicBoolean();
    private volatile List<Cluster> latest = List.of();
    private volatile int latestVersion;
    private int appliedVersion = -1, ticks, errors, scannedTotal;
    private boolean clustersDirty, saveDirty, primed;
    private long lastSave = System.nanoTime();
    private class_638 curWorld;
    private String curDim = "overworld", storeKey = "none";

    public BaseFinder() {
        super("base_finder", "StashHound", Category.WORLD);
        instance = this;
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            try { if (instance != null && instance.isEnabled()) instance.onLoad(world, chunk); } catch (Throwable t) { if (instance != null) instance.errors++; }
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> {
            try { if (instance != null && instance.isEnabled()) instance.onUnload(world, chunk); } catch (Throwable t) { if (instance != null) instance.errors++; }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("stash")
                        .executes(ctx -> say(ctx.getSource(), status()))
                        .then(ClientCommandManager.literal("list")
                                .executes(ctx -> list(ctx.getSource(), 10))
                                .then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 50))
                                        .executes(ctx -> list(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "count")))))
                        .then(ClientCommandManager.literal("wp")
                                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 200))
                                        .executes(ctx -> waypoint(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "n")))))
                        .then(ClientCommandManager.literal("export").executes(ctx -> export(ctx.getSource())))
                        .then(ClientCommandManager.literal("clear").executes(ctx -> clear(ctx.getSource())))
                        .then(ClientCommandManager.literal("set")
                                .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                        .then(ClientCommandManager.argument("value", IntegerArgumentType.integer(0, 1000000))
                                                .executes(ctx -> set(ctx.getSource(), StringArgumentType.getString(ctx, "name"),
                                                        IntegerArgumentType.getInteger(ctx, "value"))))))));
    }

    // ================= module lifecycle =================

    @Override protected void onEnable(class_310 mc) { ticks = 99; clustersDirty = true; }

    @Override protected void onDisable(class_310 mc) {
        queue.clear(); queued.clear(); scanned.clear();
        saveAsync();
    }

    @Override public void onTick(class_310 mc) {
        try { tick(mc); } catch (Throwable t) { errors++; }
    }

    private void tick(class_310 mc) {
        if (mc.field_1687 == null || mc.field_1724 == null) return;
        switchWorld(mc, mc.field_1687);
        ticks++;

        if (ticks % 100 == 0) sweep(mc); // safety net for any chunk the load event did not give us

        long deadline = System.nanoTime() + budget * 100_000L;
        while (!queue.isEmpty()) {
            long k = queue.pollFirst();
            queued.remove(k);
            scan(mc, k);
            if (System.nanoTime() > deadline) break;
        }

        if (clustersDirty && ticks % 20 == 0 && building.compareAndSet(false, true)) {
            clustersDirty = false;
            Map.Entry<Long, Rec>[] snap = snapshot();
            String dim = curDim;
            WORKER.submit(() -> {
                try { latest = build(snap); latestVersion++; }
                catch (Throwable t) { errors++; }
                finally { building.set(false); }
            });
        }
        if (latestVersion != appliedVersion) { appliedVersion = latestVersion; refresh(mc, true); }
        else if (ticks % 10 == 0) refresh(mc, false);

        if (saveDirty && System.nanoTime() - lastSave > 30_000_000_000L) saveAsync();
    }

    // ================= chunk intake =================

    private void onLoad(class_638 world, class_2818 chunk) {
        class_310 mc = class_310.method_1551();
        switchWorld(mc, world);
        class_1923 cp = chunk.method_12004();
        enqueue(key(cp.field_9181, cp.field_9180));
    }

    private void onUnload(class_638 world, class_2818 chunk) {
        class_1923 cp = chunk.method_12004();
        scanned.remove(key(cp.field_9181, cp.field_9180));
        if (saveDirty && System.nanoTime() - lastSave > 3_000_000_000L) saveAsync(); // also fires when you leave the server
    }

    private void enqueue(long k) {
        if (queued.add(k)) queue.addLast(k);
    }

    private void sweep(class_310 mc) {
        class_1923 pc = mc.field_1724.method_31476();
        int r = Math.min(Math.max(mc.field_1690.method_38521(), 12) + 4, 48);
        for (int cx = pc.field_9181 - r; cx <= pc.field_9181 + r; cx++)
            for (int cz = pc.field_9180 - r; cz <= pc.field_9180 + r; cz++) {
                long k = key(cx, cz);
                if (scanned.contains(k) || queued.contains(k)) continue;
                if (mc.field_1687.method_8402(cx, cz, class_2806.field_12803, false) instanceof class_2818) enqueue(k);
            }
    }

    // ================= scanning =================

    private void scan(class_310 mc, long k) {
        int cx = (int) (k >> 32), cz = (int) k;
        class_2791 c = mc.field_1687.method_8402(cx, cz, class_2806.field_12803, false);
        if (!(c instanceof class_2818 lc)) return;
        try {
            Rec r = analyse(lc, cx, cz);
            if (r == null) recs.remove(k); else recs.put(k, r);
            clustersDirty = true;
            saveDirty = true;
        } catch (Throwable t) { errors++; }
        scanned.add(k);
        scannedTotal++;
    }

    private Rec analyse(class_2818 lc, int cx, int cz) {
        int baseX = cx << 4, baseZ = cz << 4;
        int flags = 0, score = 0, bn = 0;
        long bx = 0, by = 0, bz = 0;

        // 1) blocks: structure signatures, plus the player-block score
        class_2826[] secs = lc.method_12006();
        int bottom = lc.method_31607();
        for (int i = 0; i < secs.length; i++) {
            class_2826 s = secs[i];
            if (s == null || s.method_38292()) continue;
            if (!s.method_19523(blocks ? BaseFinder::anyClass : BaseFinder::flagClass)) continue;
            int y0 = bottom + i * 16;
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        int cl = classify(s.method_12254(x, y, z));
                        if (cl == 0) continue;
                        flags |= cl >>> 8;
                        int w = cl & 0xFF;
                        if (w > 0 && blocks) { score += w; bx += baseX + x; by += y0 + y; bz += baseZ + z; bn++; }
                    }
        }

        // 2) block entities: containers and friends
        List<int[]> conts = new ArrayList<>();
        List<int[]> spawners = new ArrayList<>();
        for (class_2586 be : lc.method_12214().values()) {
            class_2338 p = be.method_11016();
            int x = p.method_10263(), y = p.method_10264(), z = p.method_10260();
            if (be instanceof class_2636) { spawners.add(new int[]{x, y, z}); continue; }
            int kind, w;
            if (be instanceof class_2627) { kind = K_SHULKER; w = 12; }
            else if (be instanceof class_2595 || be instanceof class_3719) { kind = K_CHEST; w = 4; }
            else if (be instanceof class_2611) { kind = K_ENDER; w = 3; }
            else if (be instanceof class_2614) { kind = K_HOPPER; w = 2; }
            else if (be instanceof class_2609 || be instanceof class_2601 || be instanceof class_8887 || be instanceof class_2589) { kind = K_OTHER; w = 2; }
            else if (be instanceof class_2587 || be instanceof class_2625 || be instanceof class_8172 || be instanceof class_3722 || be instanceof class_7716) { kind = K_MINOR; w = 1; }
            else continue;
            conts.add(new int[]{x, y, z, kind, w});
        }

        // 3) take natural loot out of the picture
        int allow = 0;
        boolean zeroBlocks = false, dropMinor = false;
        if ((flags & F_CITY) != 0) { allow = Math.max(allow, 14); zeroBlocks = true; }
        if ((flags & F_BASTION) != 0) { allow = Math.max(allow, 10); zeroBlocks = true; }
        if ((flags & F_VILLAGE) != 0) { allow = Math.max(allow, 3); zeroBlocks = true; dropMinor = true; }
        if ((flags & F_TRIAL) != 0) { allow = Math.max(allow, 6); zeroBlocks = true; dropMinor = true; }
        if ((flags & F_STRONGHOLD) != 0) { allow = Math.max(allow, 4); zeroBlocks = true; }
        if ((flags & F_FORTRESS) != 0) allow = Math.max(allow, 4);
        if ((flags & F_PURPUR) != 0 && curDim.equals("end")) allow = Math.max(allow, 6);
        if (zeroBlocks) { score = 0; bn = 0; bx = by = bz = 0; }

        int cont = 0, chests = 0, shulkers = 0, enders = 0, hoppers = 0, other = 0, n = 0;
        long sx = 0, sy = 0, sz = 0;
        for (int[] c : conts) {
            if (nearSpawner(c, spawners)) continue; // dungeon / spawner room loot
            if (c[3] == K_CHEST && allow > 0) { allow--; continue; }
            if (dropMinor && c[3] >= K_HOPPER) continue;
            cont += c[4];
            switch (c[3]) {
                case K_CHEST -> chests++;
                case K_SHULKER -> shulkers++;
                case K_ENDER -> enders++;
                case K_HOPPER -> hoppers++;
                case K_OTHER -> other++;
                default -> { }
            }
            if (c[3] != K_MINOR) { sx += c[0]; sy += c[1]; sz += c[2]; n++; }
        }
        if (cont == 0 && score < KEEP_BLOCKS) return null;
        return new Rec(cont, chests, shulkers, enders, hoppers, other, score, flags, sx, sy, sz, n, bx, by, bz, bn);
    }

    private static boolean nearSpawner(int[] c, List<int[]> spawners) {
        for (int[] s : spawners)
            if (Math.abs(c[0] - s[0]) <= 10 && Math.abs(c[2] - s[2]) <= 10 && Math.abs(c[1] - s[1]) <= 6) return true;
        return false;
    }

    private static boolean anyClass(class_2680 s) { return classify(s) != 0; }
    private static boolean flagClass(class_2680 s) { return (classify(s) >>> 8) != 0; }

    /** low 8 bits: block score, the rest: structure flags. Cached per block state. */
    private static int classify(class_2680 s) {
        Integer c = CLASS_CACHE.get(s);
        if (c != null) return c;
        int v = s.method_26215() ? 0 : compute(class_7923.field_41175.method_10221(s.method_26204()).method_12832());
        CLASS_CACHE.put(s, v);
        return v;
    }

    private static int compute(String p) {
        switch (p) {
            case "reinforced_deepslate": return F_CITY << 8;
            case "gilded_blackstone": return F_BASTION << 8;
            case "bell": return F_VILLAGE << 8;
            case "trial_spawner": case "vault": return F_TRIAL << 8;
            case "nether_brick_fence": return F_FORTRESS << 8;
            case "purpur_block": case "purpur_pillar": return F_PURPUR << 8;
            case "end_portal_frame": return F_STRONGHOLD << 8;
            case "tnt": return 1; // desert temples have a few, so it barely counts
            case "observer": case "piston": case "sticky_piston": case "repeater": case "comparator": case "redstone_lamp":
            case "redstone_block": case "beacon": case "enchanting_table": case "anvil": case "chipped_anvil": case "damaged_anvil":
            case "netherite_block": case "diamond_block": case "emerald_block": case "iron_block": case "gold_block":
            case "sea_lantern": case "smooth_stone": case "quartz_block": case "smooth_quartz": case "quartz_bricks":
            case "chiseled_quartz_block": case "quartz_pillar": case "respawn_anchor": case "lodestone": case "jukebox":
            case "note_block": case "lightning_rod":
                return 3;
            default: break;
        }
        if (p.endsWith("_concrete") || p.endsWith("_concrete_powder") || p.endsWith("glazed_terracotta")
                || p.endsWith("_stained_glass") || p.endsWith("_stained_glass_pane")) return 3;
        if (p.startsWith("waxed_")) return 2;
        return 0;
    }

    // ================= clusters (worker thread) =================

    @SuppressWarnings("unchecked")
    private Map.Entry<Long, Rec>[] snapshot() {
        return recs.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue())).toArray(Map.Entry[]::new);
    }

    private static List<Cluster> build(Map.Entry<Long, Rec>[] snap) {
        int n = snap.length;
        Map<Long, Integer> idx = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) idx.put(snap[i].getKey(), i);
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        for (int i = 0; i < n; i++) {
            long k = snap[i].getKey();
            int cx = (int) (k >> 32), cz = (int) k;
            for (int dz = 0; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    if (dz == 0 && dx <= 0) continue; // each pair is looked at once
                    Integer j = idx.get(key(cx + dx, cz + dz));
                    if (j != null) union(parent, i, j);
                }
        }
        Map<Integer, List<Integer>> groups = new HashMap<>();
        for (int i = 0; i < n; i++) groups.computeIfAbsent(find(parent, i), g -> new ArrayList<>()).add(i);

        List<Cluster> out = new ArrayList<>();
        for (List<Integer> g : groups.values()) {
            int cont = 0, bl = 0, ch = 0, sh = 0, en = 0, ho = 0, ot = 0, cn = 0, bn = 0;
            long sx = 0, sy = 0, sz = 0, bx = 0, by = 0, bz = 0;
            double fx = 0, fz = 0;
            for (int i : g) {
                Rec r = snap[i].getValue();
                long k = snap[i].getKey();
                cont += r.cont; bl += r.blocks; ch += r.chests; sh += r.shulkers; en += r.enders; ho += r.hoppers; ot += r.other;
                sx += r.sx; sy += r.sy; sz += r.sz; cn += r.n; bx += r.bx; by += r.by; bz += r.bz; bn += r.bn;
                fx += ((int) (k >> 32)) * 16 + 8; fz += ((int) k) * 16 + 8;
            }
            double x, y, z;
            if (cn > 0) { x = sx / (double) cn + 0.5; y = sy / (double) cn; z = sz / (double) cn + 0.5; }
            else if (bn > 0) { x = bx / (double) bn + 0.5; y = by / (double) bn; z = bz / (double) bn + 0.5; }
            else { x = fx / g.size(); y = 64; z = fz / g.size(); }
            out.add(new Cluster(cont, bl, ch, sh, en, ho, ot, g.size(), x, y, z));
        }
        return out;
    }

    private static int find(int[] p, int i) {
        while (p[i] != i) { p[i] = p[p[i]]; i = p[i]; }
        return i;
    }

    private static void union(int[] p, int a, int b) {
        int ra = find(p, a), rb = find(p, b);
        if (ra != rb) p[ra] = rb;
    }

    // ================= listing, alerts =================

    private void refresh(class_310 mc, boolean fresh) {
        visible.clear();
        for (Cluster c : latest) if (c.listed()) visible.add(c);
        double px = mc.field_1724.method_23317(), pz = mc.field_1724.method_23321();
        if (sortNearest) visible.sort(Comparator.comparingDouble(c -> dist2(c, px, pz)));
        else visible.sort(Comparator.comparingInt((Cluster c) -> c.total).reversed());

        if (!fresh) return;
        if (!primed) { // the first result after joining only fills the "already known" set, so loading your saved map is silent
            for (Cluster c : visible) announced.add(c.key());
            primed = true;
            return;
        }
        Cluster best = null;
        int extra = 0;
        for (Cluster c : visible) {
            if (c.total < alert || !announced.add(c.key())) continue;
            if (best == null || c.total > best.total) { if (best != null) extra++; best = c; } else extra++;
        }
        if (best != null)
            ImperialClient.notify(mc, String.format(Locale.ROOT, "StashHound: %s %d at %.0f, %.0f (%s)%s", best.isStash() ? "STASH" : "BASE",
                    best.total, best.x, best.z, summary(best), extra > 0 ? "  +" + extra + " more" : ""));
    }

    private static double dist2(Cluster c, double px, double pz) {
        double dx = c.x - px, dz = c.z - pz;
        return dx * dx + dz * dz;
    }

    private static String summary(Cluster c) {
        StringBuilder sb = new StringBuilder();
        if (c.chests > 0) sb.append(c.chests).append(" chests ");
        if (c.shulkers > 0) sb.append(c.shulkers).append(" shulkers ");
        if (c.enders > 0) sb.append(c.enders).append(" ender ");
        if (c.hoppers > 0) sb.append(c.hoppers).append(" hoppers ");
        if (c.other > 0) sb.append(c.other).append(" other ");
        if (c.blocks > 0) sb.append("blocks ").append(c.blocks);
        return sb.toString().trim();
    }

    private static String distText(double d) {
        return d < 1000 ? String.format(Locale.ROOT, "%.0fm", d) : String.format(Locale.ROOT, "%.1fkm", d / 1000);
    }

    private static String arrow(class_310 mc, Cluster c) {
        double dx = c.x - mc.field_1724.method_23317(), dz = c.z - mc.field_1724.method_23321();
        double rel = Math.toDegrees(Math.atan2(-dx, dz)) - mc.field_1724.method_36454();
        rel = ((rel % 360) + 540) % 360 - 180;
        int i = (int) Math.round(rel / 45.0);
        String[] a = {"\u2191", "\u2197", "\u2192", "\u2198", "\u2193", "\u2199", "\u2190", "\u2196"};
        return a[((i % 8) + 8) % 8];
    }

    // ================= HUD =================

    @Override public void onHud(class_332 g, class_310 mc, float delta) {
        try { hud(g, mc); } catch (Throwable t) { errors++; }
    }

    private void hud(class_332 g, class_310 mc) {
        Projector p = ImperialClient.PROJECTOR;
        int right = p.width() - 4, y = 4;
        String header = "STASHHOUND (" + visible.size() + ")" + (queue.size() > 20 ? "  scanning " + queue.size() : "");
        g.method_51433(mc.field_1772, header, right - mc.field_1772.method_1727(header), y, 0xFFFFD700, true);
        y += 11;
        int shown = 0;
        double px = mc.field_1724.method_23317(), pz = mc.field_1724.method_23321();
        for (Cluster c : visible) {
            if (shown++ >= listSize) break;
            String line = String.format(Locale.ROOT, "[%s] %.0f, %.0f  Y%.0f  %s  %s %s", c.tier(), c.x, c.z, c.y,
                    c.isStash() ? shortSummary(c) : "base " + c.blocks, distText(Math.sqrt(dist2(c, px, pz))), arrow(mc, c));
            g.method_51433(mc.field_1772, line, right - mc.field_1772.method_1727(line), y, c.color(), true);
            y += 10;
        }
        if (!markers) return;
        int drawn = 0;
        for (Cluster c : visible) {
            if (drawn >= 6) break;
            double[] s = p.project(c.x, c.y + 1, c.z);
            if (s == null || s[0] < 0 || s[1] < 0 || s[0] > p.width() || s[1] > p.height()) continue;
            drawn++;
            int sx = (int) s[0], sy = (int) s[1];
            g.method_25294(sx - 3, sy - 3, sx + 3, sy + 3, c.color());
            String label = (c.isStash() ? "stash " : "base ") + c.total + "  " + distText(Math.sqrt(dist2(c, px, pz)));
            g.method_51433(mc.field_1772, label, sx + 6, sy - 4, c.color(), true);
        }
    }

    private static String shortSummary(Cluster c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.chests).append("c");
        if (c.shulkers > 0) sb.append(' ').append(c.shulkers).append("sh");
        if (c.enders > 0) sb.append(' ').append(c.enders).append("ec");
        sb.append(' ').append(c.total);
        return sb.toString();
    }

    // ================= world switch + saving =================

    private void switchWorld(class_310 mc, class_638 w) {
        if (w == curWorld) return;
        if (curWorld != null) saveAsync();
        curWorld = w;
        String d = w.method_27983().toString();
        curDim = d.contains("the_nether") ? "nether" : d.contains("the_end") ? "end" : d.contains("overworld") ? "overworld" : d.replaceAll("[^a-zA-Z0-9_.-]", "_");
        recs.clear(); scanned.clear(); queue.clear(); queued.clear(); announced.clear(); visible.clear();
        latest = List.of(); primed = false; appliedVersion = -1; latestVersion = 0;
        var info = mc.method_1558();
        String server = info == null ? "local" : info.field_3761.replaceAll("[^a-zA-Z0-9_.-]", "_");
        storeKey = server + "__" + curDim;
        load();
        clustersDirty = true;
        ticks = 99;
    }

    private static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("imperial_stashes"); }

    private void load() {
        Path f = dir().resolve(storeKey + ".csv");
        if (!Files.exists(f)) return;
        try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                try {
                    String[] t = line.split(",");
                    if (t.length < 18) continue;
                    recs.put(key(Integer.parseInt(t[0]), Integer.parseInt(t[1])), Rec.parse(t));
                } catch (RuntimeException ignored) { }
            }
        } catch (Exception ignored) { }
    }

    private void saveAsync() {
        if (!saveDirty || storeKey.equals("none")) return;
        saveDirty = false;
        lastSave = System.nanoTime();
        StringBuilder sb = new StringBuilder(recs.size() * 60);
        for (Map.Entry<Long, Rec> e : recs.entrySet()) sb.append(e.getValue().line(e.getKey())).append('\n');
        Path f = dir().resolve(storeKey + ".csv");
        String data = sb.toString();
        WORKER.submit(() -> {
            try {
                Files.createDirectories(f.getParent());
                Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                Files.writeString(tmp, data, StandardCharsets.UTF_8);
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) { }
        });
    }

    private static long key(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    // ================= commands =================

    private static int say(FabricClientCommandSource s, String msg) {
        s.sendFeedback(class_2561.method_43470("[IMPERIAL] " + msg));
        return 1;
    }

    private static String status() {
        BaseFinder b = instance;
        if (b == null) return "StashHound is not loaded";
        return String.format(Locale.ROOT, "StashHound %s | %d chunks scanned, %d stored, %d listed, queue %d, errors %d | min stash %d, min base %d, alert %d, budget %.1fms",
                b.isEnabled() ? "ON" : "OFF", b.scannedTotal, b.recs.size(), b.visible.size(), b.queue.size(), b.errors,
                minStash, minBase, alert, budget / 10.0);
    }

    private static int list(FabricClientCommandSource s, int count) {
        BaseFinder b = instance;
        if (b == null || b.visible.isEmpty()) return say(s, "nothing listed yet. Fly around with it on, or lower the limits with /stash set minstash <n>");
        class_310 mc = class_310.method_1551();
        for (int i = 0; i < Math.min(count, b.visible.size()); i++) {
            Cluster c = b.visible.get(i);
            say(s, String.format(Locale.ROOT, "#%d [%s] %s %d at %.0f %.0f %.0f  (%s)  %s", i + 1, c.tier(), c.isStash() ? "STASH" : "BASE", c.total,
                    c.x, c.y, c.z, summary(c), mc.field_1724 == null ? "" : distText(Math.sqrt(dist2(c, mc.field_1724.method_23317(), mc.field_1724.method_23321())))));
        }
        say(s, "fly there with /elytra goto <x> <z>, or save one with /stash wp <n>");
        return 1;
    }

    private static int waypoint(FabricClientCommandSource s, int n) {
        BaseFinder b = instance;
        if (b == null || n > b.visible.size()) return say(s, "no stash #" + n);
        Cluster c = b.visible.get(n - 1);
        class_310 mc = class_310.method_1551();
        String name = "stash" + Math.round(c.x) + "_" + Math.round(c.z);
        Waypoints.all().removeIf(w -> w.name().equals(name));
        Waypoints.all().add(new Waypoints.Wp(name, b.curDim, c.x, c.y, c.z));
        ImperialClient.saveConfig();
        return say(s, "waypoint " + name + " saved (turn the Waypoints module on to see it)");
    }

    private static int export(FabricClientCommandSource s) {
        BaseFinder b = instance;
        if (b == null || b.visible.isEmpty()) return say(s, "nothing to export yet");
        StringBuilder sb = new StringBuilder("rank,tier,type,total,x,y,z,chests,shulkers,ender,hoppers,other,blocks,chunks\n");
        int i = 1;
        for (Cluster c : b.visible)
            sb.append(String.format(Locale.ROOT, "%d,%s,%s,%d,%.0f,%.0f,%.0f,%d,%d,%d,%d,%d,%d,%d\n", i++, c.tier(), c.isStash() ? "stash" : "base", c.total,
                    c.x, c.y, c.z, c.chests, c.shulkers, c.enders, c.hoppers, c.other, c.blocks, c.chunks));
        try {
            Path f = dir().resolve("export_" + b.storeKey + ".csv");
            Files.createDirectories(f.getParent());
            Files.writeString(f, sb.toString(), StandardCharsets.UTF_8);
            return say(s, "exported " + b.visible.size() + " entries to " + f);
        } catch (Exception e) { return say(s, "export failed: " + e.getMessage()); }
    }

    private static int clear(FabricClientCommandSource s) {
        BaseFinder b = instance;
        if (b == null) return 0;
        b.recs.clear(); b.visible.clear(); b.announced.clear(); b.scanned.clear();
        b.latest = List.of(); b.clustersDirty = true; b.saveDirty = true; b.primed = false;
        b.saveAsync();
        return say(s, "cleared the stored map for this server and dimension");
    }

    private static int set(FabricClientCommandSource s, String name, int v) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "minstash" -> minStash = v;
            case "minbase" -> minBase = v;
            case "alert" -> alert = v;
            case "list" -> listSize = Math.max(1, Math.min(v, 30));
            case "budget" -> budget = Math.max(1, Math.min(v, 150));
            case "blocks" -> blocks = v != 0;
            case "markers" -> markers = v != 0;
            case "sort" -> sortNearest = v != 0;
            default -> { return say(s, "unknown setting. use: minstash minbase alert list budget blocks markers sort"); }
        }
        if (instance != null) instance.clustersDirty = true;
        return say(s, name + " = " + v);
    }
}
