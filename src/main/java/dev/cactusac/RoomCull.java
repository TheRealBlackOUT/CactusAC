package dev.cactusac;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.async.AsyncListenerHandler;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.BlockPosition;
import com.comphenix.protocol.wrappers.ChunkCoordIntPair;
import com.comphenix.protocol.wrappers.WrappedBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Raum-Culling gegen Freecam und Xray-Texturepacks: Spieler ohne Bypass bekommen unter der Oberflaeche nur die
 * Bloecke, die sie von ihrer echten Position aus sehen koennten (zusammenhaengender offener Raum, einsehbare
 * Oeffnungen von draussen, direkt angrenzende Waende). Alles andere schickt der Server als Stein. Die Welt auf
 * dem Server bleibt unveraendert, Redstone, Farmen usw. laufen normal.
 *
 * Technik: Chunk-Pakete werden per ProtocolLib (asynchron) umgeschrieben, Block-Change-Pakete in versteckten
 * Bereichen verworfen, neu sichtbare Bloecke per Block-Update nachgeschickt (siehe RoomCullGrid fuer die
 * Sichtberechnung). Jeder Fehler laesst das urspruengliche Paket unveraendert durch; nach mehreren Fehlern
 * schaltet sich das Modul selbst aus.
 */
final class RoomCull implements Listener {

    /** Pro Spieler: bereits freigegebene Bloecke, Warteschlange fuer Nachsendungen, Berechnungsstatus. */
    private static final class View {
        final UUID id;
        volatile String world = "";
        volatile int px, py, pz;
        volatile int lastX = Integer.MAX_VALUE, lastY, lastZ;
        volatile boolean dirty = true;
        volatile boolean computing;
        volatile long retryAt;
        /** Freigegebene Bloecke je Chunk (Bit = ((y - minY) << 8) | (lz << 4) | lx). Zugriff nur mit synchronized(this). */
        final Map<Long, BitSet> revealed = new HashMap<>();
        final ArrayDeque<Long> queue = new ArrayDeque<>();

        View(UUID id) {
            this.id = id;
        }
    }

    private final CactusAC plugin;
    private RoomCullRegistry reg;
    private boolean available;
    private volatile boolean enabled;
    private boolean configEnabled = true;
    private String unavailable = "nicht gestartet";

    private volatile int radius = 48;
    private volatile int windowDepth = 12;
    private volatile int margin = 5;
    private volatile int recomputeDist = 6;
    private volatile int revealPerTick = 800;
    private volatile int maxNodes = 400000;
    private volatile int maxFailures = 5;
    private volatile Set<String> worlds = Set.of();

    private final ConcurrentHashMap<String, RoomCullGrid> grids = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, View> views = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> exempt = new ConcurrentHashMap<>();
    private final ArrayDeque<UUID> resendQueue = new ArrayDeque<>();

    private ExecutorService worker;
    private AsyncListenerHandler handler;
    private BukkitTask tickTask;
    private int tickCounter;

    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicInteger verifyBudget = new AtomicInteger(300);
    private final AtomicLong chunksRewritten = new AtomicLong();
    private final AtomicLong cellsHidden = new AtomicLong();
    private final AtomicLong computes = new AtomicLong();
    private final AtomicLong computeNanos = new AtomicLong();
    private final AtomicInteger lastNodes = new AtomicInteger();
    private final AtomicInteger cappedCount = new AtomicInteger();

    RoomCull(CactusAC plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ Start / Stopp

    void setup() {
        loadConfig();
        if (!configEnabled) {
            unavailable = "in der config.yml ausgeschaltet (roomculling.enabled)";
            return;
        }
        if (!Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            unavailable = "ProtocolLib fehlt";
            plugin.getLogger().info("Raum-Culling: ProtocolLib fehlt, Modul inaktiv.");
            return;
        }
        if (!versionSupported()) {
            unavailable = "nur fuer Minecraft 1.21.5 bis 1.21.x (Server: " + Bukkit.getMinecraftVersion() + ")";
            plugin.getLogger().warning("Raum-Culling: " + unavailable);
            return;
        }
        try {
            RoomCullPacket.probe();
            reg = RoomCullRegistry.load();
        } catch (Throwable t) {
            unavailable = "Server-Internas nicht lesbar (" + t + ")";
            plugin.getLogger().warning("Raum-Culling: " + unavailable);
            return;
        }
        try {
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "CactusAC-RoomCull");
                t.setDaemon(true);
                return t;
            });
            handler = ProtocolLibrary.getProtocolManager().getAsynchronousManager()
                    .registerAsyncHandler(new PacketHook());
            handler.start();
            Bukkit.getPluginManager().registerEvents(this, plugin);
            tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L);
        } catch (Throwable t) {
            unavailable = "ProtocolLib-Anbindung fehlgeschlagen (" + t + ")";
            plugin.getLogger().warning("Raum-Culling: " + unavailable);
            shutdown();
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) initPlayer(p);
        available = true;
        enabled = !marker().exists();
        plugin.getLogger().info("Raum-Culling bereit (" + (enabled ? "an" : "aus per /ac roomcull off")
                + "), Radius " + radius + ", Fenstertiefe " + windowDepth + ".");
    }

    void shutdown() {
        available = false;
        enabled = false;
        if (tickTask != null) tickTask.cancel();
        try {
            if (handler != null) ProtocolLibrary.getProtocolManager().getAsynchronousManager().unregisterAsyncHandler(handler);
        } catch (Throwable ignored) {
            // Plugin faehrt ohnehin herunter
        }
        if (worker != null) worker.shutdownNow();
        handler = null;
        worker = null;
        tickTask = null;
    }

    void loadConfig() {
        var c = plugin.getConfig();
        configEnabled = c.getBoolean("roomculling.enabled", true);
        radius = clamp(c.getInt("roomculling.radius", 48), 16, 96);
        windowDepth = clamp(c.getInt("roomculling.window-depth", 12), 0, 48);
        margin = clamp(c.getInt("roomculling.margin", 5), 2, 16);
        recomputeDist = clamp(c.getInt("roomculling.recompute-distance", 6), 2, 32);
        revealPerTick = clamp(c.getInt("roomculling.reveal-per-tick", 800), 50, 20000);
        maxNodes = clamp(c.getInt("roomculling.max-nodes", 400000), 20000, 4000000);
        maxFailures = clamp(c.getInt("roomculling.max-failures", 5), 1, 100);
        Set<String> w = new HashSet<>();
        for (String s : c.getStringList("roomculling.worlds")) w.add(s);
        worlds = w;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private boolean versionSupported() {
        try {
            String[] p = Bukkit.getMinecraftVersion().split("\\.");
            return p.length >= 3 && p[0].equals("1") && p[1].equals("21") && Integer.parseInt(p[2]) >= 5;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private File marker() {
        return new File(plugin.getDataFolder(), "roomcull-disabled");
    }

    private boolean worldEnabled(World w) {
        if (w.getEnvironment() != World.Environment.NORMAL) return false;
        Set<String> list = worlds;
        return list.isEmpty() || list.contains(w.getName());
    }

    private boolean active(UUID id) {
        Boolean ex = exempt.get(id);
        return ex != null && !ex;
    }

    // ------------------------------------------------------------------ Spieler

    private void initPlayer(Player p) {
        View v = views.computeIfAbsent(p.getUniqueId(), View::new);
        Location l = p.getLocation();
        v.px = l.getBlockX();
        v.py = (int) Math.floor(l.getY() + p.getEyeHeight());
        v.pz = l.getBlockZ();
        v.world = l.getWorld().getName();
        refreshExempt(p, false);
    }

    private void refreshExempt(Player p, boolean resendOnChange) {
        boolean ex = plugin.isBypassed(p);
        Boolean old = exempt.put(p.getUniqueId(), ex);
        if (resendOnChange && old != null && old != ex && enabled) scheduleResend(p.getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (available) initPlayer(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        views.remove(e.getPlayer().getUniqueId());
        exempt.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        markDirty(e.getPlayer().getUniqueId(), e.getTo());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        markDirty(e.getPlayer().getUniqueId(), e.getRespawnLocation());
    }

    private void markDirty(UUID id, Location to) {
        View v = views.get(id);
        if (v == null || to == null || to.getWorld() == null) return;
        v.px = to.getBlockX();
        v.py = to.getBlockY() + 1;
        v.pz = to.getBlockZ();
        v.dirty = true;
        v.lastX = Integer.MAX_VALUE;
    }

    // ------------------------------------------------------------------ Takt (Hauptthread)

    private void tick() {
        if (!available) return;
        tickCounter++;
        if (tickCounter % 100 == 0) {
            for (Player p : Bukkit.getOnlinePlayers()) refreshExempt(p, true);
        }
        if (tickCounter % 600 == 0) cleanup();
        if (tickCounter % 10 == 0) {
            UUID next = resendQueue.poll();
            Player rp = next == null ? null : Bukkit.getPlayer(next);
            if (rp != null) resend(rp);
        }
        long now = System.nanoTime();
        for (Player p : Bukkit.getOnlinePlayers()) {
            View v = views.get(p.getUniqueId());
            if (v == null) continue;
            Location l = p.getLocation();
            World w = l.getWorld();
            v.px = l.getBlockX();
            v.py = (int) Math.floor(l.getY() + p.getEyeHeight());
            v.pz = l.getBlockZ();
            if (!w.getName().equals(v.world)) {
                v.world = w.getName();
                synchronized (v) {
                    v.revealed.clear();
                    v.queue.clear();
                }
                v.dirty = true;
                v.lastX = Integer.MAX_VALUE;
            }
            if (!enabled || !active(p.getUniqueId()) || !worldEnabled(w)) continue;
            int dx = v.px - v.lastX, dy = v.py - v.lastY, dz = v.pz - v.lastZ;
            boolean moved = v.lastX == Integer.MAX_VALUE
                    || (long) dx * dx + (long) dy * dy + (long) dz * dz >= (long) recomputeDist * recomputeDist;
            if ((v.dirty || moved) && !v.computing && now >= v.retryAt && worker != null) submit(v, w.getName());
            drain(p, v, w);
        }
    }

    private void submit(View v, String worldName) {
        v.computing = true;
        v.dirty = false;
        final int ex = v.px, ey = v.py, ez = v.pz;
        v.lastX = ex;
        v.lastY = ey;
        v.lastZ = ez;
        try {
            worker.execute(() -> {
                try {
                    runCompute(v, worldName, ex, ey, ez);
                } catch (Throwable t) {
                    fail("Sichtberechnung", t);
                } finally {
                    v.computing = false;
                }
            });
        } catch (RuntimeException e) {
            v.computing = false;
        }
    }

    /** Sendet einige der neu sichtbar gewordenen Bloecke (begrenzt pro Tick). */
    private void drain(Player p, View v, World w) {
        int n = revealPerTick;
        while (n > 0) {
            Long cell;
            synchronized (v) {
                cell = v.queue.poll();
            }
            if (cell == null) return;
            n--;
            int x = unpackX(cell), z = unpackZ(cell), y = unpackY(cell, w.getMinHeight());
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            BlockData data = w.getBlockData(x, y, z);
            if (data.getMaterial() == (y >= 0 ? Material.STONE : Material.DEEPSLATE)) continue;
            p.sendBlockChange(new Location(w, x, y, z), data);
        }
    }

    private void cleanup() {
        int keep = Math.max(Bukkit.getViewDistance(), 10) + 4;
        for (Map.Entry<String, RoomCullGrid> en : grids.entrySet()) {
            World w = Bukkit.getWorld(en.getKey());
            RoomCullGrid g = en.getValue();
            List<int[]> centers = new ArrayList<>();
            if (w != null) for (Player p : w.getPlayers()) centers.add(new int[]{p.getLocation().getBlockX() >> 4, p.getLocation().getBlockZ() >> 4});
            List<Long> drop = new ArrayList<>();
            for (long key : g.keys()) {
                boolean near = false;
                for (int[] c : centers) {
                    if (Math.abs(RoomCullGrid.keyX(key) - c[0]) <= keep && Math.abs(RoomCullGrid.keyZ(key) - c[1]) <= keep) {
                        near = true;
                        break;
                    }
                }
                if (!near) drop.add(key);
            }
            for (long key : drop) g.remove(RoomCullGrid.keyX(key), RoomCullGrid.keyZ(key));
        }
    }

    private void scheduleResend(UUID id) {
        if (!resendQueue.contains(id)) resendQueue.add(id);
    }

    /** Erzwingt, dass der Server die Chunks neu schickt (Sichtweite kurz senken und zuruecksetzen). */
    private void resend(Player p) {
        try {
            int d = p.getSendViewDistance();
            p.setSendViewDistance(2);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) return;
                try {
                    p.setSendViewDistance(-1);
                } catch (IllegalArgumentException e) {
                    p.setSendViewDistance(d);
                }
            }, 5L);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Raum-Culling: Chunks fuer " + p.getName() + " nicht neu gesendet (" + e + ")");
        }
    }

    // ------------------------------------------------------------------ Berechnung (Worker-Thread)

    private void runCompute(View v, String worldName, int ex, int ey, int ez) {
        RoomCullGrid g = grids.get(worldName);
        if (g == null) return;
        long t0 = System.nanoTime();
        RoomCullGrid.Result r = g.compute(ex, ey, ez, radius, windowDepth, maxNodes);
        List<Long> add = new ArrayList<>();
        synchronized (v) {
            for (Map.Entry<Long, BitSet> en : r.visible.entrySet()) {
                long key = en.getKey();
                BitSet old = v.revealed.computeIfAbsent(key, k -> new BitSet());
                BitSet fresh = (BitSet) en.getValue().clone();
                fresh.andNot(old);
                if (fresh.isEmpty()) continue;
                old.or(fresh);
                int cx = RoomCullGrid.keyX(key), cz = RoomCullGrid.keyZ(key);
                for (int b = fresh.nextSetBit(0); b >= 0; b = fresh.nextSetBit(b + 1)) {
                    int x = (cx << 4) | (b & 15);
                    int z = (cz << 4) | ((b >> 4) & 15);
                    int y = g.minY + (b >> 8);
                    int top = g.top(x, z);
                    if (top == Short.MIN_VALUE || y >= top) continue; // ueber der Oberflaeche ist ohnehin alles sichtbar
                    add.add(pack(x, y, z, g.minY));
                }
            }
            v.queue.addAll(add);
        }
        lastNodes.set(r.nodes);
        if (r.capped && cappedCount.incrementAndGet() % 20 == 1) {
            plugin.getLogger().warning("Raum-Culling: Raumsuche hat das Limit max-nodes erreicht (sehr grosse Hoehle).");
        }
        if (r.incomplete) {
            v.retryAt = System.nanoTime() + 1_500_000_000L;
            v.dirty = true;
        }
        computes.incrementAndGet();
        computeNanos.addAndGet(System.nanoTime() - t0);
    }

    private static long pack(int x, int y, int z, int minY) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) (y - minY);
    }

    private static int unpackX(long p) {
        int v = (int) (p >>> 38);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private static int unpackZ(long p) {
        int v = (int) ((p >>> 12) & 0x3FFFFFF);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private static int unpackY(long p, int minY) {
        return (int) (p & 0xFFF) + minY;
    }

    // ------------------------------------------------------------------ Pakete (asynchrone ProtocolLib-Threads)

    private final class PacketHook extends PacketAdapter {
        PacketHook() {
            super(RoomCull.this.plugin, ListenerPriority.HIGH, PacketType.Play.Server.MAP_CHUNK, PacketType.Play.Server.BLOCK_CHANGE,
                    PacketType.Play.Server.MULTI_BLOCK_CHANGE, PacketType.Play.Server.UNLOAD_CHUNK);
        }

        @Override
        public void onPacketSending(PacketEvent e) {
            if (!available || !enabled) return;
            try {
                if (e.isPlayerTemporary()) return;
                dispatch(e);
            } catch (Throwable t) {
                fail("Paket " + e.getPacketType().name(), t);
            }
        }
    }

    private void dispatch(PacketEvent e) throws Exception {
        Player p = e.getPlayer();
        World w = p.getWorld();
        if (!worldEnabled(w)) return;
        View v = views.computeIfAbsent(p.getUniqueId(), View::new);
        PacketType type = e.getPacketType();
        if (type == PacketType.Play.Server.MAP_CHUNK) onChunk(e, p, w, v);
        else if (type == PacketType.Play.Server.BLOCK_CHANGE) onBlockChange(e, p, w, v);
        else if (type == PacketType.Play.Server.MULTI_BLOCK_CHANGE) onMultiBlockChange(e, p, w, v);
        else if (type == PacketType.Play.Server.UNLOAD_CHUNK) {
            ChunkCoordIntPair cp = e.getPacket().getChunkCoordIntPairs().read(0);
            synchronized (v) {
                v.revealed.remove(RoomCullGrid.key(cp.getChunkX(), cp.getChunkZ()));
            }
        }
    }

    private RoomCullGrid grid(World w) {
        return grids.computeIfAbsent(w.getName(),
                n -> new RoomCullGrid(w.getMinHeight(), (w.getMaxHeight() - w.getMinHeight()) >> 4));
    }

    private void onChunk(PacketEvent e, Player p, World w, View v) throws Exception {
        PacketContainer pc = e.getPacket();
        int cx = pc.getIntegers().read(0);
        int cz = pc.getIntegers().read(1);
        RoomCullPacket rp = new RoomCullPacket(pc);
        byte[] data = rp.buffer();
        RoomCullGrid g = grid(w);
        int n = g.sectionCount;
        RoomCullCodec.SectionRef[] refs = RoomCullCodec.scan(data, n);
        int[][] st = new int[n][];
        for (int i = 0; i < n; i++) st[i] = RoomCullCodec.decodeBlocks(data, refs[i], reg.stateCount);
        RoomCullGrid.Chunk ch = g.build(st, reg.open);
        g.put(cx, cz, ch);

        if (!active(p.getUniqueId())) return;

        BitSet rev;
        synchronized (v) {
            BitSet r = v.revealed.get(RoomCullGrid.key(cx, cz));
            rev = r == null ? null : (BitSet) r.clone();
        }
        boolean[] changed = new boolean[n];
        BitSet hidden = new BitSet();
        int hiddenCount = RoomCullHide.hide(g, cx, cz, ch, st, changed, hidden, rev, v.px, v.py, v.pz, margin,
                reg.stone, reg.deepslate);
        if (hiddenCount == 0) return;

        byte[][] replacement = new byte[n][];
        for (int si = 0; si < n; si++) {
            if (changed[si]) replacement[si] = RoomCullCodec.encodeBlocks(st[si], reg.globalBits, id -> reg.air[id]);
        }
        byte[] out = RoomCullCodec.rebuild(data, refs, replacement);
        if (verifyBudget.getAndDecrement() > 0) verify(out, n, st, changed);
        rp.setBuffer(out);
        rp.removeBlockEntities(pos -> hidden.get(((pos[1] - g.minY) << 8) | (pos[2] << 4) | pos[0]));
        chunksRewritten.incrementAndGet();
        cellsHidden.addAndGet(hiddenCount);
        v.dirty = true;
    }

    /** Selbsttest: das neu geschriebene Paket muss sich wieder lesen lassen und die beabsichtigten Zustaende enthalten. */
    private void verify(byte[] out, int n, int[][] expected, boolean[] changed) {
        RoomCullCodec.SectionRef[] refs = RoomCullCodec.scan(out, n);
        for (int i = 0; i < n; i++) {
            if (!changed[i]) continue;
            if (!Arrays.equals(RoomCullCodec.decodeBlocks(out, refs[i], reg.stateCount), expected[i])) {
                throw new IllegalStateException("Selbsttest: Abschnitt " + i + " weicht ab");
            }
        }
    }

    private boolean hiddenCell(View v, RoomCullGrid g, int x, int y, int z) {
        int top = g.top(x, z);
        if (top == Short.MIN_VALUE || y >= top) return false;
        int m = margin;
        if (Math.abs(x - v.px) <= m && Math.abs(y - v.py) <= m && Math.abs(z - v.pz) <= m) return false;
        if (g.exposedHoriz(x, y, z)) return false;
        synchronized (v) {
            BitSet b = v.revealed.get(RoomCullGrid.key(x >> 4, z >> 4));
            return b == null || !b.get(((y - g.minY) << 8) | ((z & 15) << 4) | (x & 15));
        }
    }

    private void onBlockChange(PacketEvent e, Player p, World w, View v) throws Exception {
        PacketContainer pc = e.getPacket();
        BlockPosition bp = pc.getBlockPositionModifier().read(0);
        WrappedBlockData wd = pc.getBlockData().read(0);
        int id = reg.idOf(wd.getHandle());
        RoomCullGrid g = grid(w);
        applyChange(g, w, bp.getX(), bp.getY(), bp.getZ(), id);
        if (active(p.getUniqueId()) && hiddenCell(v, g, bp.getX(), bp.getY(), bp.getZ())) e.setCancelled(true);
    }

    private void onMultiBlockChange(PacketEvent e, Player p, World w, View v) throws Exception {
        PacketContainer pc = e.getPacket();
        BlockPosition sec = pc.getSectionPositions().read(0);
        short[] pos = pc.getShortArrays().read(0);
        WrappedBlockData[] data = pc.getBlockDataArrays().read(0);
        RoomCullGrid g = grid(w);
        boolean act = active(p.getUniqueId());
        int baseX = sec.getX() << 4, baseY = sec.getY() << 4, baseZ = sec.getZ() << 4;
        List<Integer> keep = new ArrayList<>(pos.length);
        for (int i = 0; i < pos.length; i++) {
            int x = baseX + ((pos[i] >> 8) & 15);
            int z = baseZ + ((pos[i] >> 4) & 15);
            int y = baseY + (pos[i] & 15);
            applyChange(g, w, x, y, z, reg.idOf(data[i].getHandle()));
            if (!(act && hiddenCell(v, g, x, y, z))) keep.add(i);
        }
        if (keep.size() == pos.length) return;
        if (keep.isEmpty()) {
            e.setCancelled(true);
            return;
        }
        short[] np = new short[keep.size()];
        WrappedBlockData[] nd = new WrappedBlockData[keep.size()];
        for (int i = 0; i < np.length; i++) {
            np[i] = pos[keep.get(i)];
            nd[i] = data[keep.get(i)];
        }
        pc.getShortArrays().write(0, np);
        pc.getBlockDataArrays().write(0, nd);
    }

    /** Haelt den Welt-Cache aktuell und loest eine neue Sichtberechnung aus, wenn ein Block "offen/zu" wechselt. */
    private void applyChange(RoomCullGrid g, World w, int x, int y, int z, int stateId) {
        if (g.setOpen(x, y, z, reg.open[stateId]) != 1) return;
        String name = w.getName();
        for (View o : views.values()) {
            if (name.equals(o.world) && Math.abs(o.px - x) <= radius && Math.abs(o.pz - z) <= radius
                    && Math.abs(o.py - y) <= radius) {
                o.dirty = true;
            }
        }
    }

    // ------------------------------------------------------------------ Fehler und Befehle

    private void fail(String where, Throwable t) {
        int n = failures.incrementAndGet();
        plugin.getLogger().warning("Raum-Culling Fehler (" + where + ") " + n + "/" + maxFailures + ": " + t);
        if (n >= maxFailures && enabled) {
            enabled = false;
            plugin.getLogger().severe("Raum-Culling wurde wegen wiederholter Fehler ausgeschaltet. Mit /ac roomcull on"
                    + " wieder einschalten, sobald die Ursache geklaert ist.");
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) scheduleResend(p.getUniqueId());
            });
        }
    }

    void command(CommandSender s, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "on" -> {
                if (!available) {
                    s.sendMessage("Raum-Culling ist nicht verfuegbar: " + unavailable);
                    return;
                }
                marker().delete();
                failures.set(0);
                enabled = true;
                for (Player p : Bukkit.getOnlinePlayers()) scheduleResend(p.getUniqueId());
                s.sendMessage("Raum-Culling eingeschaltet. Chunks werden fuer alle Spieler neu gesendet.");
            }
            case "off" -> {
                if (!available) {
                    s.sendMessage("Raum-Culling ist nicht verfuegbar: " + unavailable);
                    return;
                }
                try {
                    plugin.getDataFolder().mkdirs();
                    marker().createNewFile();
                } catch (IOException ex) {
                    s.sendMessage("Hinweis: Marker-Datei konnte nicht geschrieben werden, nach einem Neustart ist es wieder an.");
                }
                enabled = false;
                for (Player p : Bukkit.getOnlinePlayers()) scheduleResend(p.getUniqueId());
                s.sendMessage("Raum-Culling ausgeschaltet. Chunks werden fuer alle Spieler komplett neu gesendet.");
            }
            case "reload" -> {
                loadConfig();
                s.sendMessage("Raum-Culling: Einstellungen neu geladen (Radius " + radius + ", Fenstertiefe " + windowDepth + ").");
            }
            default -> status(s);
        }
    }

    private void status(CommandSender s) {
        if (!available) {
            s.sendMessage("Raum-Culling: nicht verfuegbar (" + unavailable + ")");
            return;
        }
        long c = computes.get();
        int hiding = 0;
        for (UUID id : views.keySet()) if (active(id)) hiding++;
        int cached = 0;
        for (RoomCullGrid g : grids.values()) cached += g.size();
        s.sendMessage("Raum-Culling: " + (enabled ? "AN" : "AUS") + ", Radius " + radius + ", Fenstertiefe " + windowDepth
                + ", Rand " + margin);
        s.sendMessage("Welten: " + (worlds.isEmpty() ? "alle Overworld-Welten" : String.join(", ", worlds))
                + " | Spieler mit Culling: " + hiding + " | Chunks im Cache: " + cached);
        s.sendMessage("Umgeschriebene Chunks: " + chunksRewritten.get() + ", versteckte Bloecke: " + cellsHidden.get());
        s.sendMessage("Sichtberechnungen: " + c + (c > 0 ? ", Schnitt " + (computeNanos.get() / c / 1000) / 1000.0 + " ms" : "")
                + ", zuletzt " + lastNodes.get() + " Bloecke | Fehler: " + failures.get() + "/" + maxFailures);
    }
}
