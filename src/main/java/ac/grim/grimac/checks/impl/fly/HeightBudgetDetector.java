package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.utils.nmsutil.JumpPower;

/**
 * FlyD, height budget: the player climbed higher above their last ground contact than a jump can reach.
 *
 * The budget is the apex of a jump with the player's own jump power (attribute and honey factor included, jump boost is
 * exempt), a step allowance for leaving the ground from a stair or slab, and a small slack. Climbing past it without a
 * granted velocity means the player is flying up, however slowly.
 */
public final class HeightBudgetDetector implements FlyDetector {
    private double stepAllowance = 0.6;
    private double slack = 0.3;
    private int minTicks = 2;
    private int streak;

    @Override
    public char id() {
        return 'D';
    }

    @Override
    public void reload(ConfigManager c) {
        stepAllowance = c.getDoubleElse("FlyEngine.height.step-allowance", 0.6);
        slack = c.getDoubleElse("FlyEngine.height.slack", 0.3);
        minTicks = Math.max(1, c.getIntElse("FlyEngine.height.min-ticks", 2));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        FlyTick t = ctx.tick();
        if (t.claimedGround()) {
            streak = 0;
            return null;
        }

        double jump = JumpPower.getJumpPower(ctx.player());
        if (jump <= 0) jump = 0.42;
        double budget = FlyPhysics.apexHeight(jump, ctx.gravity()) + stepAllowance + slack;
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
                    "height %.2f above ground, budget %.2f", gained, budget));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
