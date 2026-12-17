package ac.grim.grimac.checks.impl.fly;

/**
 * Tiny vertical-motion helpers for living entities (players, horses, camels, pigs, striders).
 * Vanilla order each tick: move by the current vertical velocity, then velocity = (velocity - gravity) * 0.98.
 */
public final class FlyPhysics {
    public static final double DEFAULT_GRAVITY = 0.08;
    public static final double DRAG = 0.98;
    private static final int LOOP_LIMIT = 600;

    private FlyPhysics() {
    }

    /** Vertical velocity of the next tick given this tick's velocity. */
    public static double nextDy(double dy, double gravity) {
        return (dy - gravity) * DRAG;
    }

    /** Same as {@link #nextDy(double, double)} with an explicit drag factor (boats, custom entities). */
    public static double nextDy(double dy, double gravity, double drag) {
        return (dy - gravity) * drag;
    }

    /** Height reached by a jump whose first tick moves up by v0 (1.2522 for v0 = 0.42 and default gravity). */
    public static double apexHeight(double v0, double gravity) {
        if (v0 <= 0 || gravity <= 0) return 0;
        double height = 0;
        double v = v0;
        for (int i = 0; i < LOOP_LIMIT && v > 0; i++) {
            height += v;
            v = nextDy(v, gravity);
        }
        return height;
    }

    /** Ticks a jump with initial velocity v0 keeps rising (the climbing phase only). */
    public static int riseTicks(double v0, double gravity) {
        if (v0 <= 0 || gravity <= 0) return 0;
        int ticks = 0;
        double v = v0;
        while (v > 0 && ticks < LOOP_LIMIT) {
            ticks++;
            v = nextDy(v, gravity);
        }
        return ticks;
    }

    /** Ticks needed to fall the given distance starting at rest. */
    public static int fallTicks(double distance, double gravity) {
        return fallTicks(distance, gravity, DRAG);
    }

    public static int fallTicks(double distance, double gravity, double drag) {
        if (distance <= 0) return 0;
        if (gravity <= 0) return LOOP_LIMIT;
        double v = 0;
        double fallen = 0;
        int ticks = 0;
        while (fallen < distance && ticks < LOOP_LIMIT) {
            v = nextDy(v, gravity, drag);
            fallen += -v;
            ticks++;
        }
        return ticks;
    }
}
