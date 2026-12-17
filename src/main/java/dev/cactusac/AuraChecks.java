package dev.cactusac;

import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * ChestAura und BedAura: Behaelter oeffnen, Betten benutzen oder abbauen, ohne dass man sie erreichen oder sehen
 * koennte (durch Waende, ausserhalb der Reichweite) oder in unmoeglicher Folge.
 *
 * Der Vanilla-Server prueft bei Interaktionen nur die Entfernung (Reichweite + 1 Block), aber keine Sichtlinie. Hier
 * wird zusaetzlich geprueft:
 *  - Reichweite: Abstand der Augen zur naechsten Stelle des Blocks gegen BLOCK_INTERACTION_RANGE + Spielraum;
 *  - Sichtlinie: von den Augen zu 55 Punkten am Block (Mitte und ein 3x3-Raster je Seite) wird ein Strahl wie beim Client
 *    (auch durch Gras und Blumen blockiert) gezogen; trifft keiner den Block zuerst, liegt etwas dazwischen;
 *  - Rate: zu viele verschiedene Behaelter oder Betten pro Sekunde (automatisches Abgrasen der Umgebung).
 *
 * Bei einem Treffer wird die Aktion verhindert (movement.aura.cancel, Standard an): das Oeffnen bzw. Abbauen wird
 * abgebrochen, unabhaengig von movement.alert-only. Das ist der eigentliche Schutz, etwa in BedWars (Bett durch
 * Bloecke abbauen), die Meldung folgt alert-only.
 *
 * Eigene Umsetzung (siehe NOTICE.md). Nur Hauptthread.
 */
final class AuraChecks implements Listener {

    private final CactusAC plugin;
    private final MovementChecks reporter;
    private final Map<UUID, ArrayDeque<long[]>> chestOpens = new HashMap<>();
    private final Map<UUID, ArrayDeque<long[]>> bedUses = new HashMap<>();
    private final Map<UUID, long[]> fails = new HashMap<>();

    AuraChecks(CactusAC plugin, MovementChecks reporter) {
        this.plugin = plugin;
        this.reporter = reporter;
    }

    private static boolean container(Material m) {
        return m == Material.CHEST || m == Material.TRAPPED_CHEST || m == Material.ENDER_CHEST || m == Material.BARREL
                || Tag.SHULKER_BOXES.isTagged(m) || m == Material.FURNACE || m == Material.BLAST_FURNACE
                || m == Material.SMOKER || m == Material.HOPPER || m == Material.DISPENSER || m == Material.DROPPER
                || m == Material.BREWING_STAND || m == Material.CRAFTER;
    }

    private boolean enabled(Player p) {
        if (!plugin.getConfig().getBoolean("movement.aura.enabled", true)) return false;
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return false;
        return p.getGameMode() != GameMode.SPECTATOR;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        Material m = b.getType();
        boolean bed = Tag.BEDS.isTagged(m);
        boolean box = container(m);
        if (!bed && !box) return;
        Player p = e.getPlayer();
        if (!enabled(p)) return;
        // Wer mit Block in der Hand schleicht, setzt nur einen Block neben die Kiste
        if (p.isSneaking() && e.useItemInHand() != Event.Result.DENY && e.getItem() != null && e.getItem().getType().isBlock()) return;
        String name = bed ? "BedAura" : "ChestAura";
        if (check(p, b, name, bed ? "Bett" : "Behälter")) {
            if (plugin.getConfig().getBoolean("movement.aura.cancel", true)) e.setCancelled(true);
            return;
        }
        // Rate: viele verschiedene Ziele in kurzer Zeit
        var cfg = plugin.getConfig();
        int max = bed ? cfg.getInt("movement.aura.bed-max-per-second", 12) : cfg.getInt("movement.aura.chest-max-per-second", 8);
        Map<UUID, ArrayDeque<long[]>> map = bed ? bedUses : chestOpens;
        ArrayDeque<long[]> q = map.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        long pos = ((long) b.getX() & 0x3FFFFFF) << 38 | ((long) b.getZ() & 0x3FFFFFF) << 12 | (b.getY() & 0xFFF);
        q.addLast(new long[]{now, pos});
        while (!q.isEmpty() && now - q.peekFirst()[0] > 1000) q.pollFirst();
        Set<Long> distinct = new HashSet<>();
        for (long[] v : q) distinct.add(v[1]);
        if (distinct.size() >= Math.max(2, max)) {
            q.clear();
            reporter.report(p, name, weight(), String.format(Locale.ROOT, "%d verschiedene %s in unter einer Sekunde",
                    distinct.size(), bed ? "Betten" : "Behälter"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Material m = b.getType();
        boolean bed = Tag.BEDS.isTagged(m);
        if (!bed && !container(m)) return;
        Player p = e.getPlayer();
        if (!enabled(p)) return;
        if (check(p, b, bed ? "BedAura" : "ChestAura", bed ? "Bett" : "Behälter")
                && plugin.getConfig().getBoolean("movement.aura.cancel", true)) {
            e.setCancelled(true);
        }
    }

    private double weight() {
        return plugin.getConfig().getDouble("movement.aura.weight", 4.0);
    }

    /** Prueft Reichweite und Sichtlinie. true, wenn eine Meldung ausgeloest wurde. */
    private boolean check(Player p, Block b, String name, String what) {
        long now = System.currentTimeMillis();
        long[] f = fails.get(p.getUniqueId());
        if (f != null && now - f[0] <= 1000 && f[1] >= 8) {
            f[1]++;                                   // Flut von Fehlversuchen: ohne weitere Strahlen abbrechen
            return true;
        }
        boolean failed = checkOnce(p, b, name, what);
        if (failed) {
            if (f == null || now - f[0] > 1000) fails.put(p.getUniqueId(), new long[]{now, 1});
            else f[1]++;
        }
        return failed;
    }

    private boolean checkOnce(Player p, Block b, String name, String what) {
        Location eye = p.getEyeLocation();
        AttributeInstance a = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        double range = a != null ? a.getValue() : 4.5;
        double tolerance = plugin.getConfig().getDouble("movement.aura.reach-tolerance", 0.6);
        double dist = distance(eye, b.getBoundingBox());
        if (dist > range + tolerance) {
            reporter.report(p, name, weight(), String.format(Locale.ROOT, "%s zu weit weg (%.2f, erlaubt %.2f)",
                    what, dist, range + tolerance));
            return true;
        }
        String blocked = obstruction(p, eye, b);
        if (blocked != null) {
            reporter.report(p, name, weight(), what + " durch Blöcke hindurch (davor: " + blocked + ")");
            return true;
        }
        return false;
    }

    /** Abstand von den Augen zur naechsten Stelle der Box. */
    private static double distance(Location eye, BoundingBox box) {
        double dx = Math.max(Math.max(box.getMinX() - eye.getX(), 0), eye.getX() - box.getMaxX());
        double dy = Math.max(Math.max(box.getMinY() - eye.getY(), 0), eye.getY() - box.getMaxY());
        double dz = Math.max(Math.max(box.getMinZ() - eye.getZ(), 0), eye.getZ() - box.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** null, wenn mindestens ein Punkt am Block freie Sicht hat, sonst der erste verdeckende Block. */
    private String obstruction(Player p, Location eye, Block target) {
        World w = target.getWorld();
        Vector from = eye.toVector();
        Vector c = target.getLocation().toVector().add(new Vector(.5, .5, .5));
        double[] grid = {-.35, 0, .35};
        java.util.List<double[]> offsets = new java.util.ArrayList<>();
        offsets.add(new double[]{0, 0, 0});
        for (double u : grid) {
            for (double v : grid) {
                offsets.add(new double[]{.501, u, v});
                offsets.add(new double[]{-.501, u, v});
                offsets.add(new double[]{u, .501, v});
                offsets.add(new double[]{u, -.501, v});
                offsets.add(new double[]{u, v, .501});
                offsets.add(new double[]{u, v, -.501});
            }
        }
        String first = null;
        for (double[] o : offsets) {
            Vector point = c.clone().add(new Vector(o[0], o[1], o[2]));
            Vector dir = point.clone().subtract(from);
            double len = dir.length();
            if (len < 1e-6) return null;
            RayTraceResult r = w.rayTraceBlocks(eye, dir.normalize(), len + 0.05, FluidCollisionMode.NEVER, false);
            if (r == null || r.getHitBlock() == null) return null;       // Punkt ungehindert erreicht
            Block hit = r.getHitBlock();
            if (hit.equals(target) || sameKind(hit, target)) return null;  // zuerst der Block selbst (oder seine andere Haelfte)
            if (first == null) first = hit.getType().name() + " bei " + hit.getX() + "," + hit.getY() + "," + hit.getZ();
        }
        return first == null ? "unbekannt" : first;
    }

    /** Doppelkiste und Bett bestehen aus zwei Bloecken: die Nachbarhaelfte zaehlt als das Ziel. */
    private static boolean sameKind(Block hit, Block target) {
        if (Math.abs(hit.getX() - target.getX()) + Math.abs(hit.getY() - target.getY()) + Math.abs(hit.getZ() - target.getZ()) != 1) return false;
        Material a = hit.getType(), b = target.getType();
        return a == b || Tag.BEDS.isTagged(a) && Tag.BEDS.isTagged(b);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        chestOpens.remove(e.getPlayer().getUniqueId());
        bedUses.remove(e.getPlayer().getUniqueId());
        fails.remove(e.getPlayer().getUniqueId());
    }
}
