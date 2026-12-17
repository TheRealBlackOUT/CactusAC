package dev.cactusac;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.util.RayTraceResult;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Nicht-legit-Scaffold: Block wird unter den eigenen Füßen platziert, ohne dass eine normale
 * Zielsuche (Raycast aus den Augen) diese Stelle überhaupt träfe, und ohne dass in den letzten
 * Sekunden gesneakt wurde. Das ist die Abgrenzung zu {@link LegitScaffoldCheck}: Dort geht es um
 * nachgemachtes, aber vorhandenes Sneak-Timing; hier geht es um Platzierungen, die ein Vanilla-
 * Client ohne Sneak so gar nicht senden könnte (Block erscheint "durch sich selbst" bzw. ohne
 * sichtbare Zielfläche).
 *
 * Eigene VL, unabhängig von CactusAC#flag()/kick-vl: Standard-Auto-Kick bei 100 (scaffold.kick-vl).
 * Spieler mit cactusac.kickexempt-Eintrag (z. B. wegen hohem Ping) werden weiterhin gemeldet,
 * aber nie automatisch gekickt.
 */
final class ScaffoldCheck implements Listener {

    private final CactusAC plugin;
    private final Map<UUID, Long> lastSneak = new HashMap<>();
    private final Map<UUID, Double> vl = new HashMap<>();

    ScaffoldCheck(CactusAC plugin) {
        this.plugin = plugin;
        org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, this::decay, 20L, 20L);
    }

    private void decay() {
        double d = plugin.getConfig().getDouble("scaffold.vl-decay", 2.0);
        vl.replaceAll((id, v) -> v - d);
        vl.values().removeIf(v -> v <= 0);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        if (e.isSneaking()) lastSneak.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("scaffold.enabled", true)) return;
        Player p = e.getPlayer();
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;

        // Nur Blöcke, die direkt unter den eigenen Füßen landen (klassisches Bridging)
        Location feet = p.getLocation();
        if (!(e.getBlockPlaced().getX() == feet.getBlockX()
                && e.getBlockPlaced().getY() == feet.getBlockY() - 1
                && e.getBlockPlaced().getZ() == feet.getBlockZ())) {
            return;
        }

        long sneakGraceMs = cfg.getLong("scaffold.sneak-grace-seconds", 3L) * 1000L;
        long lastSneakAt = lastSneak.getOrDefault(p.getUniqueId(), Long.MIN_VALUE);
        if (System.currentTimeMillis() - lastSneakAt < sneakGraceMs) {
            return; // in den letzten Sekunden gesneakt -> kann legitimes Bridging sein, hier nicht geprüft
        }

        // Gültiges Ziel? Ein Vanilla-Client kann nur dort platzieren, wo der Blickstrahl eine
        // Blockfläche in Reichweite trifft. Trifft der Strahl nichts in der Nähe der Platzierung,
        // ist das ein Hinweis auf eine Platzierung ohne echtes Ziel (typisch für Scaffold-Module).
        double reach = cfg.getDouble("scaffold.reach", 5.0);
        RayTraceResult hit = p.rayTraceBlocks(reach, FluidCollisionMode.NEVER);
        boolean validTarget = hit != null && hit.getHitBlock() != null
                && hit.getHitBlock().getLocation().distanceSquared(e.getBlockPlaced().getLocation()) <= 4.0;
        if (validTarget) return;

        double weight = cfg.getDouble("scaffold.weight", 25.0);
        double total = vl.merge(p.getUniqueId(), weight, Double::sum);
        plugin.alert(p, String.format(Locale.ROOT,
                "Scaffold: Block unter den Füßen ohne gültiges Ziel und ohne Sneak (VL %.0f)", total));

        double kickVl = cfg.getDouble("scaffold.kick-vl", 100.0);
        if (total >= kickVl) {
            vl.remove(p.getUniqueId());
            if (plugin.isKickExempt(p)) {
                plugin.alert(p, "Scaffold-VL-Schwelle erreicht, aber von Auto-Kick ausgenommen (/ac kickexempt).");
            } else {
                plugin.punish(p, "Scaffold sicher erkannt",
                        cfg.getString("scaffold.kick-message", "Hacking is forbidden on this server"));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastSneak.remove(e.getPlayer().getUniqueId());
        vl.remove(e.getPlayer().getUniqueId());
    }
}
