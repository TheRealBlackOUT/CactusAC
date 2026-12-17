package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared point account of the three player fly checks. Every flag of a check pays points into the account of that
 * player, the points expire after a window, and when the sum reaches the threshold the engine raises FlyConfirm.
 *
 * Default weights, set by the server owner: the hand written heuristic (FlyH) 1 point per flag, the Fly heuristics A to G 2 points per
 * flag, Grim's physics prediction 4 points per flag. A single layer alone never reaches the default threshold of 6 with
 * one flag: Grim plus a pattern check does (4 + 2), two Grim flags do (4 + 4), the hand written check alone needs six.
 *
 * Callers live on different threads (FlyEngine and Grim), so each account is
 * synchronized. The confirmation itself is not raised here: {@link #consumeConfirm(UUID)} hands it to FlyEngine on the
 * player's packet thread, where a setback is allowed to happen.
 */
public final class FlyScoreBoard {

    public enum Layer { PHYSICS, HEURISTIC, USER }

    private record Entry(long at, Layer layer, double points) { }

    private static final class Board {
        final ArrayDeque<Entry> entries = new ArrayDeque<>();
        long lastConfirm;
        boolean pending;
        String detail;
    }

    private static final Map<UUID, Board> BOARDS = new ConcurrentHashMap<>();

    private static volatile double physicsPoints = 4.0;
    private static volatile double heuristicPoints = 2.0;
    private static volatile double userPoints = 1.0;
    private static volatile double threshold = 6.0;
    private static volatile long windowMillis = 500L; // 10 ticks
    private static volatile long cooldownMillis = 0L;

    private FlyScoreBoard() {
    }

    /** Reads the weights from the engine's config section {@code FlyEngine.score}; the values are shared by all players. */
    public static void configure(ConfigManager c) {
        physicsPoints = c.getDoubleElse("FlyEngine.score.points-physics", 4.0);
        heuristicPoints = c.getDoubleElse("FlyEngine.score.points-heuristic", 2.0);
        userPoints = c.getDoubleElse("FlyEngine.score.points-user", 1.0);
        threshold = Math.max(0.5, c.getDoubleElse("FlyEngine.score.threshold", 6.0));
        windowMillis = Math.max(1, c.getIntElse("FlyEngine.score.window-ticks", 10)) * 50L;
        cooldownMillis = Math.max(0, c.getIntElse("FlyEngine.score.cooldown-ticks", 0)) * 50L;
    }

    public static double pointsFor(Layer layer) {
        return switch (layer) {
            case PHYSICS -> physicsPoints;
            case HEURISTIC -> heuristicPoints;
            case USER -> userPoints;
        };
    }

    /** Pays the configured points of the layer into the player's account. */
    public static void add(UUID player, Layer layer) {
        final double points = pointsFor(layer);
        if (points <= 0) return;

        final Board board = BOARDS.computeIfAbsent(player, id -> new Board());
        final long now = System.currentTimeMillis();
        synchronized (board) {
            prune(board, now);
            board.entries.addLast(new Entry(now, layer, points));
            if (total(board) >= threshold && now - board.lastConfirm >= cooldownMillis) {
                board.lastConfirm = now;
                board.pending = true;
                board.detail = describe(board);
            }
        }
    }

    /** @return the description of a reached threshold exactly once, or null when none is waiting */
    public static String consumeConfirm(UUID player) {
        final Board board = BOARDS.get(player);
        if (board == null) return null;
        synchronized (board) {
            if (!board.pending) return null;
            board.pending = false;
            return board.detail;
        }
    }

    /** Current sum of the unexpired points (for status output and tests). */
    public static double score(UUID player) {
        final Board board = BOARDS.get(player);
        if (board == null) return 0.0;
        synchronized (board) {
            prune(board, System.currentTimeMillis());
            return total(board);
        }
    }

    public static void clear(UUID player) {
        BOARDS.remove(player);
    }

    private static void prune(Board board, long now) {
        final long limit = now - windowMillis;
        while (!board.entries.isEmpty() && board.entries.peekFirst().at() < limit) {
            board.entries.removeFirst();
        }
    }

    private static double total(Board board) {
        double sum = 0;
        for (Entry e : board.entries) sum += e.points();
        return sum;
    }

    private static String describe(Board board) {
        double physics = 0, heuristic = 0, user = 0;
        int flags = 0;
        for (Entry e : board.entries) {
            flags++;
            switch (e.layer()) {
                case PHYSICS -> physics += e.points();
                case HEURISTIC -> heuristic += e.points();
                case USER -> user += e.points();
            }
        }
        return String.format(java.util.Locale.ROOT,
                "score %.1f of %.1f within %d ticks (%d flags: physics %.1f, pattern %.1f, hand written %.1f)",
                total(board), threshold, windowMillis / 50L, flags, physics, heuristic, user);
    }
}
