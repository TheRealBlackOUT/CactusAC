package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Gegen "Strongpearl": eine von einem Spieler geworfene Ender-Perle fliegt mit einstellbarer, bis zu achtfacher
 * Geschwindigkeit.
 *
 * Vanilla wirft die Perle mit 1,5 Bloecken pro Tick in Blickrichtung und addiert die Eigenbewegung des Werfers.
 * Hier wird die Startgeschwindigkeit auf 1,5 + gemessene Eigenbewegung (+ Spielraum) begrenzt. Gemessen wird die
 * vom Server angenommene Position (nicht das, was der Client meldet): Eine gefaelschte Bewegung erhoeht die
 * Grenze also nicht, echte Bewegung (TNT-Wurf, Elytra, Fallen) schon.
 *
 * Perlen-Kanonen bleiben unberuehrt: Dispenser sind kein Spieler, und Beschleunigung durch Explosionen, Wind oder
 * Fahrzeuge passiert erst nach dem Start (nur der Start wird begrenzt).
 */
final class PearlGuard implements Listener {

    private static final double BASE_SPEED = 1.5;

    private static final class Track {
        final double[] x = new double[4], y = new double[4], z = new double[4];
        int count;
        int idx;

        void push(Location l) {
            x[idx] = l.getX();
            y[idx] = l.getY();
            z[idx] = l.getZ();
            idx = (idx + 1) % 4;
            if (count < 4) count++;
        }

        /** Groesster Schritt (Bloecke pro Tick) der letzten Ticks. */
        double movement() {
            double max = 0;
            for (int i = 1; i < count; i++) {
                int a = (idx - 1 - i + 8) % 4;
                int b = (idx - i + 8) % 4;
                double dx = x[b] - x[a], dy = y[b] - y[a], dz = z[b] - z[a];
                max = Math.max(max, Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
            return max;
        }
    }

    private final CactusAC plugin;
    private final MovementChecks reporter;
    private final Map<UUID, Track> tracks = new HashMap<>();

    PearlGuard(CactusAC plugin, MovementChecks reporter) {
        this.plugin = plugin;
        this.reporter = reporter;
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                tracks.computeIfAbsent(p.getUniqueId(), k -> new Track()).push(p.getLocation());
            }
        }, 1L, 1L);
    }

    /** Erlaubte Startgeschwindigkeit bei der gegebenen Eigenbewegung. */
    static double allowedSpeed(double movement, double margin) {
        return BASE_SPEED + 0.05 + movement * 1.2 + margin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof EnderPearl pearl) || !(pearl.getShooter() instanceof Player p)) return;
        if (!plugin.getConfig().getBoolean("movement.pearl.enabled", true) || plugin.isBypassed(p)) return;
        Vector v = pearl.getVelocity();
        double speed = v.length();
        Track t = tracks.get(p.getUniqueId());
        double movement = t == null ? 0 : t.movement();
        double margin = plugin.getConfig().getDouble("movement.pearl.margin", 0.2);
        double allowed = allowedSpeed(movement, margin);
        if (speed <= allowed) return;
        pearl.setVelocity(v.multiply(allowed / speed));   // die Begrenzung gilt immer, die Meldung folgt movement.alert-only
        reporter.report(p, "StrongPearl", plugin.getConfig().getDouble("movement.pearl.weight", 4.0),
                String.format(Locale.ROOT, "Perle %.1f statt hoechstens %.1f Bloecke/Tick (Eigenbewegung %.2f)",
                        speed, allowed, movement));
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        tracks.remove(e.getPlayer().getUniqueId());   // nach einem Teleport beginnt die Messung neu
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        tracks.remove(e.getPlayer().getUniqueId());
    }
}
