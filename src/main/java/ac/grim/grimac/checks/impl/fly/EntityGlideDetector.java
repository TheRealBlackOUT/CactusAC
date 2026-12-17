package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * EntityFlyD, glide: a living mount falls slower than gravity allows. Boats are skipped, their vertical motion in the air
 * is not modelled closely enough to judge a rate (they are covered by hover, ascent and air time).
 */
public final class EntityGlideDetector implements EntityFlyDetector {
    private double tolerance = 0.03;
    private int minStreak = 7;
    private int streak;

    @Override
    public char id() {
        return 'D';
    }

    @Override
    public void reload(ConfigManager c) {
        tolerance = c.getDoubleElse("EntityFlyEngine.glide.tolerance", 0.03);
        minStreak = Math.max(3, c.getIntElse("EntityFlyEngine.glide.min-streak", 7));
    }

    @Override
    public FlyFinding check(EntityFlyContext ctx) {
        FlyTick t = ctx.tick();
        FlyTick prev = ctx.history().get(1);
        if (!ctx.kind().livingPhysics() || t.claimedGround() || t.airTicks() < 6
                || prev == null || prev.dy() >= 0.0 || t.dy() >= 0.0) {
            streak = 0;
            return null;
        }

        double expected = FlyPhysics.nextDy(prev.dy(), ctx.gravity(), ctx.drag());
        if (t.dy() - expected > tolerance) {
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
                    "%s glide %d ticks, dy=%.4f expected=%.4f", ctx.kind(), shown, t.dy(), expected));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
