package dev.cactusac;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Paketbasierte Movement-Checks nach dem Vorbild von GuardianSRC (MrQendyxz, GPL-3.0): NoFall, Blink, Timer, HighJump,
 * LongJump, AirJump, Strafe, NoWeb, NoClip und Velocity (keine Reaktion auf Rueckstoss). Neu geschrieben auf
 * ProtocolLib und Bukkit, siehe NOTICE.md.
 *
 * Ablauf: Ein ProtocolLib-Listener kopiert nur die Bewegungsdaten jedes Pakets (Position, onGround, Zeit) in eine
 * Warteschlange. Auf dem Hauptthread werden die Pakete einige Millisekunden spaeter der Reihe nach abgearbeitet
 * (packet-delay-ms), damit die Welt die davor gesendeten Aktionen (z. B. Bloecke setzen) schon abbilden kann. Alle
 * Welt- und Spielerzugriffe laufen so auf dem Hauptthread. Die Meldung geht wie bei den anderen Movement-Checks ueber
 * {@link MovementChecks#report} (Standard: nur Alert).
 */
final class PacketMovementChecks implements Listener {

    private record Pkt(long ms, boolean pos, boolean rot, boolean ground, double x, double y, double z) { }

    private static final class Q {
        final ConcurrentLinkedQueue<Pkt> q = new ConcurrentLinkedQueue<>();
        final AtomicInteger n = new AtomicInteger();
    }

    /** Puffer: einzelne Auffaelligkeiten zaehlen, erst mehrere (oder eine schwere) loesen aus. */
    private static final class Ev {
        int buffer;

        boolean record(boolean suspicious, boolean severe, int threshold) {
            buffer = suspicious ? buffer + 1 : Math.max(0, buffer - 1);
            return suspicious && (severe || buffer >= Math.max(1, threshold));
        }

        void reset() {
            buffer = 0;
        }
    }

    /** Anhaltend zu viele Pakete pro Sekunde (Timer). */
    private static final class Rate {
        long start = Long.MIN_VALUE;
        int count, consecutive;

        boolean record(long now, int limit, int requiredWindows) {
            boolean flag = false;
            if (start == Long.MIN_VALUE || now < start) {
                start = now;
                count = consecutive = 0;
            }
            if (now - start >= 1000) {
                consecutive = now - start < 2000 && count * 1000L > Math.max(1, limit) * (now - start) ? consecutive + 1 : 0;
                flag = consecutive >= requiredWindows;
                if (flag) consecutive = 0;
                start = now;
                count = 0;
            }
            count++;
            return flag;
        }
    }

    private static final class P {
        UUID world;
        boolean init;
        double x, y, z, px, py, pz, dx, dy, dz;
        boolean ground;
        boolean dup;
        boolean curSupported = true, wasSupported = true;
        long lastFly = Long.MIN_VALUE;
        long ignoreUntil, specialUntil, iceUntil, ceilingUntil, bridgeUntil;
        Location safe;
        boolean ownTeleport;
        boolean stop;
        // Rueckstoss
        double impH, impV;
        long impMs = Long.MIN_VALUE;
        // Pruefungen
        double fallen;
        final Ev evFall = new Ev(), evHigh = new Ev(), evLong = new Ev(), evAir = new Ev(), evStrafe = new Ev(),
                evWeb = new Ev(), evClip = new Ev(), evVel = new Ev(), evBlink = new Ev();
        long lastPosMs = Long.MIN_VALUE;
        final Rate rate = new Rate();
        long airSince = Long.MIN_VALUE;
        double launchSpeed;
        Double lastDy;
        boolean strafeHas;
        double strafeX, strafeZ;
        int strafeAir;
        int webTicks;
        double climbed;
        boolean armed = true;
        double velVertical;
        long velDue, velExpires;
        int velSamples;
        boolean velPending;
    }

    private final CactusAC plugin;
    private final MovementChecks reporter;
    private final Map<UUID, Q> queues = new ConcurrentHashMap<>();
    private final Map<UUID, P> states = new HashMap<>();
    private final Hook hook;
    private long lastErrorLog;

    // Kollisionsboxen je Block, pro Durchlauf zwischengespeichert
    private final Map<Long, List<BoundingBox>> shapeCache = new HashMap<>();
    private UUID cacheWorld;

    PacketMovementChecks(CactusAC plugin, MovementChecks reporter) {
        this.plugin = plugin;
        this.reporter = reporter;
        this.hook = new Hook();
    }

    void register() {
        ProtocolLibrary.getProtocolManager().addPacketListener(hook);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::drain, 1L, 1L);
        for (Player p : Bukkit.getOnlinePlayers()) state(p).init = false;
    }

    void unregister() {
        ProtocolLibrary.getProtocolManager().removePacketListener(hook);
    }

    // ------------------------------------------------------------------ Paketeingang (Netzwerk-Thread)

    private final class Hook extends PacketAdapter {
        Hook() {
            super(PacketMovementChecks.this.plugin, ListenerPriority.MONITOR, PacketType.Play.Client.POSITION, PacketType.Play.Client.POSITION_LOOK,
                    PacketType.Play.Client.LOOK, PacketType.Play.Client.GROUND);
        }

        @Override
        public void onPacketReceiving(PacketEvent e) {
            if (e.isPlayerTemporary() || e.isCancelled()) return;
            try {
                PacketType t = e.getPacketType();
                boolean pos = t == PacketType.Play.Client.POSITION || t == PacketType.Play.Client.POSITION_LOOK;
                boolean rot = t == PacketType.Play.Client.LOOK || t == PacketType.Play.Client.POSITION_LOOK;
                PacketContainer pc = e.getPacket();
                double x = 0, y = 0, z = 0;
                if (pos) {
                    x = pc.getDoubles().read(0);
                    y = pc.getDoubles().read(1);
                    z = pc.getDoubles().read(2);
                }
                boolean ground = pc.getBooleans().read(0);
                Q q = queues.computeIfAbsent(e.getPlayer().getUniqueId(), k -> new Q());
                if (q.n.get() > 300) {
                    q.q.clear();
                    q.n.set(0);
                }
                q.q.add(new Pkt(System.nanoTime() / 1_000_000L, pos, rot, ground, x, y, z));
                q.n.incrementAndGet();
            } catch (RuntimeException ex) {
                // Netzwerk-Thread: ein Fehler hier darf das Paket nie beeinflussen
            }
        }
    }

    // ------------------------------------------------------------------ Hauptthread

    private P state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new P());
    }

    private void drain() {
        long delay = Math.max(0, plugin.getConfig().getInt("movement.packet-delay-ms", 80));
        boolean skipBedrock = plugin.getConfig().getBoolean("movement.skip-bedrock", true);
        long nowMs = System.nanoTime() / 1_000_000L;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Q q = queues.get(p.getUniqueId());
            if (q == null || q.q.isEmpty()) continue;
            P st = state(p);
            boolean skip = plugin.isBypassed(p) || skipBedrock && plugin.isBedrockRelaxed(p) || p.isDead();
            Pkt k;
            st.stop = false;
            while ((k = q.q.peek()) != null && nowMs - k.ms() >= delay) {
                q.q.poll();
                q.n.decrementAndGet();
                if (skip || nowMs - k.ms() > 1500) {
                    st.init = false;
                    continue;
                }
                try {
                    process(p, st, k);
                } catch (RuntimeException ex) {
                    st.init = false;
                    long t = System.nanoTime();
                    if (lastErrorLog == 0 || t - lastErrorLog > 10_000_000_000L) {
                        lastErrorLog = t;
                        plugin.getLogger().warning("Paket-Movement-Check Fehler: " + ex);
                    }
                }
                if (st.stop) break;
            }
        }
        shapeCache.clear();
    }

    private boolean on(String key) {
        return plugin.getConfig().getBoolean("movement." + key + ".enabled", true) && !plugin.handedToGrim(key);
    }

    private double weight(String key, double def) {
        return plugin.getConfig().getDouble("movement." + key + ".weight", def);
    }

    private void process(Player p, P st, Pkt k) {
        World w = p.getWorld();
        if (k.ms() < st.ignoreUntil || !st.init || !w.getUID().equals(st.world)) {
            seed(p, st, k, w);
            return;
        }
        if (k.pos() && (!Double.isFinite(k.x()) || !Double.isFinite(k.y()) || !Double.isFinite(k.z())
                || Math.abs(k.x()) > 3.0E7 || Math.abs(k.z()) > 3.0E7 || Math.abs(k.y()) > 3.0E7)) return;
        double ox = st.x, oy = st.y, oz = st.z;
        boolean dup = k.pos() && k.rot() && !st.dup && st.lastFly != Long.MIN_VALUE && k.ms() - st.lastFly < 45
                && Math.abs(k.x() - ox) < 1e-7 && Math.abs(k.y() - oy) < 1e-7 && Math.abs(k.z() - oz) < 1e-7;
        st.dup = dup;
        st.lastFly = k.ms();
        if (!dup) st.wasSupported = st.curSupported;
        if (k.pos()) {
            st.px = ox;
            st.py = oy;
            st.pz = oz;
            st.x = k.x();
            st.y = k.y();
            st.z = k.z();
            st.dx = st.x - ox;
            st.dy = st.y - oy;
            st.dz = st.z - oz;
        } else {
            st.dx = st.dy = st.dz = 0;
        }
        st.ground = k.ground();
        if (!dup) {
            st.curSupported = supportedMoving(w, st.px, st.py, st.pz, st.x, st.y, st.z)
                    || k.ground() && supportedByEntity(p, st.x, st.y, st.z);
        }

        if (dup) return;
        // Timer: Pakete pro Sekunde
        if (on("timer") && st.rate.record(k.ms(), 24, 3)) {
            reporter.report(p, "Timer", weight("timer", 3.0), "zu viele Bewegungspakete pro Sekunde (>24/s ueber mehrere Sekunden)");
            setback(p, st);
            return;
        }
        if (!k.pos()) return;

        observe(p, st, w, k);
        boolean flagged = false;
        if (on("blink")) flagged = blink(p, st, w, k);
        if (!flagged && on("nofall")) flagged = noFall(p, st, w, k);
        if (!flagged && on("highjump")) flagged = highJump(p, st, w, k);
        if (!flagged && on("airjump")) flagged = airJump(p, st, w, k);
        if (!flagged && on("longjump")) flagged = longJump(p, st, w, k);
        if (!flagged && on("strafe")) flagged = strafe(p, st, w, k);
        if (!flagged && on("noweb")) flagged = noWeb(p, st, w, k);
        if (!flagged && on("noclip")) flagged = noClip(p, st, w, k);
        if (!flagged && on("velocity")) flagged = velocity(p, st, w, k);
        if (flagged) {
            setback(p, st);
        } else if (st.curSupported && st.ground && clear(w, st.x, st.y, st.z, p.getHeight())) {
            st.safe = new Location(w, st.x, st.y, st.z, p.getLocation().getYaw(), p.getLocation().getPitch());
        }
    }

    private void seed(Player p, P st, Pkt k, World w) {
        st.world = w.getUID();
        if (k.pos()) {
            st.x = st.px = k.x();
            st.y = st.py = k.y();
            st.z = st.pz = k.z();
        } else {
            Location l = p.getLocation();
            st.x = st.px = l.getX();
            st.y = st.py = l.getY();
            st.z = st.pz = l.getZ();
        }
        st.dx = st.dy = st.dz = 0;
        st.init = true;
        st.dup = false;
        st.lastFly = k.ms();
        st.curSupported = st.wasSupported = supportedAt(w, st.x, st.y, st.z);
        st.fallen = 0;
        st.airSince = Long.MIN_VALUE;
        st.lastDy = null;
        st.strafeHas = false;
        st.webTicks = 0;
        st.climbed = 0;
        st.velPending = false;
        st.lastPosMs = Long.MIN_VALUE;
        for (Ev e : new Ev[]{st.evFall, st.evHigh, st.evLong, st.evAir, st.evStrafe, st.evWeb, st.evClip, st.evVel, st.evBlink}) e.reset();
    }

    private void setback(Player p, P st) {
        if (!plugin.getConfig().getBoolean("movement.setback", true) || st.safe == null
                || !st.safe.getWorld().getUID().equals(p.getWorld().getUID())) return;
        Location back = st.safe.clone();
        back.setYaw(p.getLocation().getYaw());
        back.setPitch(p.getLocation().getPitch());
        st.ownTeleport = true;
        p.teleport(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
        st.ownTeleport = false;
        p.setFallDistance(0);
        Q q = queues.get(p.getUniqueId());
        if (q != null) {
            q.q.clear();
            q.n.set(0);
        }
        st.init = false;
        st.ignoreUntil = System.nanoTime() / 1_000_000L + 400;
        st.stop = true; // restliche Pakete dieses Spielers in diesem Tick verwerfen
    }

    // ------------------------------------------------------------------ Hilfen (Umgebung)

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    private boolean loaded(World w, double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || Math.abs(x) > 3.0E7 || Math.abs(z) > 3.0E7) return false;
        for (int cx = floor(x - .3) >> 4; cx <= floor(x + .3) >> 4; cx++) {
            for (int cz = floor(z - .3) >> 4; cz <= floor(z + .3) >> 4; cz++) {
                if (!w.isChunkLoaded(cx, cz)) return false;
            }
        }
        return true;
    }

    private List<BoundingBox> boxes(World w, int x, int y, int z) {
        if (y < w.getMinHeight() || y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) return List.of();
        if (cacheWorld == null || !cacheWorld.equals(w.getUID())) {
            shapeCache.clear();
            cacheWorld = w.getUID();
        }
        long key = ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) (y - w.getMinHeight());
        List<BoundingBox> list = shapeCache.get(key);
        if (list == null) {
            list = w.getBlockAt(x, y, z).getCollisionShape().getBoundingBoxes().stream()
                    .map(b -> b.clone().shift(x, y, z)).toList();
            shapeCache.put(key, list);
        }
        return list;
    }

    private Material type(World w, int x, int y, int z) {
        if (y < w.getMinHeight() || y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) return Material.AIR;
        return w.getBlockAt(x, y, z).getType();
    }

    private static boolean supports(double x, double y, double z, BoundingBox b) {
        return y >= b.getMaxY() - .0625 && y - b.getMaxY() <= .09
                && x + .3001 > b.getMinX() && x - .3001 < b.getMaxX() && z + .3001 > b.getMinZ() && z - .3001 < b.getMaxZ();
    }

    /** Steht jemand an dieser Position auf einem Block? */
    private boolean supportedAt(World w, double x, double y, double z) {
        if (!loaded(w, x, z)) return false;
        for (int bx = floor(x - .3001); bx <= floor(x + .3001); bx++) {
            for (int bz = floor(z - .3001); bz <= floor(z + .3001); bz++) {
                for (int by = floor(y) - 2; by <= floor(y); by++) {
                    for (BoundingBox b : boxes(w, bx, by, bz)) if (supports(x, y, z, b)) return true;
                }
            }
        }
        return false;
    }

    /** Wie supportedAt, prueft aber auch Zwischenpositionen der Bewegung (Kanten, Ecken). */
    private boolean supportedMoving(World w, double px, double py, double pz, double x, double y, double z) {
        if (supportedAt(w, x, y, z)) return true;
        return supportedAt(w, px, y, pz) || supportedAt(w, x, y, pz) || supportedAt(w, px, y, z)
                || supportedAt(w, (px + x) * .5, y, (pz + z) * .5);
    }

    /** Boote und Shulker sind Boden, obwohl sie keine Bloecke sind. */
    private boolean supportedByEntity(Player p, double x, double y, double z) {
        for (Entity e : p.getNearbyEntities(2.0, 2.0, 2.0)) {
            if (e instanceof Boat || e instanceof Shulker) {
                BoundingBox b = e.getBoundingBox();
                if (x + .35 >= b.getMinX() && x - .35 <= b.getMaxX() && z + .35 >= b.getMinZ() && z - .35 <= b.getMaxZ()
                        && y >= b.getMinY() - .2 && y <= b.getMaxY() + .25) return true;
            }
        }
        return false;
    }

    private boolean clear(World w, double x, double y, double z, double height) {
        if (!loaded(w, x, z)) return false;
        BoundingBox body = new BoundingBox(x - .299, y + .001, z - .299, x + .299, y + height - .001, z + .299);
        for (int bx = floor(body.getMinX()); bx <= floor(body.getMaxX()); bx++) {
            for (int bz = floor(body.getMinZ()); bz <= floor(body.getMaxZ()); bz++) {
                for (int by = floor(body.getMinY()) - 1; by <= floor(body.getMaxY()); by++) {
                    for (BoundingBox b : boxes(w, bx, by, bz)) if (body.overlaps(b)) return false;
                }
            }
        }
        return true;
    }

    private static boolean specialBlock(Material m) {
        if (m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN || m == Material.POWDER_SNOW
                || m == Material.COBWEB) return true;
        String n = m.name();
        return n.contains("VINE") || n.contains("LADDER") || n.contains("SCAFFOLDING");
    }

    private boolean touchesSpecial(World w, double x, double y, double z, double height) {
        for (int bx = floor(x - .3001); bx <= floor(x + .3001); bx++) {
            for (int bz = floor(z - .3001); bz <= floor(z + .3001); bz++) {
                for (int by = floor(y - .05); by <= floor(y + Math.max(1.0, height)); by++) {
                    if (specialBlock(type(w, bx, by, bz))) return true;
                }
            }
        }
        return false;
    }

    private boolean touchesLiquid(World w, double x, double y, double z, double minOff, double maxOff) {
        for (int bx = floor(x - .3001); bx <= floor(x + .3001); bx++) {
            for (int bz = floor(z - .3001); bz <= floor(z + .3001); bz++) {
                for (int by = floor(y + minOff); by <= floor(y + maxOff); by++) {
                    Material m = type(w, bx, by, bz);
                    if (m == Material.WATER || m == Material.LAVA) return true;
                }
            }
        }
        return false;
    }

    private boolean exceptionalCollision(World w, double x, double y, double z) {
        int cx = floor(x), cy = floor(y), cz = floor(z);
        for (int bx = cx - 1; bx <= cx + 1; bx++) {
            for (int bz = cz - 1; bz <= cz + 1; bz++) {
                for (int by = cy - 1; by <= cy + 1; by++) {
                    Material m = type(w, bx, by, bz);
                    if (m == Material.MOVING_PISTON || m == Material.PISTON_HEAD || m == Material.HONEY_BLOCK) return true;
                }
            }
        }
        return false;
    }

    private double bounceFactor(World w, double x, double y, double z) {
        double factor = 0;
        for (double d : new double[]{-.05, -.55}) {
            int by = floor(y + d);
            for (int bx = floor(x - .35); bx <= floor(x + .35); bx++) {
                for (int bz = floor(z - .35); bz <= floor(z + .35); bz++) {
                    Material m = type(w, bx, by, bz);
                    if (m == Material.SLIME_BLOCK) return 1.0;
                    if (m.name().endsWith("_BED")) factor = Math.max(factor, .66);
                }
            }
        }
        return factor;
    }

    private boolean hasIce(World w, double x, double y, double z) {
        for (double d : new double[]{-.05, -.55, -.85}) {
            int by = floor(y + d);
            for (int bx = floor(x - .35); bx <= floor(x + .35); bx++) {
                for (int bz = floor(z - .35); bz <= floor(z + .35); bz++) {
                    if (type(w, bx, by, bz).name().contains("ICE")) return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ Hilfen (Spieler)

    private double attr(Player p, Attribute a, double fallback) {
        AttributeInstance i = p.getAttribute(a);
        double v = i == null ? fallback : i.getValue();
        return Double.isFinite(v) ? v : fallback;
    }

    private boolean mode(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR || p.getAllowFlight() || p.isFlying() || p.isGliding()
                || p.isInsideVehicle() || p.isRiptiding() || p.isSleeping();
    }

    private double speedMultiplier(Player p) {
        double mult = Math.max(1, Math.max(attr(p, Attribute.MOVEMENT_SPEED, .1) / .1, p.getWalkSpeed() / .2));
        if (p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE)) mult = Math.max(mult, 2.2);
        ItemStack boots = p.getInventory().getBoots();
        if (boots != null) {
            int soul = boots.getEnchantmentLevel(Enchantment.SOUL_SPEED);
            if (soul > 0) mult = Math.max(mult, 1.0 + 0.3 + soul * 0.15);
        }
        return mult;
    }

    private double jump(Player p) {
        double j = attr(p, Attribute.JUMP_STRENGTH, .42);
        PotionEffect boost = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
        return j + (boost == null ? 0 : .1 * (boost.getAmplifier() + 1));
    }

    private double allowance(Player p, P st, long now) {
        if (st.impMs == Long.MIN_VALUE) return 0;
        long age = Math.max(0, now - st.impMs);
        long transit = Math.min(500, Math.max(0, p.getPing()) + 100L);
        if (age >= 1600 + transit) {
            st.impMs = Long.MIN_VALUE;
            return 0;
        }
        double base = Math.max(.35, st.impH);
        if (age <= transit + 450) return base;
        return base * Math.pow(.91, Math.max(0, age - (transit + 450)) / 50.0);
    }

    private double verticalAllowance(Player p, P st, long now) {
        if (st.impMs == Long.MIN_VALUE) return 0;
        long age = Math.max(0, now - st.impMs);
        long transit = Math.min(500, Math.max(0, p.getPing()) + 100L);
        if (age >= 1600 + transit) return 0;
        double base = Math.max(.42, st.impV);
        if (age <= transit + 550) return base;
        return base * Math.pow(.93, Math.max(0, age - (transit + 550)) / 50.0);
    }

    private void impulse(Player p, double h, double v) {
        P st = state(p);
        long now = System.nanoTime() / 1_000_000L;
        if (st.impMs != Long.MIN_VALUE && now - st.impMs < 1200) {
            h = Math.max(h, st.impH);
            v = Math.max(v, st.impV);
        }
        st.impH = h;
        st.impV = v;
        st.impMs = now;
    }

    /** Dinge, die nicht normal laufen: Fliegen, Fluessigkeiten, Netze, besondere Attribute, Effekte. */
    private boolean ordinary(Player p, World w, P st) {
        return mode(p) || !loaded(w, st.x, st.z) || touchesSpecial(w, st.x, st.y, st.z, p.getHeight())
                || exceptionalCollision(w, st.x, st.y, st.z)
                || p.hasPotionEffect(PotionEffectType.LEVITATION) || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || Math.abs(attr(p, Attribute.GRAVITY, .08) - .08) > 1e-6
                || Math.abs(attr(p, Attribute.SCALE, 1) - 1) > 1e-6;
    }

    private boolean secondary(Player p, World w, P st, Pkt k) {
        return ordinary(p, w, st) || k.ms() < st.specialUntil || k.ms() < st.bridgeUntil
                || allowance(p, st, k.ms()) > .02 || verticalAllowance(p, st, k.ms()) > .02;
    }

    private void observe(Player p, P st, World w, Pkt k) {
        long now = k.ms();
        if (mode(p) || touchesSpecial(w, st.x, st.y, st.z, p.getHeight())) st.specialUntil = now + 500;
        if (st.curSupported && bounceFactor(w, st.x, st.y, st.z) > 0) st.specialUntil = now + 1500;
        if (hasIce(w, st.x, st.y, st.z)) st.iceUntil = now + 1000;
        if (!clear(w, st.x, st.y + .25, st.z, p.getHeight())) st.ceilingUntil = now + 500;
    }

    private void cleanup(P st) {
        st.fallen = 0;
        st.airSince = Long.MIN_VALUE;
        st.lastDy = null;
        st.strafeHas = false;
        st.webTicks = 0;
        st.climbed = 0;
        st.velPending = false;
        st.lastPosMs = Long.MIN_VALUE;
        for (Ev e : new Ev[]{st.evFall, st.evHigh, st.evLong, st.evAir, st.evStrafe, st.evWeb, st.evClip, st.evVel, st.evBlink}) e.reset();
    }

    // ------------------------------------------------------------------ Checks

    private boolean blink(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k)) {
            st.lastPosMs = Long.MIN_VALUE;
            st.evBlink.reset();
            return false;
        }
        long before = st.lastPosMs;
        st.lastPosMs = k.ms();
        if (before == Long.MIN_VALUE) return false;
        long gap = k.ms() - before;
        if (gap <= 350) return false;
        double dist = Math.hypot(st.dx, st.dz);
        double mult = speedMultiplier(p);
        boolean bad = gap < 5000 && dist > (gap / 50.0 + 2) * .8 * mult;
        if (st.evBlink.record(bad, dist > 4.0 * mult, 2)) {
            st.evBlink.reset();
            reporter.report(p, "Blink", weight("blink", 4.0),
                    String.format(Locale.ROOT, "%.1f Blöcke nach %d ms Pause", dist, gap));
            return true;
        }
        return false;
    }

    private boolean noFall(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k)) {
            st.fallen = 0;
            st.evFall.reset();
            return false;
        }
        boolean supported = st.curSupported;
        if (supported || st.wasSupported) {
            double prev = st.fallen;
            st.fallen = 0;
            if (prev > 3.2) st.evFall.record(false, false, 2);
            return false;
        }
        double distance = st.dy < 0 ? st.fallen - st.dy : 0;
        if (k.ground() && (distance > 2.0 || (st.dy < -.15 && distance > 1.0))) {
            st.fallen = 0;
            if (st.evFall.record(true, distance > 5.0, 2)) {
                st.evFall.reset();
                reporter.report(p, "NoFall", weight("nofall", 3.0),
                        String.format(Locale.ROOT, "onGround nach %.1f Blöcken Fall ohne Boden", distance));
                return true;
            }
        } else {
            st.fallen = distance;
        }
        return false;
    }

    private boolean highJump(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k)) {
            st.evHigh.reset();
            return false;
        }
        if (st.dy <= 0 || supportedAt(w, st.x, st.y, st.z)) return false;
        double limit = jump(p) + .05;
        if (st.dy > limit) {
            if (st.evHigh.record(true, st.dy > limit + .25, 2)) {
                st.evHigh.reset();
                reporter.report(p, "HighJump", weight("highjump", 3.0),
                        String.format(Locale.ROOT, "Aufstieg %.2f in einem Tick (Limit %.2f)", st.dy, limit));
                return true;
            }
        } else if (st.wasSupported && st.dy > .1) {
            st.evHigh.record(false, false, 2);
        }
        return false;
    }

    private boolean airJump(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k)) {
            st.lastDy = null;
            st.evAir.reset();
            return false;
        }
        Double last = st.lastDy;
        st.lastDy = st.dy;
        if (st.curSupported) {
            if (!st.wasSupported && last != null && last < 0) st.evAir.record(false, false, 2);
            return false;
        }
        if (st.wasSupported || last == null) return false;
        boolean reverse = last <= -.02 && st.dy > .08;
        boolean boost = st.dy > last + .08 && st.dy > .18;
        if (reverse || boost) {
            if (st.evAir.record(true, st.dy > jump(p) + .1, 2)) {
                st.evAir.reset();
                reporter.report(p, "AirJump", weight("airjump", 3.0),
                        String.format(Locale.ROOT, "Sprung in der Luft (dy %.2f nach %.2f)", st.dy, last));
                return true;
            }
        }
        return false;
    }

    private boolean longJump(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k) || k.ms() < st.iceUntil || k.ms() < st.ceilingUntil) {
            st.airSince = Long.MIN_VALUE;
            st.evLong.reset();
            return false;
        }
        double horizontal = Math.hypot(st.dx, st.dz);
        if (st.curSupported) {
            if (st.airSince != Long.MIN_VALUE) st.evLong.record(false, false, 3);
            st.airSince = Long.MIN_VALUE;
            st.launchSpeed = horizontal;
            return false;
        }
        if (st.airSince == Long.MIN_VALUE) st.airSince = k.ms();
        double mult = speedMultiplier(p);
        double limit = Math.max(.62 * mult, st.launchSpeed);
        long air = k.ms() - st.airSince;
        boolean bad = (air > 450 && st.dy > -.5 && horizontal > limit + .14) || horizontal > limit + .25 * mult;
        if (bad && st.evLong.record(true, horizontal > limit + .45 * mult, 3)) {
            st.evLong.reset();
            reporter.report(p, "LongJump", weight("longjump", 3.0),
                    String.format(Locale.ROOT, "%.2f Blöcke/Tick in der Luft (Limit %.2f)", horizontal, limit));
            return true;
        }
        return false;
    }

    private boolean strafe(Player p, P st, World w, Pkt k) {
        if (secondary(p, w, st, k)) {
            st.strafeHas = false;
            st.evStrafe.reset();
            return false;
        }
        double x = st.dx, z = st.dz;
        int air = st.curSupported ? 0 : (st.strafeHas ? st.strafeAir + 1 : 1);
        boolean had = st.strafeHas;
        double ox = st.strafeX, oz = st.strafeZ;
        st.strafeHas = true;
        st.strafeX = x;
        st.strafeZ = z;
        st.strafeAir = air;
        boolean bad = had && air > 4 && Math.hypot(x, z) > Math.hypot(ox, oz) + .03
                && Math.hypot(x - ox * .91, z - oz * .91) > .1 * speedMultiplier(p);
        if (st.evStrafe.record(bad, false, 4)) {
            st.evStrafe.reset();
            reporter.report(p, "Strafe", weight("strafe", 3.0), "Richtungswechsel in der Luft");
            return true;
        }
        return false;
    }

    private boolean inWeb(World w, double x, double y, double z, double height) {
        for (int bx = floor(x - .299); bx <= floor(x + .299); bx++) {
            for (int bz = floor(z - .299); bz <= floor(z + .299); bz++) {
                for (int by = floor(y + .001); by <= floor(y + height - .001); by++) {
                    if (type(w, bx, by, bz) == Material.COBWEB) return true;
                }
            }
        }
        return false;
    }

    private boolean noWeb(Player p, P st, World w, Pkt k) {
        long now = k.ms();
        if (mode(p) || !loaded(w, st.x, st.z) || allowance(p, st, now) > .02 || verticalAllowance(p, st, now) > .02) {
            st.webTicks = 0;
            st.climbed = 0;
            st.evWeb.reset();
            return false;
        }
        double height = p.getHeight();
        boolean inside = inWeb(w, st.x, st.y, st.z, height);
        boolean was = inWeb(w, st.px, st.py, st.pz, height);
        if (!inside || !was) {
            st.webTicks = 0;
            st.climbed = 0;
            st.evWeb.record(false, false, 3);
            return false;
        }
        st.webTicks++;
        double mult = speedMultiplier(p);
        double speed = Math.hypot(st.dx, st.dz);
        double dy = st.dy;
        if (dy > 0) st.climbed += dy;
        else if (st.curSupported) st.climbed = 0;
        else st.climbed = Math.max(0, st.climbed + dy);
        boolean bad = speed > .1 * mult || dy > .035 || dy < -.12 || (st.webTicks >= 3 && st.climbed > .2);
        boolean severe = speed > .22 * mult || dy > .15 || st.climbed > .6;
        if (st.evWeb.record(bad, severe, 3)) {
            st.evWeb.reset();
            st.climbed = 0;
            reporter.report(p, "NoWeb", weight("noweb", 3.0),
                    String.format(Locale.ROOT, "bewegt sich im Netz (%.2f/Tick, dy %.2f)", speed, dy));
            return true;
        }
        return false;
    }

    private static boolean ignoredForClip(Material m) {
        if (m == null || m.isAir() || m == Material.WATER || m == Material.LAVA || m == Material.COBWEB
                || m == Material.POWDER_SNOW || m == Material.SOUL_SAND || m == Material.FARMLAND
                || m == Material.DIRT_PATH || m == Material.MOVING_PISTON || m == Material.PISTON_HEAD
                || m == Material.HONEY_BLOCK || m == Material.SLIME_BLOCK || m == Material.SCAFFOLDING) return true;
        String n = m.name();
        return n.contains("DOOR") || n.contains("GATE") || n.contains("SLAB") || n.contains("STAIRS")
                || n.contains("FENCE") || n.contains("WALL") || n.contains("SNOW") || n.contains("CARPET")
                || n.contains("BED") || n.contains("CHEST") || n.contains("SHULKER") || n.contains("LADDER")
                || n.contains("VINE") || n.contains("PANE") || n.contains("BARS");
    }

    private boolean coreBlocked(World w, double x, double y, double z, double r, double minOff, double maxOff) {
        if (maxOff <= minOff) return false;
        BoundingBox core = new BoundingBox(x - r, y + minOff, z - r, x + r, y + maxOff, z + r);
        for (int bx = floor(core.getMinX()); bx <= floor(core.getMaxX()); bx++) {
            for (int bz = floor(core.getMinZ()); bz <= floor(core.getMaxZ()); bz++) {
                for (int by = floor(core.getMinY()); by <= floor(core.getMaxY()); by++) {
                    if (ignoredForClip(type(w, bx, by, bz))) continue;
                    for (BoundingBox b : boxes(w, bx, by, bz)) if (core.overlaps(b)) return true;
                }
            }
        }
        return false;
    }

    private boolean solidBlocked(World w, double fx, double fy, double fz, double tx, double ty, double tz,
                                 double r, double minOff, double maxOff) {
        if (!loaded(w, tx, tz)) return false;
        if (!loaded(w, fx, fz)) return coreBlocked(w, tx, ty, tz, r, minOff, maxOff);
        double dx = tx - fx, dy = ty - fy, dz = tz - fz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(1, Math.min(24, (int) Math.ceil(dist / .22)));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            if (coreBlocked(w, fx + dx * t, fy + dy * t, fz + dz * t, r, minOff, maxOff)) return true;
        }
        return false;
    }

    private boolean noClip(Player p, P st, World w, Pkt k) {
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR || p.isInsideVehicle() || p.isGliding()
                || p.isSleeping() || !loaded(w, st.x, st.z) || exceptionalCollision(w, st.x, st.y, st.z)
                || k.ms() < st.bridgeUntil) {
            st.armed = true;
            st.evClip.reset();
            return false;
        }
        boolean low = p.isSwimming() || p.isRiptiding() || p.getHeight() <= 1.1
                || touchesLiquid(w, st.x, st.y, st.z, -.3, .8) || touchesLiquid(w, st.px, st.py, st.pz, -.3, .8);
        double minOff = low ? .08 : .25;
        double maxOff = low ? .38 : Math.max(.8, p.getHeight() - .15);
        boolean swept = solidBlocked(w, st.px, st.py, st.pz, st.x, st.y, st.z, .22, minOff, maxOff);
        boolean atBlocked = coreBlocked(w, st.x, st.y, st.z, .22, minOff, maxOff);
        if (!swept && !atBlocked) {
            st.armed = true;
            st.evClip.record(false, false, 2);
            return false;
        }
        double distance = Math.sqrt(st.dx * st.dx + st.dy * st.dy + st.dz * st.dz);
        boolean prevClear = !coreBlocked(w, st.px, st.py, st.pz, .22, minOff, maxOff);
        if (!st.armed && !prevClear && distance <= .05) return false;
        boolean bad = swept || distance > .05;
        if (st.evClip.record(bad, swept && (prevClear || distance > .35), 2)) {
            st.evClip.reset();
            st.armed = false;
            reporter.report(p, "NoClip", weight("noclip", 4.0),
                    String.format(Locale.ROOT, "bewegt sich durch feste Blöcke (%.2f)", distance));
            return true;
        }
        return false;
    }

    private boolean velocity(Player p, P st, World w, Pkt k) {
        if (!st.velPending) return false;
        if (ordinary(p, w, st) || !clear(w, st.x, st.y + Math.min(.6, st.velVertical), st.z, p.getHeight())
                || attr(p, Attribute.KNOCKBACK_RESISTANCE, 0) >= .99) {
            st.velPending = false;
            st.evVel.reset();
            return false;
        }
        double required = Math.min(.1, st.velVertical * .45);
        if (st.dy >= required) {
            st.velPending = false;
            st.evVel.reset();
            return false;
        }
        if (k.ms() < st.velDue) return false;
        st.velSamples++;
        if (k.ms() < st.velExpires) return false;
        st.velPending = false;
        if (st.velSamples < 5) return false;
        if (st.evVel.record(true, false, 2)) {
            st.evVel.reset();
            reporter.report(p, "Velocity", weight("velocity", 3.0), "keine Reaktion auf Rückstoß (Anti-Knockback)");
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ Ereignisse (Hauptthread)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        Player p = e.getPlayer();
        var v = e.getVelocity();
        double h = Math.hypot(v.getX(), v.getZ());
        impulse(p, Math.max(.25, h), Math.max(.42, v.getY()));
        P st = state(p);
        if (v.getY() >= .08 && p.getPing() <= 500) {
            long now = System.nanoTime() / 1_000_000L;
            st.velPending = true;
            st.velVertical = v.getY();
            st.velDue = now + Math.max(100, p.getPing() + 50L) + 80; // plus Verzoegerung der Paketverarbeitung
            st.velExpires = st.velDue + 600;
            st.velSamples = 0;
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) impulse(p, .45, .45);
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        state(e.getPlayer()).bridgeUntil = System.nanoTime() / 1_000_000L + 600;
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        state(e.getPlayer()).bridgeUntil = System.nanoTime() / 1_000_000L + 600;
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        P st = state(e.getPlayer());
        if (st.ownTeleport) return;
        st.init = false;
        st.safe = null;
        st.ignoreUntil = System.nanoTime() / 1_000_000L + 1000;
        Q q = queues.get(e.getPlayer().getUniqueId());
        if (q != null) {
            q.q.clear();
            q.n.set(0);
        }
        cleanup(st);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        P st = state(e.getPlayer());
        st.init = false;
        st.safe = null;
        st.ignoreUntil = System.nanoTime() / 1_000_000L + 2000;
        cleanup(st);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        P st = state(e.getPlayer());
        st.init = false;
        st.ignoreUntil = System.nanoTime() / 1_000_000L + 3000;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
        queues.remove(e.getPlayer().getUniqueId());
    }
}
