package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Strider;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Detects a mount that is steered although vanilla control requirements are missing (no saddle, no carrot or warped fungus
 * on a stick).
 *
 * Original idea: count steering packets. Two problems: (1) the client sends steering input for any mount, also an unsaddled
 * one that simply does not react, so packets alone flag normal players; (2) since 1.21.2 the client sends the input only
 * when it CHANGES, so "three packets within 450 ms" almost never happens for a held key. Changed here to what actually
 * proves the cheat: the player holds a movement input, the requirements are missing, and the mount really travels
 * in the direction of that input for a whole second, twice in a row. A mount wandering on its own rarely does that.
 */
final class NoSaddleCheck implements Listener {
    private static final long FLAG_COOLDOWN_MS = 1_500L;
    private static final long WINDOW_MS = 1_000L;
    private static final long SAMPLE_TICKS = 5L;
    private static final int REQUIRED_WINDOWS = 2;
    private static final double MIN_ALIGNMENT = 0.75D;
    private static final float MIN_INPUT = 0.08F;

    private static final class State {
        float sideways;
        float forward;
        String violation;
        int signature;
        long windowStart;
        World windowWorld;
        double startX;
        double startZ;
        int windows;
        long lastFlagAt;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();

    NoSaddleCheck(CactusAC plugin) {
        this.plugin = plugin;
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, SAMPLE_TICKS, SAMPLE_TICKS);
    }

    /**
     * Called on the server thread for every steering packet, including the one that releases the keys (zero input).
     * Only the latest input is stored, the decision is made in {@link #tick()}.
     */
    void handleSteering(Player player, float sideways, float forward) {
        if (player == null || !player.isOnline()) return;
        if (player.getVehicle() == null) {
            states.remove(player.getUniqueId());
            return;
        }
        State state = states.computeIfAbsent(player.getUniqueId(), ignored -> new State());
        state.sideways = sideways;
        state.forward = forward;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, State>> it = states.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, State> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline() || player.isDead() || player.getVehicle() == null) {
                it.remove();
                continue;
            }
            evaluate(player, entry.getValue(), now);
        }
    }

    private void evaluate(Player player, State state, long now) {
        if (plugin.isBypassed(player) || !plugin.getConfig().getBoolean("no-saddle.enabled", true)
                || plugin.handedToGrim("no-saddle")) {
            resetWindow(state);
            return;
        }

        org.bukkit.entity.Entity vehicle = player.getVehicle();
        boolean holding = Math.abs(state.sideways) >= MIN_INPUT || Math.abs(state.forward) >= MIN_INPUT;
        String violation = holding ? getControlViolation(player, vehicle) : null;
        if (violation == null) {
            resetWindow(state);
            return;
        }

        Location where = vehicle.getLocation();
        int signature = (int) Math.signum(state.forward) * 3 + (int) Math.signum(state.sideways);
        if (state.windowStart == 0L || !violation.equals(state.violation) || signature != state.signature
                || where.getWorld() != state.windowWorld) {
            state.windowStart = now;
            state.violation = violation;
            state.signature = signature;
            state.windowWorld = where.getWorld();
            state.startX = where.getX();
            state.startZ = where.getZ();
            return;
        }
        if (now - state.windowStart < WINDOW_MS) return;

        double dx = where.getX() - state.startX;
        double dz = where.getZ() - state.startZ;
        double moved = Math.hypot(dx, dz);
        state.windowStart = 0L; // the next sample opens a fresh window

        if (moved >= plugin.getConfig().getDouble("no-saddle.min-move", 2.0D) && followsInput(player, state, dx, dz, moved)) {
            state.windows++;
        } else {
            state.windows = 0;
            return;
        }

        if (state.windows < REQUIRED_WINDOWS || now - state.lastFlagAt < FLAG_COOLDOWN_MS) return;

        String checkName = violation.contains("ohne Sattel") ? "No Saddle" : "Invalid Vehicle Control";
        plugin.flag(player, checkName, plugin.getConfig().getDouble("no-saddle.weight", 4.0),
                String.format(java.util.Locale.ROOT, "%s (Fahrzeug folgte der Eingabe %.1f Blöcke in %d ms)",
                        violation, moved, WINDOW_MS));
        state.lastFlagAt = now;
        state.windows = 0;
    }

    /** True when the mount's displacement points the way the held input asks for (relative to the rider's yaw). */
    private static boolean followsInput(Player player, State state, double dx, double dz, double moved) {
        double yaw = Math.toRadians(player.getLocation().getYaw());
        double forwardX = -Math.sin(yaw), forwardZ = Math.cos(yaw);
        double leftX = Math.cos(yaw), leftZ = Math.sin(yaw);
        double ix = forwardX * state.forward + leftX * state.sideways;
        double iz = forwardZ * state.forward + leftZ * state.sideways;
        double length = Math.hypot(ix, iz);
        if (length < 1.0E-4 || moved < 1.0E-4) return false;
        return (dx * ix + dz * iz) / (moved * length) >= MIN_ALIGNMENT;
    }

    private static void resetWindow(State state) {
        state.windowStart = 0L;
        state.windows = 0;
        state.violation = null;
    }

    /** Returns a violation only when vanilla saddle/item requirements are missing. */
    private String getControlViolation(Player player, org.bukkit.entity.Entity vehicle) {
        if (vehicle instanceof Horse horse) {
            ItemStack saddle = horse.getInventory().getSaddle();
            if (isEmpty(saddle)) return "Horse ohne Sattel gesteuert";
            // Horses are steered directly; they do not require a rod.
            return null;
        }

        if (vehicle instanceof Strider strider) {
            if (!strider.hasSaddle()) return "Strider ohne Sattel gesteuert";
            if (!holdsEitherHand(player, Material.WARPED_FUNGUS_ON_A_STICK)) {
                return "Strider ohne Warped Fungus on a Stick gesteuert";
            }
            return null;
        }

        if (vehicle instanceof Pig pig) {
            if (!pig.hasSaddle()) return "Schwein ohne Sattel gesteuert";
            if (!holdsEitherHand(player, Material.CARROT_ON_A_STICK)) {
                return "Schwein ohne Karottenrute gesteuert";
            }
            return null;
        }

        return null;
    }

    private static boolean holdsEitherHand(Player player, Material material) {
        return player.getInventory().getItemInMainHand().getType() == material
                || player.getInventory().getItemInOffHand().getType() == material;
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }
}
