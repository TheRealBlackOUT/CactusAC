package dev.cactusac;

import ac.grim.grimac.utils.CombatScore;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/** Hits of a confirmed combat cheater do no damage (crits included). Runs late so the checks still see the hit. */
final class GhostHit implements Listener {
    private final CactusAC plugin;

    private final java.util.Map<java.util.UUID, Long> lastAlert = new java.util.HashMap<>();

    GhostHit(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p && !plugin.isBypassed(p) && CombatScore.isGhost(p.getUniqueId())) {
            event.setCancelled(true);
            final long now = System.currentTimeMillis();
            if (now - lastAlert.getOrDefault(p.getUniqueId(), 0L) > 10_000L) {
                lastAlert.put(p.getUniqueId(), now);
                plugin.alert(p, "Combat-Cheat bestätigt: Ghost Hit");
            }
        }
    }
}
