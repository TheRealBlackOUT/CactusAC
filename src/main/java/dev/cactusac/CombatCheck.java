package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Kampf-Checks gegen KillAura-Module (Cheat Utils: KillAura, AutoAttack, AimAssist).
 * Jeder Check meldet einen Verstoß mit Gewicht an CactusAC#flag. Kicks passieren erst über
 * die VL-Schwelle ("kick-vl"). Ungültige Treffer (Reach, Wand, Item-Nutzung, mehrere Ziele)
 * werden optional verworfen.
 */
final class CombatCheck implements Listener {

    private static final class Data {
        int lastTick = -1;
        UUID lastTarget;
        final ArrayDeque<Long> hits = new ArrayDeque<>();
        final ArrayDeque<Double> dists = new ArrayDeque<>();   // Trefferdistanzen für die Reach-Statistik
        long lastReachStatAlert;
        long reachTightUntil;                                  // bis dahin gilt ein engeres Reach-Limit
    }

    private final CactusAC plugin;
    private final Map<UUID, Data> data = new HashMap<>();

    CombatCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;

        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("combat.enabled", true)) return;
        if (plugin.isBypassed(p)) return;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return;

        Entity target = e.getEntity();
        Data d = data.computeIfAbsent(p.getUniqueId(), k -> new Data());
        boolean illegal = false;

        // 1) Mehrere verschiedene Ziele im selben Tick ("attackAll")
        int tick = Bukkit.getCurrentTick();
        if (d.lastTick == tick && d.lastTarget != null && !d.lastTarget.equals(target.getUniqueId())) {
            plugin.flag(p, "KillAura (Multi)", 2.0, "mehrere Ziele im selben Tick");
            illegal = true;
        }
        d.lastTick = tick;
        d.lastTarget = target.getUniqueId();

        boolean bedrock = plugin.isBedrockRelaxed(p);

        // 2) Angriff während Item-Nutzung (Essen, Bogen): im Java-Client nicht möglich.
        //    Bei Bedrock nicht geprüft (andere Regeln, nicht verifiziert).
        if (!plugin.isBedrock(p) && p.isHandRaised()) {
            plugin.flag(p, "KillAura (Item)", 1.5, "Angriff während Item-Nutzung");
            illegal = true;
        }

        // 3) Reichweite: Augenposition bis zur nächsten Stelle der Hitbox
        Location eye = p.getEyeLocation();
        Vector eyeV = eye.toVector();
        BoundingBox box = target.getBoundingBox();
        Vector nearest = new Vector(
                clamp(eyeV.getX(), box.getMinX(), box.getMaxX()),
                clamp(eyeV.getY(), box.getMinY(), box.getMaxY()),
                clamp(eyeV.getZ(), box.getMinZ(), box.getMaxZ()));
        double dist = eyeV.distance(nearest);

        AttributeInstance range = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double margin = bedrock ? cfg.getDouble("bedrock.reach-margin", 0.8) : cfg.getDouble("combat.reach-margin", 0.4);
        double baseRange = range != null ? range.getValue() : 3.0;
        double normalLimit = baseRange + margin;
        double limit = normalLimit;

        // 3b) Reach-Statistik gegen "sneaky" Reichweite knapp über Vanilla. Einzelne Treffer zwischen
        //     3,0 und 3,4 sind wegen Ping normal und lassen sich einzeln nicht belegen. Ein Spieler, bei dem
        //     über viele Treffer hinweg auffällig oft genau in diesem Band getroffen wird, hat dagegen
        //     vermutlich eine leicht verlängerte Reichweite. Alert, danach zeitweise engeres Limit.
        long nowMs = System.currentTimeMillis();
        if (!bedrock && cfg.getBoolean("combat.reach-stats.enabled", true)) {
            int window = cfg.getInt("combat.reach-stats.window", 30);
            d.dists.addLast(dist);
            while (d.dists.size() > window) d.dists.pollFirst();
            if (d.dists.size() >= window) {
                double lo = baseRange + cfg.getDouble("combat.reach-stats.band-low", 0.05);
                int inBand = 0;
                for (double x : d.dists) {
                    if (x > lo && x <= normalLimit) inBand++;
                }
                double ratio = (double) inBand / window;
                if (ratio >= cfg.getDouble("combat.reach-stats.ratio", 0.30) && nowMs - d.lastReachStatAlert > 30_000L) {
                    d.lastReachStatAlert = nowMs;
                    long tightenSec = cfg.getLong("combat.reach-stats.tighten-seconds", 120L);
                    d.reachTightUntil = nowMs + tightenSec * 1000L;
                    plugin.alert(p, String.format(Locale.ROOT,
                            "Reach-Statistik: %d von %d Treffern im Band %.2f-%.2f Blöcke (%.0f %%). "
                                    + "Für %d s gilt ein engeres Limit.",
                            inBand, window, lo, normalLimit, ratio * 100.0, tightenSec));
                    d.dists.clear();
                }
            }
        }
        if (nowMs < d.reachTightUntil) {
            limit = baseRange + cfg.getDouble("combat.reach-stats.tight-margin", 0.1);
        }

        if (dist > limit) {
            plugin.flag(p, "Reach", 1.5, String.format(Locale.ROOT, "%.2f Blöcke (Limit %.2f)", dist, limit));
            illegal = true;
        }

        // 4b) Bedrock: erlaubt ist alles, was im Sichtfeld (POV) liegt, nicht nur nahe am Fadenkreuz.
        //     Gemessen wird getrennt nach Yaw und Pitch gegen ein Sichtfeld-Rechteck statt gegen einen Kegel.
        if (bedrock && dist > 1.5) {
            Vector toTarget = box.getCenter().subtract(eyeV);
            double targetYaw = Math.toDegrees(Math.atan2(-toTarget.getX(), toTarget.getZ()));
            double targetPitch = -Math.toDegrees(Math.asin(toTarget.getY() / Math.max(1e-6, toTarget.length())));
            double dYaw = Math.abs(((targetYaw - eye.getYaw()) % 360 + 540) % 360 - 180);
            double dPitch = Math.abs(targetPitch - eye.getPitch());
            double halfYaw = cfg.getDouble("bedrock.pov-half-yaw", 80.0);
            double halfPitch = cfg.getDouble("bedrock.pov-half-pitch", 60.0);
            if (dYaw > halfYaw || dPitch > halfPitch) {
                plugin.flag(p, "KillAura (außerhalb Sichtfeld)", 1.0, String.format(Locale.ROOT,
                        "Yaw %.0f° / Pitch %.0f° (Sichtfeld ±%.0f° / ±%.0f°)", dYaw, dPitch, halfYaw, halfPitch));
            }
        }

        // 4) Blickwinkel (nur Java): Ziel liegt weit außerhalb der Blickrichtung
        if (!bedrock && dist > 1.5) {
            Vector toCenter = box.getCenter().subtract(eyeV);
            double angle = Math.toDegrees(eye.getDirection().angle(toCenter));
            double maxAngle = cfg.getDouble("combat.max-angle", 70.0);
            if (angle > maxAngle) {
                plugin.flag(p, "KillAura (Winkel)", 1.0, String.format(Locale.ROOT, "%.0f° (Limit %.0f°)", angle, maxAngle));
            }
        }

        // 5) Treffer durch feste Blöcke (beide Strahlen blockiert)
        if (cfg.getBoolean("combat.check-wall", true) && dist > 0.5
                && blocked(p, eye, nearest) && blocked(p, eye, box.getCenter())) {
            plugin.flag(p, "KillAura (Wand)", 1.5, "Treffer durch Block");
            illegal = true;
        }

        // 6) Trefferrate pro Sekunde
        d.hits.addLast(nowMs); // nowMs wurde oben (Reach-Statistik) bereits gesetzt
        while (!d.hits.isEmpty() && nowMs - d.hits.peekFirst() > 1000) d.hits.pollFirst();
        int maxCps = bedrock ? cfg.getInt("bedrock.max-cps", 20) : cfg.getInt("combat.max-cps", 17);
        if (d.hits.size() > maxCps) {
            plugin.flag(p, "KillAura (Rate)", 0.5, d.hits.size() + " Treffer/s");
        }

        if (illegal && cfg.getBoolean("combat.cancel-hits", true)) {
            e.setCancelled(true);
        }
    }

    private boolean blocked(Player p, Location eye, Vector to) {
        Vector dir = to.clone().subtract(eye.toVector());
        double len = dir.length();
        if (len < 0.5) return false;
        RayTraceResult r = p.getWorld().rayTraceBlocks(eye, dir.normalize(), len, FluidCollisionMode.NEVER, true);
        return r != null && r.getHitBlock() != null;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // Wer gerade ein engeres Reach-Limit hat, behält es über ein kurzes Neuverbinden hinweg;
        // sonst wäre ein Relog ein sauberes Konto.
        Data d = data.get(e.getPlayer().getUniqueId());
        if (d != null && System.currentTimeMillis() < d.reachTightUntil) return;
        data.remove(e.getPlayer().getUniqueId());
    }
}
