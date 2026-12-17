package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "Legit Scaffold"-Erkennung, portiert aus Rain Anticheat (LegitScaffoldCheck.java). NUR ALERT, kein Kick.
 *
 * Original-Prinzip: "Legit Scaffold"-Module bauen Brücken mit Blick fast nach unten (Pitch >= 60°) und
 * täuschen dabei das normale Sneak-Place-Muster nach, aber mit künstlich konsistenter, sehr kurzer
 * Sneak-Dauer (1-2 Ticks) bei jedem einzelnen Platzieren, inklusive eines Schwert-Schwungs direkt davor
 * oder danach, über mehrere Platzierungen in Folge konstant. Echte Spieler sneaken beim Bridgen
 * unterschiedlich lang.
 *
 * Portierung: Statt des Tick-Felds aus dem Forge-Original (player.field_70173_aa) wird Bukkit.getCurrentTick()
 * verwendet. Sneak-Start/-Ende kommt aus PlayerToggleSneakEvent, der letzte Schwert-Swing aus
 * EntityDamageByEntityEvent (kein 1:1-Ersatz für den reinen Arm-Swing des Originals, aber der
 * praxisrelevante Fall "schlägt während des Bridgens" bleibt erfasst).
 */
final class LegitScaffoldCheck implements Listener {

    private static final class State {
        long crouchStart = Long.MIN_VALUE;
        long crouchEnd = Long.MIN_VALUE;
        boolean sneaking;
        long lastSwingTick = Long.MIN_VALUE;
        final ArrayDeque<Integer> durations = new ArrayDeque<>(5);
        long lastFlagTick = Long.MIN_VALUE;
        int vl;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    LegitScaffoldCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        Player p = e.getPlayer();
        State s = state(p);
        long tick = Bukkit.getCurrentTick();
        if (e.isSneaking()) {
            s.crouchStart = tick;
        } else {
            s.crouchEnd = tick;
            int duration = (int) (tick - (s.crouchStart == Long.MIN_VALUE ? tick - 1 : s.crouchStart));
            if (s.durations.size() >= 5) s.durations.pollLast();
            s.durations.addFirst(duration);
        }
        s.sneaking = e.isSneaking();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (e.getDamager() instanceof Player p) {
            state(p).lastSwingTick = Bukkit.getCurrentTick();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("legitscaffold.enabled", true)) return;
        Player p = e.getPlayer();
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;
        if (e.getItemInHand().getType().isAir() || !e.getItemInHand().getType().isBlock()) return;
        if (!(e.getItemInHand().getType() != Material.AIR)) return;
        if (p.getLocation().getPitch() < (float) cfg.getDouble("legitscaffold.min-pitch", 60.0)) return;
        if (!p.isOnGround()) return;

        State s = states.get(p.getUniqueId());
        if (s == null) return;
        long tick = Bukkit.getCurrentTick();

        int crouchDuration = (int) (s.crouchEnd - (s.crouchStart == Long.MIN_VALUE ? s.crouchEnd - 1 : s.crouchStart));
        boolean quickCrouch = crouchDuration >= 1 && crouchDuration <= cfg.getInt("legitscaffold.max-crouch-ticks", 2);
        boolean swingTiming = s.lastSwingTick >= s.crouchEnd && s.lastSwingTick <= s.crouchEnd + 1;

        List<Integer> durations = new ArrayList<>(s.durations);
        int maxConsistent = cfg.getInt("legitscaffold.max-crouch-ticks", 2);
        boolean consistent = durations.size() >= 3
                && durations.get(0) <= maxConsistent && durations.get(1) <= maxConsistent && durations.get(2) <= maxConsistent;

        if (quickCrouch && swingTiming && consistent) {
            long cooldown = cfg.getLong("legitscaffold.cooldown-ticks", 60L);
            if (tick - s.lastFlagTick >= cooldown) {
                s.lastFlagTick = tick;
                s.vl++;
                plugin.alert(p, "Legit Scaffold: gleichförmiges Sneak-Place-Timing beim Bridgen (VL " + s.vl + ")");
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
