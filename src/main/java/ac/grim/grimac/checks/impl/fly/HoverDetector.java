package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * FlyA, hover: the player stays in the air without any vertical movement.
 *
 * Gravity pulls every airborne player down by a growing amount each tick, and even the apex of a jump moves by about
 * 0.003 for a single tick only. Standing still in the air for many ticks is therefore impossible without one of the
 * exempt situations (liquid, web, ladder, levitation, vehicle, flight ability), which the exemptions already removed.
 */
public final class HoverDetector implements FlyDetector {
    private double maxDy = 0.035;
    private int minTicks = 12;
    private int minAirTicks = 4;
    private int streak;

    @Override
    public char id() {
        return 'A';
    }

    @Override
    public void reload(ConfigManager c) {
        maxDy = c.getDoubleElse("FlyEngine.hover.max-dy", 0.035);
        minTicks = Math.max(4, c.getIntElse("FlyEngine.hover.min-ticks", 12));
        minAirTicks = Math.max(1, c.getIntElse("FlyEngine.hover.min-air-ticks", 4));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        FlyTick t = ctx.tick();
        if (t.claimedGround() || t.airTicks() < minAirTicks) {
            streak = 0;
            return null;
        }

        if (Math.abs(t.dy()) <= maxDy) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        // Slow connections get a longer window before the pattern counts as proven
        int needed = (int) Math.ceil(minTicks * ctx.tolerance());
        if (streak >= needed) {
            int shown = streak;
            streak = needed / 2; // keep flagging at intervals while the hover continues
            return new FlyFinding(id(), "hover " + shown + " ticks, |dy|<=" + maxDy + " air=" + t.airTicks());
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
