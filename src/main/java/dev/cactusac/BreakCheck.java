package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.BoundingBox;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Break-Checks gegen Nuker, Schnellabbau und "Abbau aus der Ferne", angelehnt an drei Checks von GrimAC
 * (https://github.com/GrimAnticheat/Grim, GPL-3.0): checks/impl/breaking/FarBreak.java, MultiBreak.java
 * und FastBreak.java.
 *
 * KEINE Code-Kopie: Grims Checks arbeiten auf Paketebene (PacketEvents) und hängen an Grims Prediction-Engine
 * (GrimPlayer, canSkipTicks, Bewegungsschwellen). Hier sind nur die Ideen mit Bukkit-Events neu geschrieben.
 * Weil die Struktur nach dem Lesen des GPL-Codes entstand, wird CactusAC vorsorglich als GPL-3.0-Werk behandelt
 * (siehe LICENSE und NOTICE.md).
 *
 * FarBreak: Abstand vom Auge zur nächsten Stelle des Blocks größer als Block-Interaktionsreichweite + Toleranz.
 * MultiBreak: mehrere verschiedene Blöcke im selben Server-Tick (Nuker). Mehr-Abbau-Plugins (VeinMiner,
 * TreeCapitator, mcMMO Super Breaker usw.) lösen das legitim aus, dann breaking.multi.enabled abschalten.
 * FastBreak: Wie bei Grim zwei "Guthaben" in Millisekunden, die erst nach mehreren Verstößen über 1000 ms
 * flaggen: (1) Abbauzeit kürzer als aus dem höchsten Abbaufortschritt (Block#getBreakSpeed, Paper) folgt,
 * (2) neuer Abbau zu schnell nach dem letzten fertigen Block (Soll ca. 300 ms). Sofortabbau-Blöcke zählen nicht.
 */
final class BreakCheck implements Listener {

    private static final class State {
        // MultiBreak
        int tick = -1;
        final Set<Long> blocks = new HashSet<>();
        // FastBreak
        Block target;
        boolean active;
        long startMs;
        float maxSpeed;
        long lastFinishMs;
        double breakBalance;
        double delayBalance;
        long lastBedrockAlertMs;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    BreakCheck(CactusAC plugin) {
        this.plugin = plugin;
        // Wie Grim den höchsten Abbaufortschritt über die Abbauzeit verfolgt (dort per Animations-/Flying-Paket)
        Bukkit.getScheduler().runTaskTimer(plugin, this::trackSpeeds, 1L, 1L);
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new State());
    }

    private void trackSpeeds() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s == null || !s.active || s.target == null || now - s.startMs > 30_000L) continue;
            float sp = s.target.getBreakSpeed(p);
            if (sp > s.maxSpeed) s.maxSpeed = sp;
        }
    }

    /** Abbaubeginn. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(BlockDamageEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (checkFar(p, b, e)) return;

        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("breaking.fast.enabled", true) || skipFast(p)) return;

        State s = state(p);
        long now = System.currentTimeMillis();
        s.startMs = now - (s.target == null ? 50 : 0); // erster Abbau: ein Tick Kulanz, wie bei Grim
        s.target = b;
        s.active = true;
        s.maxSpeed = b.getBreakSpeed(p);

        // Pause seit dem letzten fertigen (nicht sofort abgebauten) Block
        double breakDelay = now - s.lastFinishMs;
        if (breakDelay >= 275) {
            s.delayBalance *= 0.9;
        } else {
            s.delayBalance += 300 - breakDelay;
        }
        clamp(p, s);
        if (s.delayBalance > 1000) {
            fastFlag(p, s, e, String.format(Locale.ROOT,
                    "nur %.0f ms nach dem letzten Block (Soll ca. 300 ms)", breakDelay));
        }
    }

    /** Abbau vollendet. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (checkFar(p, b, e)) return;
        checkFast(p, b, e);
        if (e.isCancelled()) return;
        checkMulti(p, b, e);
    }

    private boolean skipFast(Player p) {
        GameMode gm = p.getGameMode();
        return plugin.isBypassed(p) || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR;
    }

    private void checkFast(Player p, Block b, BlockBreakEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("breaking.fast.enabled", true) || skipFast(p)) return;
        State s = states.get(p.getUniqueId());
        if (s == null || s.target == null || !s.target.equals(b)) return;

        long now = System.currentTimeMillis();
        float speed = Math.max(s.maxSpeed, b.getBreakSpeed(p));
        s.active = false;

        // Sofortabbau (Fortschritt >= 1 pro Tick) und unzerstörbare Blöcke zählen nicht, wie bei Grim
        if (speed > 0f && speed < 1.0f) {
            double predicted = Math.ceil(1.0 / speed) * 50.0;
            double real = now - s.startMs;
            double diff = predicted - real;
            clamp(p, s);
            if (diff < 25) {
                s.breakBalance *= 0.9;
            } else {
                s.breakBalance += diff;
            }
            if (s.breakBalance > 1000) {
                fastFlag(p, s, e, String.format(Locale.ROOT,
                        "%.0f ms statt mindestens %.0f ms (Guthaben %.0f ms)", real, predicted, s.breakBalance));
            }
            s.lastFinishMs = now;
        }
        s.startMs = now;
    }

    /** Bedrock-Spieler: nur Hinweis, solange bedrock-enforce aus ist (Geyser-Abbauzeiten sind ungeprüft). */
    private void fastFlag(Player p, State s, Cancellable ev, String detail) {
        if (plugin.isBedrock(p) && !plugin.getConfig().getBoolean("breaking.fast.bedrock-enforce", false)) {
            long now = System.currentTimeMillis();
            if (now - s.lastBedrockAlertMs > 5000L) {
                s.lastBedrockAlertMs = now;
                plugin.alert(p, "FastBreak: " + detail + " (nur Hinweis, Bedrock)");
            }
            return;
        }
        plugin.flag(p, "FastBreak", 1.5, detail);
        ev.setCancelled(true);
    }

    private void clamp(Player p, State s) {
        double cap = Math.max(1000.0, p.getPing());
        s.breakBalance = Math.max(-cap, Math.min(cap, s.breakBalance));
        s.delayBalance = Math.max(-cap, Math.min(cap, s.delayBalance));
    }

    /** @return true, wenn geflaggt und das Ereignis storniert wurde */
    private boolean checkFar(Player p, Block b, Cancellable ev) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("breaking.far.enabled", true)) return false;
        if (plugin.isBypassed(p) || p.getGameMode() == GameMode.SPECTATOR || p.isInsideVehicle()) return false;

        AttributeInstance attr = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        double range = attr != null ? attr.getValue() : 4.5;
        double limit = range + cfg.getDouble("breaking.far.margin", 0.5);

        Location eye = p.getEyeLocation();
        BoundingBox box = BoundingBox.of(b);
        double dx = eye.getX() - clampD(eye.getX(), box.getMinX(), box.getMaxX());
        double dy = eye.getY() - clampD(eye.getY(), box.getMinY(), box.getMaxY());
        double dz = eye.getZ() - clampD(eye.getZ(), box.getMinZ(), box.getMaxZ());
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (dist > limit) {
            plugin.flag(p, "FarBreak", 1.5, String.format(Locale.ROOT, "%.2f Blöcke (Limit %.2f)", dist, limit));
            ev.setCancelled(true);
            return true;
        }
        return false;
    }

    private void checkMulti(Player p, Block b, BlockBreakEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("breaking.multi.enabled", true)) return;
        GameMode gm = p.getGameMode();
        if (plugin.isBypassed(p) || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return;

        State s = state(p);
        int tick = Bukkit.getCurrentTick();
        if (s.tick != tick) {
            s.tick = tick;
            s.blocks.clear();
        }
        s.blocks.add(key(b));

        int threshold = cfg.getInt("breaking.multi.threshold", 3);
        if (s.blocks.size() >= threshold) {
            plugin.flag(p, "MultiBreak", 2.0, s.blocks.size() + " verschiedene Blöcke im selben Tick");
            e.setCancelled(true);
        }
    }

    private static long key(Block b) {
        return ((long) (b.getX() & 0x3FFFFFF) << 38) | ((long) (b.getZ() & 0x3FFFFFF) << 12) | (b.getY() & 0xFFF);
    }

    private static double clampD(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
