package dev.cactusac;

import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Silent-Aim-Erkennung ("snap"-Komponente), portiert aus der Rain-Anticheat-Clientmod
 * (first.rain.anticheat.util.anticheat.checks.KillauraCheck, GPL-3.0, siehe NOTICE.md).
 * NUR ALERT, kein Kick und keine VL-Eskalation — bewusst getrennt von flag()/punish().
 *
 * Prinzip aus dem Original: Silent Aim lässt die eigene Kamera des Cheaters unberührt und
 * verändert nur Yaw/Pitch in den ausgehenden Rotation-Paketen. Ein Beobachter sieht dadurch
 * einen Kopf-Snap, der exakt in die Hitbox eines Gegners einrastet, ohne vorheriges Zielen.
 * Rain misst das client-seitig an interpolierten, auf 1,40625° quantisierten Paketen.
 * Der Server hat die rohe, nicht quantisierte Rotation direkt aus PlayerMoveEvent, die
 * Erkennung ist hier also mit genaueren Daten möglich als im Original.
 *
 * Portiert ist nur die "silent(snap)"-Komponente (im Original: "field-confirmed genau,
 * Alert bereits beim 3. Treffer"), weil sie ohne Client-seitige Entity-Interpolation
 * auskommt. NICHT portiert: track/movement-fix/movement-lock/sprint-Komponenten aus dem
 * Original — die brauchen eine Kalibrierung gegen echtes Spielerverhalten, die ohne
 * Testserver nicht verantwortbar ist.
 */
final class SilentAimCheck implements Listener {

    private static final class State {
        float lastYaw = Float.NaN;
        long lastCombatTick = Long.MIN_VALUE;
        int quietTicks;
        boolean inBurst;
        float burstSum;
        float preBurstYaw;
        int burstTicks;
        int snapHits;
        long lastAlertTick = Long.MIN_VALUE;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    SilentAimCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    /** Merkt sich, dass der Spieler gerade im Kampf ist (Gate wie im Original: nur kurz nach einem Treffer prüfen). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p)) return;
        state(p).lastCombatTick = org.bukkit.Bukkit.getCurrentTick();
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("silentaim.enabled", true)) return;
        Player p = e.getPlayer();
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;

        float yaw = e.getTo().getYaw();
        float lastYaw0 = state(p).lastYaw;
        State s = state(p);
        if (Float.isNaN(lastYaw0)) {
            s.lastYaw = yaw;
            return;
        }
        float delta = normalize(yaw - lastYaw0);
        s.lastYaw = yaw;

        long now = org.bukkit.Bukkit.getCurrentTick();
        int combatWindow = cfg.getInt("silentaim.combat-window-ticks", 70);
        if (now - s.lastCombatTick > combatWindow) {
            resetBurst(s);
            return;
        }

        float burstStepMin = (float) cfg.getDouble("silentaim.burst-step-min", 7.0);
        float burstQuiet = (float) cfg.getDouble("silentaim.burst-quiet", 2.5);
        int burstMaxTicks = cfg.getInt("silentaim.burst-max-ticks", 7);
        float burstSumMin = (float) cfg.getDouble("silentaim.burst-sum-min", 20.0);
        float preErrorMin = (float) cfg.getDouble("silentaim.pre-error-min", 20.0);

        float abs = Math.abs(delta);
        if (!s.inBurst) {
            if (abs >= burstStepMin) {
                s.inBurst = true;
                s.preBurstYaw = lastYaw0;
                s.burstSum = delta;
                s.burstTicks = 1;
            }
            return;
        }

        // In einem laufenden Burst: weiter aufsummieren, solange die Bewegung nicht abklingt
        s.burstTicks++;
        if (abs >= burstQuiet) {
            s.burstSum += delta;
        }
        boolean quiet = abs < burstQuiet;
        boolean timeout = s.burstTicks > burstMaxTicks;

        if (!quiet && !timeout) return; // Burst läuft noch

        if (Math.abs(s.burstSum) < burstSumMin) {
            resetBurst(s);
            return;
        }

        // Burst beendet: prüfen, ob er exakt in die Hitbox eines nahen Ziels eingerastet ist
        float settledYaw = normalize(s.preBurstYaw + s.burstSum);
        LivingEntity target = findSettledTarget(p, settledYaw);
        if (target != null) {
            float preError = Math.abs(bearingError(p.getEyeLocation(), target, s.preBurstYaw));
            if (preError >= preErrorMin) {
                s.snapHits++;
                int minHits = cfg.getInt("silentaim.snap-min-hits", 3);
                if (s.snapHits >= minHits && now - s.lastAlertTick > 20) {
                    s.lastAlertTick = now;
                    s.snapHits = 0;
                    plugin.combatFlag(p, "SilentAim");
                    plugin.alert(p, String.format(Locale.ROOT,
                            "Silent Aim: Yaw-Snap (%.0f°) rastet exakt in Hitbox von %s ein (Vor-Fehler %.0f°)",
                            s.burstSum, target.getName(), preError));
                }
            }
        }
        resetBurst(s);
    }

    private void resetBurst(State s) {
        s.inBurst = false;
        s.burstSum = 0;
        s.burstTicks = 0;
    }

    /** Sucht unter den nahen Spielern/Entities den, dessen Hitbox-Bearing am nächsten an settledYaw liegt. */
    private LivingEntity findSettledTarget(Player p, float settledYaw) {
        FileConfiguration cfg = plugin.getConfig();
        double rangeSq = Math.pow(cfg.getDouble("silentaim.target-range", 6.0), 2);
        double hitboxHalf = cfg.getDouble("silentaim.hitbox-half-width", 0.4);
        Location eye = p.getEyeLocation();

        LivingEntity best = null;
        double bestErr = Double.MAX_VALUE;
        for (org.bukkit.entity.Entity ent : p.getNearbyEntities(8, 8, 8)) {
            if (!(ent instanceof LivingEntity le) || ent.equals(p)) continue;
            if (eye.toVector().distanceSquared(ent.getLocation().toVector()) > rangeSq) continue;

            double err = Math.abs(bearingError(eye, le, settledYaw));
            double halfSpan = Math.toDegrees(Math.atan2(hitboxHalf, Math.max(1.0,
                    eye.toVector().distance(le.getLocation().toVector()))));
            if (err <= halfSpan + 1.0 && err < bestErr) {
                bestErr = err;
                best = le;
            }
        }
        return best;
    }

    /** Winkel zwischen yaw und der Peilung von eye zu target.getEyeLocation(), in Grad, vorzeichenbehaftet. */
    private float bearingError(Location eye, LivingEntity target, float yaw) {
        Vector to = target.getLocation().add(0, target.getHeight() / 2.0, 0).toVector()
                .subtract(eye.toVector());
        double targetYaw = Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        return normalize((float) targetYaw - yaw);
    }

    private static float normalize(float deg) {
        float d = deg % 360f;
        if (d >= 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
