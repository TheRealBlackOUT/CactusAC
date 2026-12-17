package dev.cactusac;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * "Constant Rotations"-Erkennung, portiert aus dem Open-Source-Anticheat MX
 * (checks/aim/heuristic/AimConstantCheck.java), Quelle und Lizenz:
 * https://github.com/kireiko-dev/MX-Project (Unlicense / gemeinfrei, keine Auflagen).
 * NUR ALERT, kein Kick — wie die übrigen portierten Drittanbieter-Checks in diesem Projekt.
 *
 * Prinzip aus dem Original: Legitime Mausbewegung erzeugt Rotationsschritte (Delta Yaw/Pitch),
 * deren Verhältnis zueinander "zufällig" wirkt. Manche Aim-Assist-/Rotations-Smoothing-Module
 * erzeugen dagegen Schritte, die immer exakte Vielfache eines festen Grundwerts sind (größter
 * gemeinsamer Teiler bleibt konstant hoch) oder ein konstantes Verhältnis zum jeweils vorherigen
 * Schritt haben. Beides deutet auf eine künstliche, nicht von der Maus stammende Rotationsquelle.
 *
 * Portiert sind die Sub-Checks "type 1" (GCD-Methode) und "type 2" (Modulo-Verhältnis). "type 3"
 * aus dem Original ist fast identisch zu "type 2" mit anderer Pufferkurve und wurde nicht separat
 * übernommen, um den Code nicht unnötig zu duplizieren. NICHT übernommen: die "sensitivity"-Sperre
 * des Originals (MX kalibriert die Client-Mausempfindlichkeit über rohe ProtocolLib-Pakete, das
 * hat ein Bukkit-Plugin ohne ProtocolLib nicht) und der "AttackBlockToTime"-Mechanismus (blockiert
 * kurz den Angriff bei Verdacht) — hier reiner Alert statt Eingriff ins Spielgeschehen.
 */
final class MXAimConstantCheck implements Listener {

    /** true, sobald PacketRotationSource erfolgreich Pakete liefert; dann pausiert PlayerMoveEvent,
     *  damit nicht doppelt gezählt wird (ProtocolLib liefert pro Tick mehrere, feinere Rotationswerte). */
    private volatile boolean packetSourceActive;

    void setPacketSourceActive(boolean active) {
        packetSourceActive = active;
    }

    private static final double MODULO_THRESHOLD = 60.0;
    private static final double LINEAR_THRESHOLD = 0.1;
    private static final float MIN_DELTA = 0.1f;
    private static final float MAX_DELTA = 20.0f;
    private static final long EXPANDER = 1_000_000L;
    private static final long GCD_INVALID_BELOW = 131_072L;

    private static final class State {
        float lastYaw = Float.NaN;
        float lastPitch;
        float lastDeltaYaw;
        float lastDeltaPitch;
        float buffer1;
        float buffer2;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    MXAimConstantCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (packetSourceActive) return; // ProtocolLib liefert die Rotation bereits paketgenau
        process(e.getPlayer(), e.getTo().getYaw(), e.getTo().getPitch());
    }

    /** Gemeinsamer Einstieg für PlayerMoveEvent (Fallback) und PacketRotationSource (bevorzugt). */
    void process(Player p, float yaw, float pitch) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("mxaim.enabled", true)) return;
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;

        State s = state(p);
        if (Float.isNaN(s.lastYaw)) {
            s.lastYaw = yaw;
            s.lastPitch = pitch;
            return;
        }

        float deltaYaw = Math.abs(yaw - s.lastYaw);
        float deltaPitch = Math.abs(pitch - s.lastPitch);
        s.lastYaw = yaw;
        s.lastPitch = pitch;
        if (deltaYaw == 0 && deltaPitch == 0) return;

        float needVl1 = (float) cfg.getDouble("mxaim.type1-need-vl", 10.0);
        float needVl2 = (float) cfg.getDouble("mxaim.type2-need-vl", 6.0);

        // Typ 1: GCD-Methode. Bleibt der größte gemeinsame Teiler zweier aufeinanderfolgender
        // (skalierter) Deltas ungewöhnlich hoch, sind beide Vielfache eines festen Grundwerts.
        boolean validAnglesType1 = deltaYaw > 0.25f && deltaPitch > 0.25f && deltaYaw < MAX_DELTA && deltaPitch < MAX_DELTA;
        long gcd = gcd((long) (EXPANDER * deltaPitch), (long) (EXPANDER * s.lastDeltaPitch));
        boolean invalidType1 = gcd < GCD_INVALID_BELOW;

        if (invalidType1 && validAnglesType1) {
            s.buffer1 = Math.min(s.buffer1 + 1, 200);
            if (s.buffer1 > needVl1 + 2) {
                plugin.combatFlag(p, "Aim");
                plugin.alert(p, "Aim: konstante Rotationsschritte (GCD-Methode)");
                s.buffer1 = 4;
            }
        } else if (s.buffer1 > 0) {
            s.buffer1 -= 2f;
        }

        // Typ 2: Modulo-Methode. Das Verhältnis von aktuellem zu vorherigem Delta wiederholt sich
        // immer wieder auf denselben Bruchteil, statt wie bei echter Mausbewegung zu streuen.
        boolean validDelta = deltaYaw > MIN_DELTA && deltaPitch > MIN_DELTA && deltaYaw < MAX_DELTA && deltaPitch < MAX_DELTA;
        if (validDelta && s.lastDeltaYaw != 0 && s.lastDeltaPitch != 0) {
            // gemeinsamer Skalierungsfaktor je Achse, wie im Original: GCD aus aktuellem und
            // vorherigem Delta, dann beide Deltas relativ zu diesem Faktor betrachtet.
            double constantYaw = gcd((long) (EXPANDER * deltaYaw), (long) (EXPANDER * s.lastDeltaYaw)) / (double) EXPANDER;
            double constantPitch = gcd((long) (EXPANDER * deltaPitch), (long) (EXPANDER * s.lastDeltaPitch)) / (double) EXPANDER;

            double moduloX = (constantYaw > 0) ? (deltaYaw / constantYaw) % (s.lastDeltaYaw / constantYaw) : 0;
            double moduloY = (constantPitch > 0) ? (deltaPitch / constantPitch) % (s.lastDeltaPitch / constantPitch) : 0;

            double floorModuloX = Math.abs(Math.floor(moduloX) - moduloX);
            double floorModuloY = Math.abs(Math.floor(moduloY) - moduloY);

            boolean invalidX = moduloX > MODULO_THRESHOLD && floorModuloX > LINEAR_THRESHOLD;
            boolean invalidY = moduloY > MODULO_THRESHOLD && floorModuloY > LINEAR_THRESHOLD;

            if (invalidX && invalidY) {
                s.buffer2 = Math.min(s.buffer2 + 1, 200);
                if (s.buffer2 > needVl2) {
                    plugin.combatFlag(p, "Aim");
                    plugin.alert(p, "Aim: konstantes Rotationsverhältnis (Modulo-Methode)");
                    s.buffer2 = 4;
                }
            } else if (s.buffer2 > 0) {
                s.buffer2 -= 2f;
            }
        }

        s.lastDeltaYaw = deltaYaw;
        s.lastDeltaPitch = deltaPitch;
    }

    private static long gcd(long a, long b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            long t = b;
            b = a % b;
            a = t;
        }
        return a;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
