package dev.cactusac;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Checks sustained excess horizontal speed while a player controls a rideable entity. */
final class EntitySpeedCheck implements Listener {
    private static final class Sample {
        double buffer;
        double rollingDistance;
        int samples;
        long exemptUntil;
        Location last;
    }

    private final CactusAC plugin;
    private final Map<UUID, Sample> states = new HashMap<>();

    EntitySpeedCheck(CactusAC plugin) { this.plugin = plugin; }

    @EventHandler(ignoreCancelled = true)
    public void onVehicleMove(VehicleMoveEvent event) {
        Entity vehicle = event.getVehicle();
        if (!(vehicle instanceof AbstractHorse || vehicle instanceof Boat || vehicle instanceof Minecart)) return;
        Player rider = vehicle.getPassengers().stream().filter(Player.class::isInstance)
                .map(Player.class::cast).findFirst().orElse(null);
        if (rider == null || plugin.isBypassed(rider) || rider.isDead()
                || !plugin.getConfig().getBoolean("entity-speed.enabled", true)
                || plugin.handedToGrim("entity-speed")) return;

        Sample state = states.computeIfAbsent(rider.getUniqueId(), ignored -> new Sample());
        Location from = event.getFrom(), to = event.getTo();
        if (state.last == null || state.last.getWorld() != to.getWorld()) {
            state.last = to.clone();
            state.buffer = 0.0;
            state.samples = 0;
            state.rollingDistance = 0.0;
            return;
        }
        if (System.currentTimeMillis() < state.exemptUntil || rider.getVehicle() != vehicle
                || rider.isFlying() || rider.isGliding() || rider.isRiptiding()) {
            decay(state, 1.0);
            state.last = to.clone();
            return;
        }

        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double distance = Math.hypot(dx, dz);
        state.last = to.clone();
        if (distance < 0.01) {
            decay(state, 0.25);
            return;
        }

        // Ignore impulses and externally moved vehicles; the check is for sustained controlled travel.
        Vector vehicleVelocity = vehicle.getVelocity();
        Vector riderVelocity = rider.getVelocity();
        // Boats are not exempted by their own speed: a boat above one block per tick is exactly what this check looks for
        // (ice boats reach up to about 3.6 and get their own limit below).
        if ((!(vehicle instanceof Boat) && vehicleVelocity.lengthSquared() > 1.10) || riderVelocity.lengthSquared() > 0.80
                || rider.getFallDistance() > 0.0F) {
            decay(state, 1.0);
            state.samples = 0;
            return;
        }

        Material ground = to.clone().subtract(0.0, 0.35, 0.0).getBlock().getType();
        double limit = baseLimit(vehicle);
        if (vehicle instanceof Boat) {
            // Boats on ice slide very fast: about 2 blocks per tick on ice and packed ice, up to about 3.6 on blue ice
            if (ground == Material.BLUE_ICE) limit = Math.max(limit, 3.9D);
            else if (Tag.ICE.isTagged(ground)) limit = Math.max(limit, 2.3D);
        } else if (Tag.ICE.isTagged(ground)) {
            limit *= 1.75;
        }
        if (vehicle instanceof Boat && (to.getBlock().isLiquid() || to.clone().add(0, -0.2, 0).getBlock().isLiquid())) limit *= 1.35;
        if (vehicle instanceof Minecart && hasPoweredRail(to)) limit = Math.max(limit, 0.82);
        if (rider.hasPotionEffect(PotionEffectType.SPEED)) limit *= 1.20;
        if (vehicle instanceof AbstractHorse horse && horse.hasPotionEffect(PotionEffectType.SPEED)) limit *= 1.20;

        state.rollingDistance = state.samples == 0 ? distance : state.rollingDistance * 0.65 + distance * 0.35;
        state.samples = Math.min(8, state.samples + 1);
        boolean singleExcess = distance > limit * 1.30;
        boolean sustainedExcess = state.samples >= 4 && state.rollingDistance > limit * 1.12;
        if (singleExcess || sustainedExcess) state.buffer = Math.min(5.0, state.buffer + 0.5);
        else state.buffer = Math.max(0.0, state.buffer - 0.25);

        if (state.samples >= 5 && state.buffer >= 5.0) {
            plugin.flag(rider, "Entity Speed", plugin.getConfig().getDouble("entity-speed.weight", 3.0),
                    String.format(java.util.Locale.ROOT,
                            "Fahrzeugtempo %.3f (geglättet %.3f, Toleranz %.3f)", distance, state.rollingDistance, limit));
            state.buffer = 0.5;
            state.samples = 0;
            state.rollingDistance = 0.0;
        }
    }

    private static boolean hasPoweredRail(Location location) {
        for (int dy = -1; dy <= 0; dy++) {
            Material type = location.clone().add(0, dy, 0).getBlock().getType();
            if (type == Material.POWERED_RAIL) return true;
        }
        return false;
    }

    private static double baseLimit(Entity vehicle) {
        if (vehicle instanceof AbstractHorse horse) {
            double attribute = horse.getAttribute(Attribute.MOVEMENT_SPEED) == null
                    ? 0.225 : horse.getAttribute(Attribute.MOVEMENT_SPEED).getValue();
            // Horse attribute values are not block/tick speeds; retain a generous conversion margin.
            return Math.max(0.34, attribute * 2.15 + 0.12);
        }
        if (vehicle instanceof Boat) return 0.48;
        return 0.48; // Conservative minecart baseline; powered rails get a separate allowance.
    }

    private static void decay(Sample state, double amount) {
        state.buffer = Math.max(0.0, state.buffer - Math.min(amount, 0.25));
        state.samples = Math.max(0, state.samples - 1);
    }

    @EventHandler public void onTeleport(PlayerTeleportEvent event) {
        Sample state = states.get(event.getPlayer().getUniqueId());
        if (state != null) {
            state.buffer = 0.0;
            state.samples = 0;
            state.rollingDistance = 0.0;
            state.last = null;
            state.exemptUntil = System.currentTimeMillis() + 1000L;
        }
    }
    @EventHandler public void onQuit(PlayerQuitEvent event) { states.remove(event.getPlayer().getUniqueId()); }
}
