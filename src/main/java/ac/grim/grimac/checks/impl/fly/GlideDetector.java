package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * FlyC, glide: the player falls slower than gravity allows.
 *
 * While falling, each tick's vertical movement follows (dy - gravity) * 0.98 from the previous one. A player that keeps
 * dropping more slowly than that, tick after tick, is cancelling part of gravity (glide, slow fall without the
 * effect, partial fly). Falling into water, webs, ladders, slow falling and elytra were exempted beforehand.
 */
public final class GlideDetector implements FlyDetector {
    private double tolerance = 0.03;
    private int minStreak = 7;
    private int minAirTicks = 6;
    private int streak;

    @Override
    public char id() {
        return 'C';
    }

    @Override
    public void reload(ConfigManager c) {
        tolerance = c.getDoubleElse("FlyEngine.glide.tolerance", 0.03);
        minStreak = Math.max(3, c.getIntElse("FlyEngine.glide.min-streak", 7));
        minAirTicks = Math.max(3, c.getIntElse("FlyEngine.glide.min-air-ticks", 6));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        FlyTick t = ctx.tick();
        FlyTick prev = ctx.history().get(1);
        if (t.claimedGround() || t.airTicks() < minAirTicks || prev == null || prev.dy() >= 0.0 || t.dy() >= 0.0) {
            streak = 0;
            return null;
        }

        double expected = FlyPhysics.nextDy(prev.dy(), ctx.gravity());
        double slower = t.dy() - expected; // positive when the player falls less than gravity would make it
        if (slower > tolerance) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        int needed = (int) Math.ceil(minStreak * Math.min(1.5, ctx.tolerance()));
        if (streak >= needed) {
            int shown = streak;
            streak = needed / 2;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "glide %d ticks, dy=%.4f expected=%.4f", shown, t.dy(), expected));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
