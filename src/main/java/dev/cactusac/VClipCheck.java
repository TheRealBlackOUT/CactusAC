package dev.cactusac;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * VClip: detects a player crossing a real block collision volume during an otherwise
 * near-vertical position update. It deliberately reports only; a single large delta
 * or a collision-shape edge is never enough to punish a player.
 */
final class VClipCheck implements Listener {
    private static final double HALF_WIDTH = 0.30;
    private static final double PLAYER_HEIGHT = 1.80;
    private static final double SAMPLE_STEP = 0.075;
    private static final int MIN_AGE_TICKS = 30;
    private static final int REQUIRED_HITS = 2;
    private static final double BUFFER_LIMIT = 3.0;

    private static final class State {
        double buffer;
        int consecutive;
        long joinedAt;
        long exemptUntil;
        long lastAlert;
        boolean joined;
    }

    private record SweepResult(boolean crossed, double penetration, int samples, String blockName) { }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    VClipCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJoin(PlayerJoinEvent event) {
        State state = states.computeIfAbsent(event.getPlayer().getUniqueId(), id -> new State());
        state.joinedAt = System.currentTimeMillis();
        state.joined = true;
        exempt(state, 1500L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || from.getWorld() == null || from.getWorld() != to.getWorld()) return;

        Player player = event.getPlayer();
        if (plugin.isBypassed(player) || !plugin.getConfig().getBoolean("vclip.enabled", true)
                || plugin.handedToGrim("vclip")) return;

        State state = states.computeIfAbsent(player.getUniqueId(), id -> new State());
        if (!state.joined) {
            state.joined = true;
            state.joinedAt = System.currentTimeMillis();
        }

        // Teleports are separate server actions; never interpret their displacement as movement.
        if (event instanceof PlayerTeleportEvent) {
            exempt(state, 1200L);
            return;
        }

        if (isExempt(player, state)) {
            decay(state, 0.8);
            return;
        }

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double horizontal = Math.hypot(dx, dz);
        double absoluteY = Math.abs(dy);

        // The reference check is specifically about large vertical movement. Small step,
        // jump, knockback and ordinary movement deltas are filtered before world queries.
        if (absoluteY < 1.05 || absoluteY > 8.0 || horizontal > 0.32
                || absoluteY / Math.max(0.001, Math.sqrt(dx * dx + dy * dy + dz * dz)) < 0.94) {
            decay(state, 0.45);
            return;
        }

        if (state.joined && System.currentTimeMillis() - state.joinedAt < MIN_AGE_TICKS * 50L
                || !isAreaLoaded(from, to)) {
            decay(state, 0.5);
            return;
        }

        SweepResult result = sweep(from, to);
        if (!result.crossed() || result.penetration() < 0.60) {
            state.consecutive = 0;
            decay(state, 0.65);
            return;
        }

        state.consecutive++;
        state.buffer += result.penetration() >= 1.35 ? 2.0 : 1.5;
        if (state.consecutive >= REQUIRED_HITS && state.buffer >= BUFFER_LIMIT) {
            long now = System.currentTimeMillis();
            if (now - state.lastAlert >= 1800L) {
                state.lastAlert = now;
                plugin.alert(player, String.format(java.util.Locale.ROOT,
                        "VClip: %.2f vertikale Bewegung durch %s (Penetration %.2f)",
                        dy, result.blockName(), result.penetration()));
            }
            // Reference VClip is treated as an alert check, not an automatic punishment.
            state.buffer = 1.0;
            state.consecutive = 0;
        }
    }

    /**
     * Samples the complete player AABB along the movement segment and tests it against
     * actual Bukkit voxel collision boxes. Partial blocks are therefore handled without
     * treating their entire block-space as solid.
     */
    private SweepResult sweep(Location from, Location to) {
        World world = from.getWorld();
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = Math.max(2, Math.min(160, (int) Math.ceil(distance / SAMPLE_STEP)));

        Set<Long> visited = new HashSet<>();
        List<BoundingBox> collisionBoxes = new ArrayList<>();
        double longestRun = 0.0;
        double currentRun = 0.0;
        String crossedBlock = "solid block";
        int intersectingSamples = 0;

        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            double x = from.getX() + dx * t;
            double y = from.getY() + dy * t;
            double z = from.getZ() + dz * t;
            BoundingBox playerBox = new BoundingBox(x - HALF_WIDTH, y, z - HALF_WIDTH,
                    x + HALF_WIDTH, y + PLAYER_HEIGHT, z + HALF_WIDTH);

            int minX = floor(playerBox.getMinX()), maxX = floor(playerBox.getMaxX());
            int minY = floor(playerBox.getMinY()), maxY = floor(playerBox.getMaxY());
            int minZ = floor(playerBox.getMinZ()), maxZ = floor(playerBox.getMaxZ());
            boolean intersects = false;
            String materialName = crossedBlock;

            for (int bx = minX; bx <= maxX && !intersects; bx++) {
                for (int by = minY; by <= maxY && !intersects; by++) {
                    for (int bz = minZ; bz <= maxZ && !intersects; bz++) {
                        if (by < world.getMinHeight() || by >= world.getMaxHeight()
                                || !world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                        long key = blockKey(bx, by, bz);
                        if (!visited.add(key)) continue;
                        Block block = world.getBlockAt(bx, by, bz);
                        if (block.isPassable()) continue;
                        for (BoundingBox local : block.getCollisionShape().getBoundingBoxes()) {
                            BoundingBox absolute = local.clone().shift(bx, by, bz);
                            collisionBoxes.add(absolute);
                        }
                    }
                }
            }

            for (BoundingBox collision : collisionBoxes) {
                if (playerBox.overlaps(collision)) {
                    intersects = true;
                    materialName = "block collision";
                    break;
                }
            }

            if (intersects) {
                intersectingSamples++;
                currentRun += distance / steps;
                longestRun = Math.max(longestRun, currentRun);
                crossedBlock = materialName;
            } else {
                currentRun = 0.0;
            }
        }
        return new SweepResult(longestRun > 0.0, longestRun, intersectingSamples, crossedBlock);
    }

    private boolean isExempt(Player player, State state) {
        if (System.currentTimeMillis() < state.exemptUntil) return true;
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR
                || player.isFlying() || player.isGliding() || player.isInsideVehicle() || player.isDead()
                || player.isSwimming() || player.isRiptiding() || player.isClimbing()
                || player.getVelocity().lengthSquared() > 0.80) {
            exempt(state, 500L);
            return true;
        }
        return false;
    }

    private boolean isAreaLoaded(Location from, Location to) {
        World world = from.getWorld();
        int minX = floor(Math.min(from.getX(), to.getX()) - 0.5);
        int maxX = floor(Math.max(from.getX(), to.getX()) + 0.5);
        int minZ = floor(Math.min(from.getZ(), to.getZ()) - 0.5);
        int maxZ = floor(Math.max(from.getZ(), to.getZ()) + 0.5);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!world.isChunkLoaded(cx, cz)) return false;
            }
        }
        return true;
    }

    private static long blockKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12)
                | ((long) y & 0xFFFL);
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    private static void decay(State state, double amount) {
        state.buffer = Math.max(0.0, state.buffer - amount);
        if (state.buffer == 0.0) state.consecutive = 0;
    }

    private static void exempt(State state, long millis) {
        state.buffer = 0.0;
        state.consecutive = 0;
        state.exemptUntil = System.currentTimeMillis() + millis;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent event) {
        State state = states.computeIfAbsent(event.getPlayer().getUniqueId(), id -> new State());
        exempt(state, 1200L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVelocity(PlayerVelocityEvent event) {
        State state = states.computeIfAbsent(event.getPlayer().getUniqueId(), id -> new State());
        exempt(state, 700L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }
}
