package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Erkennt einen einfachen TriggerBot: Ein Treffer gilt als verdächtig, wenn das Ziel ERST in genau
 * diesem Tick überhaupt ins Fadenkreuz des Spielers gekommen ist (im Tick davor noch nicht) und der
 * Angriff im selben Tick ankommt. Legitime Spieler treffen nur gelegentlich zufällig exakt diesen
 * ersten Tick, ein TriggerBot ohne eingebaute Verzögerung (anders als ein "sauberer", der absichtlich
 * wartet) trifft dagegen praktisch immer dort.
 *
 * Reaktion: KEIN Kick, KEIN VL. Ab der Schwelle (Standard: 5 Treffer dieser Art in 3 Minuten)
 * werden weitere Treffer mit demselben Muster einfach wirkungslos gemacht (kein Schaden). Der
 * Cheat verliert dadurch seinen Zweck, ohne dass ein falsch positiver Treffer jemanden kickt.
 * Ein einzelner Alert informiert Staff, wenn die Schwelle zum ersten Mal erreicht wird.
 *
 * Grenzen: Ein TriggerBot mit eingebauter Zufalls-Verzögerung (reagiert nicht im allerersten Tick)
 * erzeugt dieses Muster nicht und bleibt unentdeckt. Das Prinzip trifft nur den "einfachen" Fall.
 */
final class TriggerBotCheck implements Listener {

    private static final class State {
        boolean onTargetLastTick;
        long becameVisibleTick = Long.MIN_VALUE;
        final ArrayDeque<Long> instantHits = new ArrayDeque<>();
        boolean nerfed;
        boolean alerted;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();
    private long tick;

    TriggerBotCheck(CactusAC plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::onTick, 1L, 1L);
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    /** Jeden Tick prüfen, ob der Blick des Spielers gerade eine gegnerische Hitbox trifft. */
    private void onTick() {
        tick++;
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("triggerbot.enabled", true)) return;
        double reach = cfg.getDouble("triggerbot.reach", 4.0);

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p) || p.getGameMode() == GameMode.SPECTATOR) continue;
            State s = state(p);

            boolean onTarget = isLookingAtEntity(p, reach);
            if (onTarget && !s.onTargetLastTick) {
                s.becameVisibleTick = tick; // Ziel ist genau jetzt neu ins Fadenkreuz gekommen
            }
            s.onTargetLastTick = onTarget;
        }
    }

    private boolean isLookingAtEntity(Player p, double reach) {
        RayTraceResult hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(),
                reach, 0.0, e -> e instanceof LivingEntity && !e.equals(p));
        return hit != null && hit.getHitEntity() != null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p)) return;
        if (!(e.getEntity() instanceof LivingEntity)) return;

        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("triggerbot.enabled", true)) return;
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;

        State s = states.get(p.getUniqueId());
        if (s == null) return;

        // "Im selben Tick" mit 1 Tick Toleranz, weil Timer-Task und Event in unterschiedlicher
        // Reihenfolge innerhalb desselben oder benachbarten Ticks laufen können.
        boolean instant = s.becameVisibleTick != Long.MIN_VALUE && (tick - s.becameVisibleTick) <= 1;
        if (!instant) return;

        long windowTicks = cfg.getLong("triggerbot.window-seconds", 180L) * 20L;
        while (!s.instantHits.isEmpty() && tick - s.instantHits.peekFirst() > windowTicks) {
            s.instantHits.pollFirst();
        }
        s.instantHits.addLast(tick);

        int threshold = cfg.getInt("triggerbot.threshold", 5);
        if (s.instantHits.size() >= threshold) {
            if (!s.alerted) {
                s.alerted = true;
                s.nerfed = true;
                plugin.combatFlag(p, "TriggerBot");
                plugin.alert(p, "TriggerBot-Muster: " + s.instantHits.size()
                        + "x exakt im ersten möglichen Tick getroffen (" + windowTicks / 20 + "s-Fenster). "
                        + "Weitere Treffer dieser Art machen ab jetzt keinen Schaden mehr.");
            }
            if (s.nerfed) {
                e.setDamage(0);
                e.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // Gesammelte Instant-Treffer bleiben über ein Neuverbinden erhalten (sie laufen über das Zeitfenster
        // von selbst ab), sonst wäre ein Relog ein sauberes Konto.
        State s = states.get(e.getPlayer().getUniqueId());
        if (s != null && !s.instantHits.isEmpty()) return;
        states.remove(e.getPlayer().getUniqueId());
    }
}
