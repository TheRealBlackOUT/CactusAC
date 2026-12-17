package dev.cactusac;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Meldet typisches Xray-Grabverhalten (nur Alert an Staff, kein Kick).
 *
 * Gezählt werden nur VERSTECKTE Erze: Erze, die beim Abbau an keiner Seite an Luft, Glas oder
 * Wasser grenzen. Sichtbare Erze (Höhlen, Tunnelwände, Adern, bei denen der Nachbar schon
 * abgebaut ist) zählen nicht. Ein "direkter Tunnel" liegt vor, wenn zwischen zwei versteckten
 * Erzen kaum mehr Blöcke abgebaut wurden, als der Weg lang ist.
 * Erze, die Staff im Godmode als Honeypot platziert hat, lösen sofort einen Alert aus.
 */
final class XrayCheck implements Listener {

    private static final class Data {
        final ArrayDeque<double[]> hits = new ArrayDeque<>(); // {Zeit in ms, Punkte}
        Location lastOre;
        long lastOreTime;
        long lastAlert;
        int mined;
    }

    private final CactusAC plugin;
    private final Map<UUID, Data> data = new HashMap<>();

    XrayCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        FileConfiguration cfg = plugin.getConfig();

        // Honeypot-Erz: keine Drops, damit ein Cheater keinen echten Gewinn hat
        boolean planted = plugin.godMode().takePlanted(b);
        if (planted) e.setDropItems(false);

        if (!cfg.getBoolean("xray.enabled", true)) return;
        if (plugin.isBypassed(p)) return;
        if (p.getGameMode() != GameMode.SURVIVAL) return;

        Data d = data.computeIfAbsent(p.getUniqueId(), k -> new Data());
        Material m = b.getType();

        if (!OreUtil.isOre(m)) {
            if (d.mined < 100_000) d.mined++;
            return;
        }

        long now = System.currentTimeMillis();

        if (planted) {
            plugin.alert(p, String.format(Locale.ROOT,
                    "Honeypot-Erz abgebaut (%s bei %d/%d/%d), %d Blöcke seit dem letzten Erz gegraben",
                    m.name().toLowerCase(Locale.ROOT), b.getX(), b.getY(), b.getZ(), d.mined));
            d.lastOre = b.getLocation();
            d.lastOreTime = now;
            d.mined = 0;
            return;
        }

        // Sichtbare Erze zählen nicht
        if (OreUtil.isExposed(b)) return;

        long windowMs = cfg.getLong("xray.window-seconds", 300L) * 1000L;
        while (!d.hits.isEmpty() && now - (long) d.hits.peekFirst()[0] > windowMs) d.hits.pollFirst();

        int maxGap = cfg.getInt("xray.max-gap", 24);
        int slack = cfg.getInt("xray.slack", 3);
        boolean direct = false;
        if (d.lastOre != null && d.lastOre.getWorld() == b.getWorld() && now - d.lastOreTime <= windowMs) {
            int dist = Math.abs(d.lastOre.getBlockX() - b.getX())
                    + Math.abs(d.lastOre.getBlockY() - b.getY())
                    + Math.abs(d.lastOre.getBlockZ() - b.getZ());
            direct = dist <= maxGap && d.mined <= dist + slack;
        }
        d.hits.addLast(new double[]{now, direct ? 2.0 : 0.5});

        double sum = 0;
        int directCount = 0;
        for (double[] h : d.hits) {
            sum += h[1];
            if (h[1] >= 2.0) directCount++;
        }
        double alertScore = cfg.getDouble("xray.alert-score", 6.0);
        if (sum >= alertScore && now - d.lastAlert > 30_000L) {
            plugin.alert(p, String.format(Locale.ROOT,
                    "Xray-Muster: %d versteckte Erze, %d davon direkt von Erz zu Erz gegraben (Score %.1f in %d s)",
                    d.hits.size(), directCount, sum, windowMs / 1000L));
            d.lastAlert = now;
            d.hits.clear();
        }

        d.lastOre = b.getLocation();
        d.lastOreTime = now;
        d.mined = 0;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        data.remove(e.getPlayer().getUniqueId());
    }
}
