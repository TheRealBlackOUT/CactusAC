package ac.grim.grimac.checks.impl.fly;

/**
 * Fixed-size ring buffer of the most recent {@link FlyTick}s. Index 0 is the newest entry.
 * Not thread-safe: Grim processes a player's packets and predictions on one thread.
 */
public final class FlyHistory {
    private final FlyTick[] ring;
    private int head;
    private int size;

    public FlyHistory(int capacity) {
        if (capacity < 4) throw new IllegalArgumentException("capacity < 4");
        this.ring = new FlyTick[capacity];
    }

    public void add(FlyTick tick) {
        ring[head] = tick;
        head = (head + 1) % ring.length;
        if (size < ring.length) size++;
    }

    public int size() {
        return size;
    }

    public int capacity() {
        return ring.length;
    }

    /** @param back 0 = newest tick, 1 = the one before, ... @return null when not available */
    public FlyTick get(int back) {
        if (back < 0 || back >= size) return null;
        int idx = (head - 1 - back) % ring.length;
        if (idx < 0) idx += ring.length;
        return ring[idx];
    }

    public FlyTick latest() {
        return get(0);
    }

    public void clear() {
        java.util.Arrays.fill(ring, null);
        head = 0;
        size = 0;
    }

    /** Sum of vertical movement over the newest n ticks (fewer if less history exists). */
    public double sumDy(int n) {
        double sum = 0;
        for (int i = 0; i < n; i++) {
            FlyTick t = get(i);
            if (t == null) break;
            sum += t.dy();
        }
        return sum;
    }

    /** Largest absolute vertical movement over the newest n ticks. */
    public double maxAbsDy(int n) {
        double max = 0;
        for (int i = 0; i < n; i++) {
            FlyTick t = get(i);
            if (t == null) break;
            max = Math.max(max, Math.abs(t.dy()));
        }
        return max;
    }

    /** Number of ticks among the newest n for which the predicate holds. */
    public int count(int n, java.util.function.Predicate<FlyTick> predicate) {
        int c = 0;
        for (int i = 0; i < n; i++) {
            FlyTick t = get(i);
            if (t == null) break;
            if (predicate.test(t)) c++;
        }
        return c;
    }
}
