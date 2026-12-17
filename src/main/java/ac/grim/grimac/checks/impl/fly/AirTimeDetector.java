package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.utils.nmsutil.JumpPower;

/**
 * FlyF, air time: the player stays airborne longer than a jump plus the fall from its peak can take.
 *
 * The allowed time is the rise of a jump with the player's jump power plus the time needed to fall the distance from
 * the highest point reached. It does not look at how the player moved, only at how long it took, so it still catches a
 * hack that fakes plausible vertical movement. Ping and jitter widen the limit.
 */
public final class AirTimeDetector implements FlyDetector {
    private int slack = 14;
    private double toleranceWeight = 0.15;
    private int cooldown;

    @Override
    public char id() {
        return 'F';
    }

    @Override
    public void reload(ConfigManager c) {
        slack = Math.max(4, c.getIntElse("FlyEngine.airtime.slack-ticks", 14));
        toleranceWeight = c.getDoubleElse("FlyEngine.airtime.tolerance-weight", 0.15);
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        if (cooldown > 0) cooldown--;
        FlyTick t = ctx.tick();
        if (t.claimedGround() || cooldown > 0) return null;

        double jump = JumpPower.getJumpPower(ctx.player());
        if (jump <= 0) jump = 0.42;
        double gravity = ctx.gravity();

        int natural = FlyPhysics.riseTicks(jump, gravity) + FlyPhysics.fallTicks(Math.max(0, t.dropFromPeak()), gravity);
        int allowed = (int) Math.ceil(natural * (1.0 + toleranceWeight * (ctx.tolerance() - 1.0))) + slack;

        if (t.airTicks() > allowed) {
            cooldown = 10;
            return new FlyFinding(id(), "air time " + t.airTicks() + " ticks, allowed " + allowed
                    + " (dropped " + String.format(java.util.Locale.ROOT, "%.2f", Math.max(0, t.dropFromPeak())) + ")");
        }
        return null;
    }

    @Override
    public void reset() {
        cooldown = 0;
    }
}
