package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * EntityFlyA, hover: a vehicle that stays at one height with nothing solid or liquid under it.
 *
 * Boats float on liquids and horses stand on blocks, both counted as support. An unsupported vehicle must fall; one that
 * does not move vertically for many ticks is being held up by the rider (boat fly, horse fly, entity speed hovering).
 */
public final class EntityHoverDetector implements EntityFlyDetector {
    private double maxDy = 0.035;
    private int minTicks = 10;
    private int streak;

    @Override
    public char id() {
        return 'A';
    }

    @Override
    public void reload(ConfigManager c) {
        maxDy = c.getDoubleElse("EntityFlyEngine.hover.max-dy", 0.035);
        minTicks = Math.max(4, c.getIntElse("EntityFlyEngine.hover.min-ticks", 10));
    }

    @Override
    public FlyFinding check(EntityFlyContext ctx) {
        FlyTick t = ctx.tick();
        if (t.claimedGround() || t.airTicks() < 3) {
            streak = 0;
            return null;
        }

        if (Math.abs(t.dy()) <= maxDy) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        int needed = (int) Math.ceil(minTicks * ctx.tolerance());
        if (streak >= needed) {
            int shown = streak;
            streak = needed / 2;
            return new FlyFinding(id(), ctx.kind() + " hover " + shown + " ticks, |dy|<=" + maxDy);
        }
        return null;
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
