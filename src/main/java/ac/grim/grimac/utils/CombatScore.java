package ac.grim.grimac.utils;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * CactusAC: shared point account of the combat checks. Grim pays 4 points per flag, CactusAC checks 2. Confirmed means
 * the threshold is reached within the window AND Grim or at least two different checks took part, so one repeating false
 * positive cannot confirm itself. A confirmed player's hits are ghost hits for a while; nobody is kicked here.
 */
public final class CombatScore {
    private record Entry(long at, String source, double points, boolean grim) { }

    private static final Map<UUID, ArrayDeque<Entry>> ENTRIES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> GHOST_UNTIL = new ConcurrentHashMap<>();

    private static volatile long windowMillis = 5_000L;
    private static volatile long ghostMillis = 5_000L;
    private static volatile double threshold = 6.0;

    private CombatScore() { }

    public static void configure(int windowSeconds, int ghostSeconds, double newThreshold) {
        windowMillis = Math.max(1, windowSeconds) * 1000L;
        ghostMillis = Math.max(1, ghostSeconds) * 1000L;
        threshold = Math.max(0.5, newThreshold);
    }

    /** @return true when this flag starts a new ghost phase */
    public static boolean add(UUID player, String source, boolean grim) {
        final long now = System.currentTimeMillis();
        final ArrayDeque<Entry> list = ENTRIES.computeIfAbsent(player, id -> new ArrayDeque<>());
        synchronized (list) {
            list.removeIf(e -> e.at() < now - windowMillis);
            list.addLast(new Entry(now, source, grim ? 4.0 : 2.0, grim));
            final double sum = list.stream().mapToDouble(Entry::points).sum();
            final boolean independent = list.stream().anyMatch(Entry::grim)
                    || list.stream().map(Entry::source).distinct().count() >= 2;
            if (sum < threshold || !independent) return false;
            final boolean fresh = !isGhost(player);
            GHOST_UNTIL.put(player, now + ghostMillis);
            return fresh;
        }
    }

    public static boolean isGhost(UUID player) {
        return GHOST_UNTIL.getOrDefault(player, 0L) > System.currentTimeMillis();
    }
}
