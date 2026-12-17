package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * EntityFlyE, air time: the vehicle has been unsupported longer than a jump plus the fall from its peak can take.
 * Boats use a deliberately weak gravity (0.03, no drag) so a legitimate slow fall can never trip the limit.
 */
public final class EntityAirTimeDetector implements EntityFlyDetector {
    private static final double BOAT_GRAVITY = 0.03;
    private static final double BOAT_DRAG = 1.0;

    private int slack = 14;
    private double toleranceWeight = 0.15;
    private int cooldown;

    @Override
    public char id() {
        return 'E';
    }

    @Override
    public void reload(ConfigManager c) {
        slack = Math.max(4, c.getIntElse("EntityFlyEngine.airtime.slack-ticks", 14));
        toleranceWeight = c.getDoubleElse("EntityFlyEngine.airtime.tolerance-weight", 0.15);
    }

    @Override
    public FlyFinding check(EntityFlyContext ctx) {
        if (cooldown > 0) cooldown--;
        FlyTick t = ctx.tick();
        if (t.claimedGround() || cooldown > 0) return null;

        boolean boat = ctx.kind() == EntityFlyKind.BOAT;
        double gravity = boat ? BOAT_GRAVITY : ctx.gravity();
        double drag = boat ? BOAT_DRAG : ctx.drag();
        double drop = Math.max(0, t.dropFromPeak());

        int rise = ctx.kind().canJump() ? FlyPhysics.riseTicks(ctx.jumpVelocity(), gravity) : 0;
        int natural = rise + FlyPhysics.fallTicks(drop, gravity, drag);
        int allowed = (int) Math.ceil(natural * (1.0 + toleranceWeight * (ctx.tolerance() - 1.0))) + slack;

        if (t.airTicks() > allowed) {
            cooldown = 10;
            return new FlyFinding(id(), ctx.kind() + " air time " + t.airTicks() + " ticks, allowed " + allowed);
        }
        return null;
    }

    @Override
    public void reset() {
        cooldown = 0;
    }
}
