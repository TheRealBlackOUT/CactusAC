package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * FastUse: Essen, Trinken und Bogen schneller als der Server es zulässt. NUR ALERT (optional VL, siehe fastuse.vl-weight).
 *
 * Der Server zählt die Benutzungsdauer selbst in Server-Ticks. Echtes FastEat/FastBow gelingt deshalb nur, wenn dieser
 * Zähler umgangen wird (Tick-Manipulation, Paket-Bugs). Der Check ist ein Sicherheitsnetz dafür: Er misst in Server-Ticks
 * (Bukkit.getCurrentTick) vom ersten Rechtsklick bis zum Verzehr bzw. Schuss.
 *
 * Fehlalarme sind absichtlich nahezu ausgeschlossen:
 *  - Es zählt der ERSTE Rechtsklick einer Serie. Ein späterer Neustart des Essens macht die gemessene Zeit nur länger,
 *    nie kürzer (der Server ignoriert ein erneutes Drücken, solange er schon "benutzt").
 *  - Es werden nur Gegenstände geprüft, die in fastuse.durations mit ihrer Vanilla-Dauer stehen (Ticks). Alles andere
 *    (eigene Items, Datenpaket-Änderungen) wird nicht angefasst.
 *  - Toleranz fastuse.tolerance-ticks (Standard 4) und beim Bogen fastuse.bow-force-tolerance (Standard 0.15).
 *
 * NICHT gegen einen laufenden Server getestet.
 */
final class FastUseCheck implements Listener {

    private static final int STALE_TICKS = 200; // älterer Start gilt als neuer Versuch

    private record Start(Material material, int tick) { }

    private final CactusAC plugin;
    private final Map<UUID, Start> starts = new HashMap<>();

    FastUseCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    private boolean active(Player p) {
        return plugin.getConfig().getBoolean("fastuse.enabled", true) && !plugin.isBypassed(p) && !plugin.isBedrockRelaxed(p);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.useItemInHand() == Event.Result.DENY || e.getItem() == null) return;
        Player p = e.getPlayer();
        if (!active(p)) return;

        Material m = e.getItem().getType();
        if (m != Material.BOW && durationTicks(m) < 0) return;

        int now = Bukkit.getCurrentTick();
        Start old = starts.get(p.getUniqueId());
        // Ersten Start einer Serie behalten (siehe Klassenkommentar), bei Wechsel oder altem Eintrag neu beginnen
        if (old == null || old.material() != m || now - old.tick() > STALE_TICKS) {
            starts.put(p.getUniqueId(), new Start(m, now));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        Start s = starts.remove(p.getUniqueId());
        if (s == null || !active(p)) return;
        Material m = e.getItem().getType();
        if (s.material() != m) return;
        int need = durationTicks(m);
        if (need < 0) return;

        int tolerance = plugin.getConfig().getInt("fastuse.tolerance-ticks", 4);
        int elapsed = Bukkit.getCurrentTick() - s.tick();
        if (elapsed < need - tolerance) {
            report(p, "FastUse: " + m.name().toLowerCase(java.util.Locale.ROOT) + " nach " + elapsed
                    + " Ticks verzehrt (Vanilla: " + need + ")");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Start s = starts.remove(p.getUniqueId());
        if (s == null || s.material() != Material.BOW || !active(p)) return;

        double t = (Bukkit.getCurrentTick() - s.tick()) / 20.0;
        double expected = Math.min(1.0, (t * t + t * 2.0) / 3.0);
        double tolerance = plugin.getConfig().getDouble("fastuse.bow-force-tolerance", 0.15);
        if (e.getForce() > expected + tolerance) {
            report(p, String.format(java.util.Locale.ROOT,
                    "FastBow: Kraft %.2f nach nur %.2f s Spannen (erwartet höchstens %.2f)", e.getForce(), t, expected));
        }
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        starts.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        starts.remove(e.getPlayer().getUniqueId());
    }

    /** Vanilla-Dauer in Ticks aus der Config, -1 = nicht prüfen. */
    private int durationTicks(Material m) {
        return plugin.getConfig().getInt("fastuse.durations." + m.name(), -1);
    }

    private void report(Player p, String detail) {
        double w = plugin.getConfig().getDouble("fastuse.vl-weight", 0.0);
        if (w > 0) plugin.flag(p, "FastUse", w, detail);
        else plugin.alert(p, detail);
    }
}
