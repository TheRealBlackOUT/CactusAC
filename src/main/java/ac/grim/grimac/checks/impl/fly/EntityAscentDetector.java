package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * EntityFlyB, ascent: an unsupported vehicle rises faster than gravity lets it.
 *
 * Living mounts follow the player's vertical formula, so a rising horse must slow down every tick. Boats have no jump:
 * any sustained rise in the air is suspicious, because bubble columns and water count as support and never get here.
 */
public final class EntityAscentDetector implements EntityFlyDetector {
    private double tolerance = 0.035;
    private double boatRise = 0.05;
    private int minStreak = 4;
    private int streak;

    @Override
    public char id() {
        return 'B';
    }

    @Override
    public void reload(ConfigManager c) {
        tolerance = c.getDoubleElse("EntityFlyEngine.ascent.tolerance", 0.035);
        boatRise = c.getDoubleElse("EntityFlyEngine.ascent.boat-rise", 0.05);
        minStreak = Math.max(2, c.getIntElse("EntityFlyEngine.ascent.min-streak", 4));
    }

    @Override
    public FlyFinding check(EntityFlyContext ctx) {
        FlyTick t = ctx.tick();
        FlyTick prev = ctx.history().get(1);
        if (t.claimedGround() || t.airTicks() < 3 || prev == null || t.dy() <= 0.0) {
            streak = 0;
            return null;
        }

        boolean suspicious;
        double allowed;
        if (ctx.kind().livingPhysics()) {
            allowed = FlyPhysics.nextDy(prev.dy(), ctx.gravity(), ctx.drag()) + tolerance;
            suspicious = t.dy() > allowed;
        } else {
            allowed = boatRise;
            suspicious = t.dy() > allowed;
        }

        if (suspicious) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        if (streak >= minStreak) {
            int shown = streak;
            streak = minStreak / 2;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "%s ascent %d ticks, dy=%.4f allowed<=%.4f", ctx.kind(), shown, t.dy(), allowed));
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
