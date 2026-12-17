package dev.cactusac;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * AutoBlock-Erkennung, portiert aus Rain Anticheat (AutoBlockCheck.java). NUR ALERT, kein Kick.
 *
 * Original-Logik: "blockend" (altes Schild-/Schwert-Blocken mit Rechtsklick, 1.8-Mechanik) UND
 * gleichzeitig den Kopf auf einen anderen Spieler gerichtet, Tick für Tick gezählt. Legit-Blocken
 * passiert meist kurz und mit wechselndem Ziel; AutoBlock-Module halten das Blocken künstlich lange
 * exakt auf ein Ziel ausgerichtet.
 *
 * Diese Portierung läuft über den Einsatz eines Schwertes mit gehaltener Rechtsklick-Taste
 * (PlayerToggleSneakEvent eignet sich nicht, da es hier um "Item benutzen", nicht Sneak geht);
 * da Paper kein direktes "Blockt gerade"-Event hat, wird stattdessen Player#isBlocking() gepollt.
 */
final class AutoBlockCheck implements Listener {

    private final CactusAC plugin;
    private final Map<UUID, Integer> ticks = new HashMap<>();

    AutoBlockCheck(CactusAC plugin) {
        this.plugin = plugin;
        new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void tick() {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("autoblock.enabled", true)) return;
        int failTicks = cfg.getInt("autoblock.fail-ticks", 10);

        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) {
                ticks.remove(p.getUniqueId());
                continue;
            }
            boolean blockingAtTarget = p.isBlocking() && looksAtPlayer(p);
            if (blockingAtTarget) {
                int t = ticks.merge(p.getUniqueId(), 1, Integer::sum);
                if (t == failTicks + 1) {
                    plugin.combatFlag(p, "AutoBlock");
                    plugin.alert(p, "AutoBlock: blockt seit " + t + " Ticks durchgehend exakt auf einen Spieler");
                }
            } else {
                ticks.remove(p.getUniqueId());
            }
        }
    }

    /** Grobe Entsprechung zu EntityLivingBase#canEntityBeSeen + Blickrichtung aus dem Original. */
    private boolean looksAtPlayer(Player p) {
        for (org.bukkit.entity.Entity e : p.getNearbyEntities(6, 6, 6)) {
            if (e instanceof Player other && p.hasLineOfSight(other)) {
                org.bukkit.util.Vector to = other.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector());
                double angle = Math.toDegrees(p.getEyeLocation().getDirection().angle(to));
                if (angle < 15.0) return true;
            }
        }
        return false;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        ticks.remove(e.getPlayer().getUniqueId());
    }
}
