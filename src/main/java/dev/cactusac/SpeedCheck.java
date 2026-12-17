package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Speed-Check gegen Movement-Module (z. B. "inputVectorFactor" in Cheat Utils, das den
 * Bewegungsvektor skaliert).
 *
 * Gemessen wird jeden Tick die Strecke der letzten N Ticks (gleitendes Fenster) und mit dem
 * echten MOVEMENT_SPEED-Wert des Spielers verglichen (enthält Sprint, Speed-Effekt, Soul Speed).
 * Bei Überschreitung: Verstoß melden UND den Spieler auf die letzte saubere Position zurücksetzen.
 * Dadurch bleibt der Vorteil eines Speed-Hacks auf die Toleranz begrenzt, auch bevor ein Kick greift.
 *
 * Auf Eis gilt ein höheres Limit (statt einer Komplettausnahme), damit Speed-Hacks dort nicht
 * unbegrenzt laufen.
 */
final class SpeedCheck implements Listener {

    private static final class State {
        final double[] ring;
        Location last;
        Location safe;
        int idx;
        int filled;
        long exemptUntil;
        long iceUntil;
        boolean ownTeleport;

        State(int n) {
            ring = new double[n];
        }

        void reset() {
            idx = 0;
            filled = 0;
        }

        void push(double d) {
            ring[idx] = d;
            idx = (idx + 1) % ring.length;
            if (filled < ring.length) filled++;
        }

        double sum() {
            double s = 0;
            for (int i = 0; i < filled; i++) s += ring[i];
            return s;
        }
    }

    private final CactusAC plugin;
    private final int window;
    private final Map<UUID, State> states = new HashMap<>();
    private long now;

    SpeedCheck(CactusAC plugin) {
        this.plugin = plugin;
        this.window = Math.max(5, plugin.getConfig().getInt("speed.window-ticks", 20));
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State(window));
    }

    private void tick() {
        now++;
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("speed.enabled", true) || plugin.handedToGrim("speed")) return;

        double mult = cfg.getDouble("speed.multiplier", 2.9);
        double iceMult = cfg.getDouble("speed.ice-multiplier", 6.0);
        double weight = cfg.getDouble("speed.weight", 3.0);
        boolean setback = cfg.getBoolean("speed.setback", true);

        for (Player p : Bukkit.getOnlinePlayers()) {
            State s = state(p);
            Location cur = p.getLocation();
            if (s.last == null || s.last.getWorld() != cur.getWorld()) {
                s.last = cur;
                s.safe = null;
                s.reset();
                continue;
            }
            double dx = cur.getX() - s.last.getX();
            double dz = cur.getZ() - s.last.getZ();
            s.last = cur;

            if (plugin.isBypassed(p) || exempt(p, s)) {
                s.reset();
                s.safe = null;
                continue;
            }
            if (onIce(cur)) s.iceUntil = now + 20;

            s.push(Math.sqrt(dx * dx + dz * dz));
            if (s.filled < window) continue;

            AttributeInstance attr = p.getAttribute(Attribute.MOVEMENT_SPEED);
            double base = attr != null ? attr.getValue() : 0.1;
            double m = now < s.iceUntil ? iceMult
                    : (plugin.isBedrockRelaxed(p) ? cfg.getDouble("bedrock.speed-multiplier", 3.4) : mult);
            double limit = base * m * window;
            double sum = s.sum();

            if (sum > limit) {
                plugin.flag(p, "Speed", weight, String.format(Locale.ROOT, "%.1f Blöcke/s (Limit %.1f)",
                        sum / window * 20.0, limit / window * 20.0));
                if (setback && s.safe != null && s.safe.getWorld() == cur.getWorld()) {
                    Location back = s.safe.clone();
                    back.setYaw(cur.getYaw());
                    back.setPitch(cur.getPitch());
                    s.ownTeleport = true;
                    p.teleport(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
                    s.ownTeleport = false;
                    s.last = back;
                }
                s.reset();
            } else if (sum <= limit * 0.9 && p.isOnGround()) {
                s.safe = cur.clone();
            }
        }
    }

    private boolean exempt(Player p, State s) {
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return true;

        if (p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isRiptiding()
                || p.isInsideVehicle() || p.isDead()) {
            s.exemptUntil = now + 20; // Nachlaufzeit nach dem Ende
            return true;
        }
        return now < s.exemptUntil;
    }

    private boolean onIce(Location cur) {
        Material under = cur.clone().subtract(0, 0.6, 0).getBlock().getType();
        return Tag.ICE.isTagged(under);
    }

    @EventHandler
    public void onVelocity(PlayerVelocityEvent e) {
        state(e.getPlayer()).exemptUntil = now + 40; // Knockback, Explosionen, Wind Charge
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        State s = state(e.getPlayer());
        if (s.ownTeleport) return; // eigener Setback
        s.exemptUntil = now + 20;
        s.last = null;
        s.safe = null;
        s.reset();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
