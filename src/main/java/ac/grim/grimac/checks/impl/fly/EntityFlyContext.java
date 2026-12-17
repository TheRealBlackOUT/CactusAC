package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.player.GrimPlayer;

/**
 * Input of an entity fly detector for the current tick. In the tick's {@link FlyTick}, "claimedGround" means that the
 * vehicle is supported (solid block below it or liquid at its feet), "airTicks" counts consecutive unsupported ticks.
 *
 * @param gravity      vertical acceleration of the vehicle
 * @param drag         vertical drag factor per tick
 * @param jumpVelocity upward velocity of the strongest possible jump (0 for vehicles that cannot jump)
 */
public record EntityFlyContext(GrimPlayer player, FlyHistory history, FlyTick tick, EntityFlyKind kind,
                               double gravity, double drag, double jumpVelocity, double tolerance) {
}
