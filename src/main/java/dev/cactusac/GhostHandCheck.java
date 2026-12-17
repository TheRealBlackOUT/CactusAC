package dev.cactusac;

import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Detects bed breaking when the player's eye rays are consistently blocked by solid geometry. */
final class GhostHandCheck implements Listener {
    private static final double MAX_REACH = 6.0;
    private static final int MIN_CHECKED_RAYS = 5;
    private static final double FLAG_BUFFER = 3.0;
    private static final long FLAG_COOLDOWN_MS = 1_500L;
    private static final long TELEPORT_GRACE_MS = 1_000L;

    private static final class State {
        double buffer;
        long exemptUntil;
        long lastFlag;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new HashMap<>();

    GhostHandCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block target = event.getBlock();
        if (!Tag.BEDS.isTagged(target.getType())) return;
        if (plugin.isBypassed(player)
                || !plugin.getConfig().getBoolean("ghost-hand.enabled", true)
                || plugin.handedToGrim("ghost-hand")) return;
        if (player.getGameMode() == GameMode.CREATIVE || player.isFlying()
                || player.isInsideVehicle() || player.isGliding() || player.isDead()) return;

        State state = states.computeIfAbsent(player.getUniqueId(), ignored -> new State());
        long now = System.currentTimeMillis();
        if (now < state.exemptUntil) return;

        Location eye = player.getEyeLocation();
        World world = target.getWorld();
        if (eye.getWorld() != world) return;

        BoundingBox box = target.getBoundingBox();
        // Sample every face of the bed the player can actually see from the eye position: the top and the sides facing
        // the player. A real break targets one of these faces, so the break is only suspicious when EVERY one of them
        // is covered. Sampling the top face alone flagged beds that are covered by a block but can be broken from the side.
        List<Vector> samples = faceSamples(box, eye.toVector());

        int checked = 0;
        int blocked = 0;
        String obstructionName = "unknown";
        for (Vector sample : samples) {
            Vector direction = sample.clone().subtract(eye.toVector());
            double distance = direction.length();
            if (distance < 0.1 || distance > MAX_REACH) continue;
            checked++;

            RayTraceResult hit = world.rayTraceBlocks(eye, direction.normalize(), distance,
                    FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitBlock() == null || isBedPart(hit.getHitBlock(), target)) continue;

            Block obstruction = hit.getHitBlock();
            if (!obstruction.getType().isSolid()) continue;
            BoundingBox obstructionBox = obstruction.getBoundingBox();
            if (obstructionBox.getVolume() < 0.20) continue;
            blocked++;
            obstructionName = obstruction.getType().name();
        }
        final boolean allCovered = checked >= MIN_CHECKED_RAYS && blocked == checked;

        if (allCovered) {
            state.buffer = Math.min(6.0, state.buffer + 1.5);
            if (state.buffer >= FLAG_BUFFER && now - state.lastFlag >= FLAG_COOLDOWN_MS) {
                event.setCancelled(true);
                plugin.flag(player, "Ghost Hand",
                        plugin.getConfig().getDouble("ghost-hand.weight", 3.0),
                        "Bett trotz " + blocked + "/" + checked + " blockierter Sichtstrahlen abgebaut; Hindernis="
                                + obstructionName);
                state.lastFlag = now;
                state.buffer = 1.0;
            }
        } else {
            state.buffer = Math.max(0.0, state.buffer - 1.0);
        }
    }

    /** Sample points on the faces of the box that face the eye: five on the top face, three per visible side face. */
    private static List<Vector> faceSamples(BoundingBox box, Vector eye) {
        List<Vector> out = new ArrayList<>();
        final double inset = 0.04;
        final double e = 0.002;
        double cx = (box.getMinX() + box.getMaxX()) * 0.5;
        double cz = (box.getMinZ() + box.getMaxZ()) * 0.5;
        double height = box.getMaxY() - box.getMinY();

        if (eye.getY() > box.getMaxY()) {
            double y = box.getMaxY() - e;
            double minX = box.getMinX() + inset, maxX = box.getMaxX() - inset;
            double minZ = box.getMinZ() + inset, maxZ = box.getMaxZ() - inset;
            out.add(new Vector(cx, y, cz));
            out.add(new Vector(minX, y, minZ));
            out.add(new Vector(maxX, y, minZ));
            out.add(new Vector(minX, y, maxZ));
            out.add(new Vector(maxX, y, maxZ));
        }
        double[] heights = {0.25, 0.5, 0.75};
        for (double h : heights) {
            double y = box.getMinY() + height * h;
            if (eye.getX() < box.getMinX()) out.add(new Vector(box.getMinX() + e, y, cz));
            if (eye.getX() > box.getMaxX()) out.add(new Vector(box.getMaxX() - e, y, cz));
            if (eye.getZ() < box.getMinZ()) out.add(new Vector(cx, y, box.getMinZ() + e));
            if (eye.getZ() > box.getMaxZ()) out.add(new Vector(cx, y, box.getMaxZ() - e));
        }
        return out;
    }

    private static boolean isBedPart(Block hit, Block target) {
        if (hit.equals(target)) return true;
        if (hit.getWorld() != target.getWorld() || hit.getType() != target.getType()
                || !(target.getBlockData() instanceof Bed bed)) return false;

        BlockFace facing = bed.getFacing();
        int dx = facing.getModX();
        int dz = facing.getModZ();
        int expectedX = target.getX() + (bed.getPart() == Bed.Part.FOOT ? dx : -dx);
        int expectedZ = target.getZ() + (bed.getPart() == Bed.Part.FOOT ? dz : -dz);
        return hit.getX() == expectedX && hit.getY() == target.getY() && hit.getZ() == expectedZ;
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent event) {
        resetWithGrace(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        resetWithGrace(event.getPlayer());
    }

    private void resetWithGrace(Player player) {
        State state = states.computeIfAbsent(player.getUniqueId(), ignored -> new State());
        state.buffer = 0.0;
        state.exemptUntil = System.currentTimeMillis() + TELEPORT_GRACE_MS;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }
}
