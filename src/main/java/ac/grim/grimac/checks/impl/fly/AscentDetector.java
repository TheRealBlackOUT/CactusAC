package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * FlyB, ascent: the player rises faster than gravity allows.
 *
 * In the air the vertical velocity of the next tick is (dy - gravity) * 0.98, so a rising player must slow down every
 * tick. Rising at constant or growing speed for several ticks in a row is only possible with an upward force the
 * server never granted (velocity, bounce, effect: all exempt before this runs).
 */
public final class AscentDetector implements FlyDetector {
    private double tolerance = 0.035;
    private int minStreak = 4;
    private int minAirTicks = 3;
    private int streak;

    @Override
    public char id() {
        return 'B';
    }

    @Override
    public void reload(ConfigManager c) {
        tolerance = c.getDoubleElse("FlyEngine.ascent.tolerance", 0.035);
        minStreak = Math.max(2, c.getIntElse("FlyEngine.ascent.min-streak", 4));
        minAirTicks = Math.max(2, c.getIntElse("FlyEngine.ascent.min-air-ticks", 3));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        FlyTick t = ctx.tick();
        FlyTick prev = ctx.history().get(1);
        if (t.claimedGround() || t.airTicks() < minAirTicks || prev == null || t.dy() <= 0.0) {
            streak = 0;
            return null;
        }

        double expected = FlyPhysics.nextDy(prev.dy(), ctx.gravity());
        if (t.dy() > expected + tolerance) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        if (streak >= minStreak) {
            int shown = streak;
            streak = minStreak / 2;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "ascent %d ticks, dy=%.4f allowed<=%.4f", shown, t.dy(), expected + tolerance));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
