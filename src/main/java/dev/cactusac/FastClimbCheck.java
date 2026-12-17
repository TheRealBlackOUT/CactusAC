package dev.cactusac;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Detects repeated excessive upward movement while the player is in contact with climbable blocks. */
final class FastClimbCheck implements Listener {
    private static final long MAX_SAMPLE_GAP_MS = 250L;
    private static final long TELEPORT_EXEMPT_MS = 1_000L;
    private static final long IMPULSE_EXEMPT_MS = 450L;
    private static final long FLAG_COOLDOWN_MS = 1_500L;
    private static final double BASE_CLIMB_LIMIT = 0.118D;
    private static final double BASE_SCAFFOLD_LIMIT = 0.205D;
    private static final double MAX_VALID_UPWARD_DELTA = 0.60D;
    private static final int REQUIRED_SUSPICIOUS_MOVES = 3;
    private static final double BUFFER_LIMIT = 3.0D;

    // Explicit names make the check independent of whether a server API release
    // includes every vine variant in Tag.CLIMBABLE. Both body and head/plant
    // variants are included because the player can contact either block state.
    private static final Set<String> VINE_MATERIALS = Set.of(
            "VINE",
            "WEEPING_VINES", "WEEPING_VINES_PLANT",
            "TWISTING_VINES", "TWISTING_VINES_PLANT",
            "CAVE_VINES", "CAVE_VINES_PLANT"
    );

    private static final class State {
        double buffer;
        int suspiciousMoves;
        long lastMoveAt;
        long exemptUntil;
        long lastFlagAt;
        double lastDy;
        boolean hasLastDy;
    }

    private record Contact(boolean climbable, boolean scaffolding, String material) { }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    FastClimbCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() == null || from.getWorld() != to.getWorld()) return;

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        if (Math.abs(dx) < 1.0E-5 && Math.abs(dy) < 1.0E-5 && Math.abs(dz) < 1.0E-5) return;

        Player player = event.getPlayer();
        if (plugin.isBypassed(player) || !plugin.getConfig().getBoolean("fast-climb.enabled", true)
                || plugin.handedToGrim("fast-climb")) {
            states.remove(player.getUniqueId());
            return;
        }

        State state = states.computeIfAbsent(player.getUniqueId(), ignored -> new State());
        long now = System.currentTimeMillis();
        if (isExempt(player, state, now)) {
            decay(state, 0.75D);
            state.lastMoveAt = now;
            return;
        }

        long elapsed = state.lastMoveAt == 0L ? 50L : now - state.lastMoveAt;
        state.lastMoveAt = now;
        if (elapsed <= 0L || elapsed > MAX_SAMPLE_GAP_MS) {
            clearEvidence(state);
            return;
        }

        // A jump (or a hop up a step) beside a ladder or scaffolding rises with a shrinking step each tick, a hacked
        // climb keeps its speed. Without this a plain jump next to a climbable block counted as three fast moves.
        final boolean decelerating = state.hasLastDy && dy < state.lastDy - 0.03D;
        state.lastDy = dy;
        state.hasLastDy = true;

        if (dy <= 0.0D || dy > MAX_VALID_UPWARD_DELTA) {
            state.suspiciousMoves = 0;
            decay(state, 0.35D);
            return;
        }

        Contact contact = findContact(from, to);
        if (!contact.climbable()) {
            state.suspiciousMoves = 0;
            decay(state, 0.45D);
            return;
        }

        // Normalize movement to a 50 ms server movement interval. Clamp the interval so
        // unusually close packets or a short lag spike cannot create an artificial speed.
        double ticks = Math.max(0.80D, Math.min(4.00D, elapsed / 50.0D));
        double upwardPerTick = dy / ticks;
        double pingAllowance = Math.min(0.035D, Math.max(0, player.getPing()) * 0.00008D);
        double configuredLimit = plugin.getConfig().getDouble("fast-climb.limit", BASE_CLIMB_LIMIT);
        double scaffoldLimit = plugin.getConfig().getDouble("fast-climb.scaffold-limit", BASE_SCAFFOLD_LIMIT);
        double limit = (contact.scaffolding() ? scaffoldLimit : configuredLimit) + pingAllowance;

        if (upwardPerTick > limit && !decelerating) {
            state.suspiciousMoves++;
            double excess = upwardPerTick - limit;
            state.buffer = Math.min(6.0D, state.buffer + (excess >= 0.12D ? 1.25D : 0.75D));
        } else {
            state.suspiciousMoves = Math.max(0, state.suspiciousMoves - 1);
            decay(state, 0.20D);
        }

        if (state.suspiciousMoves >= REQUIRED_SUSPICIOUS_MOVES && state.buffer >= BUFFER_LIMIT
                && now - state.lastFlagAt >= FLAG_COOLDOWN_MS) {
            state.lastFlagAt = now;
            plugin.flag(player, "Fast Climb", plugin.getConfig().getDouble("fast-climb.weight", 3.0D),
                    String.format(java.util.Locale.ROOT,
                            "%s: %.3f Blöcke/Tick (Limit %.3f, Ping %d ms)",
                            contact.material(), upwardPerTick, limit, player.getPing()));
            state.buffer = 1.0D;
            state.suspiciousMoves = 1;
        }
    }

    private boolean isExempt(Player player, State state, long now) {
        if (now < state.exemptUntil) return true;
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR
                || player.isFlying() || player.isGliding() || player.isInsideVehicle() || player.isDead()
                || player.isSwimming() || player.isRiptiding()
                || player.hasPotionEffect(PotionEffectType.LEVITATION)
                || player.hasPotionEffect(PotionEffectType.JUMP_BOOST)
                || player.getFallDistance() > 0.0F || player.getVelocity().getY() > 0.25D) {
            state.exemptUntil = now + 250L;
            clearEvidence(state);
            return true;
        }
        return false;
    }

    /** Looks for climbable blocks next to the player's full standing height at both ends of the move. */
    private static Contact findContact(Location from, Location to) {
        Contact first = inspectPosition(from);
        if (first.climbable() && first.scaffolding()) return first;
        Contact second = inspectPosition(to);
        if (second.climbable() && second.scaffolding()) return second;
        if (first.climbable()) return first;
        return second;
    }

    private static Contact inspectPosition(Location base) {
        World world = base.getWorld();
        if (world == null) return new Contact(false, false, "none");
        boolean climbable = false;
        boolean scaffolding = false;
        String found = "climbable block";

        // Four horizontal probes cover the player's edges; three heights cover feet, torso and head.
        double[] horizontal = {-0.34D, 0.0D, 0.34D};
        double[] heights = {0.10D, 0.85D, 1.55D};
        for (double ox : horizontal) {
            for (double oz : horizontal) {
                for (double height : heights) {
                    double x = base.getX() + ox;
                    double y = base.getY() + height;
                    double z = base.getZ() + oz;
                    int blockX = floor(x), blockY = floor(y), blockZ = floor(z);
                    if (blockY < world.getMinHeight() || blockY >= world.getMaxHeight()
                            || !world.isChunkLoaded(blockX >> 4, blockZ >> 4)) continue;
                    Material type = world.getBlockAt(blockX, blockY, blockZ).getType();
                    if (type == Material.SCAFFOLDING) {
                        scaffolding = true;
                        climbable = true;
                        found = "SCAFFOLDING";
                    } else if (isClimbableMaterial(type)) {
                        climbable = true;
                        if (!scaffolding) found = type.name();
                    }
                }
            }
        }
        return new Contact(climbable, scaffolding, found);
    }

    private static boolean isClimbableMaterial(Material type) {
        return Tag.CLIMBABLE.isTagged(type) || VINE_MATERIALS.contains(type.name());
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    private static void decay(State state, double amount) {
        state.buffer = Math.max(0.0D, state.buffer - amount);
    }

    private static void clearEvidence(State state) {
        state.buffer = 0.0D;
        state.suspiciousMoves = 0;
    }

    private void exempt(Player player, long millis) {
        State state = states.computeIfAbsent(player.getUniqueId(), ignored -> new State());
        state.exemptUntil = System.currentTimeMillis() + millis;
        state.lastMoveAt = 0L;
        clearEvidence(state);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        exempt(event.getPlayer(), 750L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent event) {
        exempt(event.getPlayer(), TELEPORT_EXEMPT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVelocity(PlayerVelocityEvent event) {
        exempt(event.getPlayer(), IMPULSE_EXEMPT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        exempt(event.getPlayer(), TELEPORT_EXEMPT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }
}
