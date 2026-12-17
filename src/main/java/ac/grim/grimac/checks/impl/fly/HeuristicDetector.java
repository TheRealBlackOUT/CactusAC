package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * FlyH: the server owner's flight heuristic, reduced to independent signals.
 *
 * Every airborne tick is classified as at most ONE of hover, ascent or slow fall, so one movement can never be counted
 * twice. Ground claims (FlyG) and packet timing (Timer) are left to their own checks. Ticks arrive only when the engine
 * considers them checkable (exemptions, velocity, lag).
 */
public final class HeuristicDetector implements FlyDetector {
    private static final double DRAG = 0.98;

    private int minAirTicks = 10;
    private double limit = 8.0;
    private double residualLimit = 0.05;

    private double buffer;
    private double lastDy;
    private int lastIndex = -2;

    @Override
    public char id() {
        return 'H';
    }

    @Override
    public void reload(ConfigManager c) {
        minAirTicks = Math.max(2, c.getIntElse("FlyEngine.heuristic.min-air-ticks", 10));
        limit = Math.max(1.0, c.getDoubleElse("FlyEngine.heuristic.buffer", 8.0));
        residualLimit = Math.max(0.01, c.getDoubleElse("FlyEngine.heuristic.residual", 0.05));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        final FlyTick t = ctx.tick();
        final boolean continuous = t.index() == lastIndex + 1;
        final double previous = lastDy;
        lastIndex = t.index();
        lastDy = t.dy();

        if (t.claimedGround() || !continuous) {
            buffer = Math.max(0.0, buffer - 1.0);
            return null;
        }
        if (t.airTicks() < minAirTicks) return null;

        final double expected = (previous - ctx.gravity()) * DRAG;
        // Only movement clearly above gravity is evidence; falling faster than expected is not flight.
        if (t.dy() - expected <= residualLimit * ctx.tolerance()) {
            buffer = Math.max(0.0, buffer - 0.5);
            return null;
        }

        final String kind = Math.abs(t.dy()) < 0.012 ? "hover" : t.dy() > 0 ? "ascent" : "slow fall";
        buffer += 1.0;
        if (buffer < limit * ctx.tolerance()) return null;

        buffer *= 0.4;
        return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                "heuristic %s: dy=%.3f expected=%.3f", kind, t.dy(), expected));
    }

    @Override
    public void reset() {
        buffer = 0.0;
        lastDy = 0.0;
        lastIndex = -2;
    }
}
