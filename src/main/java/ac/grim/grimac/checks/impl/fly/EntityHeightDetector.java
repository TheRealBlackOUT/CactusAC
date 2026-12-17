package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * EntityFlyC, height budget: the vehicle climbed higher above its last support than it can.
 *
 * Horses and camels may jump, so their budget is the apex of the strongest possible jump (jump strength attribute plus
 * margin for jump boost). Pigs, striders and boats cannot jump at all and only get the step allowance.
 */
public final class EntityHeightDetector implements EntityFlyDetector {
    private double stepAllowance = 0.6;
    private double slack = 0.3;
    private int minTicks = 2;
    private int streak;

    @Override
    public char id() {
        return 'C';
    }

    @Override
    public void reload(ConfigManager c) {
        stepAllowance = c.getDoubleElse("EntityFlyEngine.height.step-allowance", 0.6);
        slack = c.getDoubleElse("EntityFlyEngine.height.slack", 0.3);
        minTicks = Math.max(1, c.getIntElse("EntityFlyEngine.height.min-ticks", 2));
    }

    @Override
    public FlyFinding check(EntityFlyContext ctx) {
        FlyTick t = ctx.tick();
        if (t.claimedGround()) {
            streak = 0;
            return null;
        }

        double jump = ctx.kind().canJump() ? FlyPhysics.apexHeight(ctx.jumpVelocity(), ctx.gravity()) : 0.0;
        double budget = jump + stepAllowance + slack;
        double gained = t.heightAboveGround();

        if (gained > budget) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        if (streak >= minTicks) {
            streak = 0;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "%s height %.2f above support, budget %.2f", ctx.kind(), gained, budget));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
