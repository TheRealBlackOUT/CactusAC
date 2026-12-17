package ac.grim.grimac.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** CactusAC: die letzten Flags je Spieler (Grim und eigene Checks), für GUI und Debug-Log. Thread-sicher. */
public final class FlagLog {
    public record Entry(long at, String check, String detail) { }

    private static final int KEEP = 20;
    private static final Map<UUID, ArrayDeque<Entry>> FLAGS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> TOTAL = new ConcurrentHashMap<>();
    private static volatile java.util.function.BiConsumer<UUID, Entry> sink;

    private FlagLog() { }

    public static void add(UUID player, String check, String detail) {
        final Entry entry = new Entry(System.currentTimeMillis(), check, detail);
        final ArrayDeque<Entry> list = FLAGS.computeIfAbsent(player, id -> new ArrayDeque<>());
        synchronized (list) {
            list.addFirst(entry);
            if (list.size() > KEEP) list.removeLast();
        }
        TOTAL.merge(player, 1, Integer::sum);
        final java.util.function.BiConsumer<UUID, Entry> out = sink;
        if (out != null) out.accept(player, entry);
    }

    public static Map<UUID, Integer> totals() {
        return Map.copyOf(TOTAL);
    }

    public static List<Entry> recent(UUID player) {
        final ArrayDeque<Entry> list = FLAGS.get(player);
        if (list == null) return List.of();
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    public static void setSink(java.util.function.BiConsumer<UUID, Entry> newSink) {
        sink = newSink;
    }
}
