package dev.cactusac;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Welt-Cache fuer das Raum-Culling: pro Chunk ein Bit je Block ("offen", also nicht vollstaendig undurchsichtig)
 * und je Spalte die Hoehe des obersten undurchsichtigen Blocks. Dazu der Flood-Fill, der bestimmt, welche
 * Bloecke ein Spieler sehen darf. Reines Java, ohne Bukkit.
 *
 * Sichtbar ist (unter der Oberflaeche): der zusammenhaengende offene Raum um die Augenposition, offene Raeume,
 * die ueber Oeffnungen von draussen (Himmel) einsehbar sind (begrenzte Tiefe), und die Waende direkt daran.
 */
final class RoomCullGrid {

    static final long[] ALL_OPEN = new long[64];

    static {
        Arrays.fill(ALL_OPEN, -1L);
    }

    final int minY;
    final int sectionCount;
    private final ConcurrentHashMap<Long, Chunk> chunks = new ConcurrentHashMap<>();

    RoomCullGrid(int minY, int sectionCount) {
        this.minY = minY;
        this.sectionCount = sectionCount;
    }

    static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    static int keyX(long key) {
        return (int) (key >> 32);
    }

    static int keyZ(long key) {
        return (int) key;
    }

    int maxY() {
        return minY + sectionCount * 16;
    }

    /** Ein Chunk: offene Bloecke je Abschnitt (null = alles zu, ALL_OPEN = alles offen) und oberste feste Hoehe je Spalte. */
    static final class Chunk {
        final long[][] open;
        final short[] top = new short[256];

        Chunk(int sections) {
            open = new long[sections][];
            Arrays.fill(top, Short.MIN_VALUE);
        }

        boolean isOpen(int lx, int ly, int lz, int section) {
            long[] s = open[section];
            if (s == null) return false;
            int idx = (ly << 8) | (lz << 4) | lx;
            return (s[idx >> 6] >>> (idx & 63) & 1L) != 0;
        }
    }

    Chunk get(int cx, int cz) {
        return chunks.get(key(cx, cz));
    }

    void put(int cx, int cz, Chunk c) {
        chunks.put(key(cx, cz), c);
    }

    void remove(int cx, int cz) {
        chunks.remove(key(cx, cz));
    }

    int size() {
        return chunks.size();
    }

    Iterable<Long> keys() {
        return chunks.keySet();
    }

    /** Baut einen Chunk aus den Block-States je Abschnitt (null = Abschnitt fehlt, zaehlt als Luft). */
    Chunk build(int[][] states, boolean[] open) {
        Chunk c = new Chunk(sectionCount);
        for (int si = 0; si < sectionCount; si++) {
            int[] st = states[si];
            if (st == null) {
                c.open[si] = ALL_OPEN;
                continue;
            }
            long[] bits = new long[64];
            int count = 0;
            for (int i = 0; i < 4096; i++) {
                if (open[st[i]]) {
                    bits[i >> 6] |= 1L << (i & 63);
                    count++;
                }
            }
            c.open[si] = count == 0 ? null : count == 4096 ? ALL_OPEN : bits;
        }
        for (int col = 0; col < 256; col++) {
            c.top[col] = scanTop(c, col, sectionCount * 16 - 1);
        }
        return c;
    }

    private short scanTop(Chunk c, int col, int fromLy) {
        for (int ly = fromLy; ly >= 0; ly--) {
            int si = ly >> 4;
            long[] s = c.open[si];
            boolean isOpen;
            if (s == null) isOpen = false;
            else if (s == ALL_OPEN) isOpen = true;
            else {
                int idx = ((ly & 15) << 8) | col;
                isOpen = (s[idx >> 6] >>> (idx & 63) & 1L) != 0;
            }
            if (!isOpen) return (short) (minY + ly);
        }
        return Short.MIN_VALUE;
    }

    /**
     * Aktualisiert einen Block (z. B. aus einem Block-Change-Paket).
     * @return 1 wenn sich "offen" geaendert hat, 0 wenn nicht, -1 wenn der Chunk unbekannt ist.
     */
    int setOpen(int x, int y, int z, boolean nowOpen) {
        Chunk c = get(x >> 4, z >> 4);
        if (c == null || y < minY || y >= maxY()) return -1;
        int ly = y - minY;
        int si = ly >> 4;
        int lx = x & 15;
        int lz = z & 15;
        boolean was = c.isOpen(lx, ly & 15, lz, si);
        if (was == nowOpen) return 0;
        long[] old = c.open[si];
        long[] copy = (old == null || old == ALL_OPEN) ? new long[64] : old.clone();
        if (old == ALL_OPEN) Arrays.fill(copy, -1L);
        int idx = ((ly & 15) << 8) | (lz << 4) | lx;
        if (nowOpen) copy[idx >> 6] |= 1L << (idx & 63);
        else copy[idx >> 6] &= ~(1L << (idx & 63));
        c.open[si] = copy;
        int col = (lz << 4) | lx;
        short t = c.top[col];
        if (!nowOpen) {
            if (t == Short.MIN_VALUE || y > t) c.top[col] = (short) y;
        } else if (y == t) {
            c.top[col] = scanTop(c, col, ly - 1);
        }
        return 1;
    }

    /** -1 unbekannt, 0 zu, 1 offen. */
    int open(int x, int y, int z) {
        Chunk c = get(x >> 4, z >> 4);
        if (c == null) return -1;
        if (y < minY || y >= maxY()) return 0;
        int ly = y - minY;
        return c.isOpen(x & 15, ly & 15, z & 15, ly >> 4) ? 1 : 0;
    }

    /** Oberste feste Hoehe der Spalte, Short.MIN_VALUE wenn unbekannt oder keine. */
    int top(int x, int z) {
        Chunk c = get(x >> 4, z >> 4);
        return c == null ? Short.MIN_VALUE : c.top[((z & 15) << 4) | (x & 15)];
    }

    /**
     * true, wenn der Block an einer Seite zur Luft frei liegt: eine Nachbarspalte hat ihre Oberflaeche unter ihm
     * (alles darueber ist offen) oder ihr Chunk ist unbekannt (dann lieber sichtbar lassen).
     */
    boolean exposedHoriz(int x, int y, int z) {
        for (int d = 0; d < 4; d++) {
            int nx = x + HDIRS[d][0];
            int nz = z + HDIRS[d][1];
            Chunk c = get(nx >> 4, nz >> 4);
            if (c == null) return true;
            if (c.top[((nz & 15) << 4) | (nx & 15)] < y) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- Flood-Fill

    static final class Result {
        /** Sichtbare Bloecke (offene Raeume und Waende) je Chunk; Bit = ((y - minY) << 8) | (lz << 4) | lx. */
        final Map<Long, BitSet> visible = new HashMap<>();
        boolean incomplete;
        int nodes;
        boolean capped;
    }

    private static final class LongList {
        long[] a = new long[1024];
        int n;

        void add(long v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }
    }

    private final class Ctx {
        final Result r = new Result();
        final int ex, ey, ez, radius, nodeCap;
        final Map<Long, BitSet> seen = new HashMap<>();
        final LongList seenList = new LongList();
        int lastCx = Integer.MIN_VALUE, lastCz = Integer.MIN_VALUE;
        Chunk last;
        long lastKey;
        BitSet lastSeen;

        Ctx(int ex, int ey, int ez, int radius, int nodeCap) {
            this.ex = ex;
            this.ey = ey;
            this.ez = ez;
            this.radius = radius;
            this.nodeCap = nodeCap;
        }

        Chunk chunk(int cx, int cz) {
            if (cx != lastCx || cz != lastCz) {
                lastCx = cx;
                lastCz = cz;
                last = get(cx, cz);
            }
            return last;
        }

        boolean inRange(int x, int y, int z) {
            return Math.abs(x - ex) <= radius && Math.abs(z - ez) <= radius && Math.abs(y - ey) <= radius
                    && y >= minY && y < maxY();
        }

        /** Offen und unter der Oberflaeche (nicht zum Himmel offen). Unbekannte Chunks zaehlen als zu. */
        boolean interior(int x, int y, int z) {
            if (y < minY || y >= maxY()) return false;
            Chunk c = chunk(x >> 4, z >> 4);
            if (c == null) {
                r.incomplete = true;
                return false;
            }
            int ly = y - minY;
            if (!c.isOpen(x & 15, ly & 15, z & 15, ly >> 4)) return false;
            return y <= c.top[((z & 15) << 4) | (x & 15)];
        }

        /** Markiert als gesehen. true wenn neu. */
        boolean mark(int x, int y, int z) {
            long k = key(x >> 4, z >> 4);
            if (lastSeen == null || k != lastKey) {
                lastKey = k;
                lastSeen = seen.computeIfAbsent(k, kk -> new BitSet());
            }
            int bit = ((y - minY) << 8) | ((z & 15) << 4) | (x & 15);
            if (lastSeen.get(bit)) return false;
            lastSeen.set(bit);
            seenList.add(pack(x, y, z));
            r.nodes++;
            return true;
        }
    }

    private long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) (y - minY);
    }

    private static int unpackX(long p) {
        int v = (int) (p >>> 38);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private static int unpackZ(long p) {
        int v = (int) ((p >>> 12) & 0x3FFFFFF);
        return v >= (1 << 25) ? v - (1 << 26) : v;
    }

    private int unpackY(long p) {
        return (int) (p & 0xFFF) + minY;
    }

    private static final int[][] DIRS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Nur horizontale Richtungen als {dx, dz}. */
    private static final int[][] HDIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * Bestimmt die sichtbaren Bloecke fuer einen Spieler.
     * @param radius      maximale Entfernung (Bloecke) von der Augenposition je Achse
     * @param windowDepth wie tief man von draussen (Himmel) durch Oeffnungen in Raeume sehen darf
     * @param nodeCap     Obergrenze fuer durchsuchte Bloecke (Schutz vor riesigen Hoehlen)
     */
    Result compute(int ex, int ey, int ez, int radius, int windowDepth, int nodeCap) {
        Ctx c = new Ctx(ex, ey, ez, radius, nodeCap);

        // Phase 1: zusammenhaengender Raum um den Spieler (ohne Tiefenlimit)
        LongList frontier = new LongList();
        for (int dy = 0; dy >= -1; dy--) {
            if (c.interior(ex, ey + dy, ez) && c.mark(ex, ey + dy, ez)) frontier.add(pack(ex, ey + dy, ez));
        }
        expand(c, frontier, -1);

        // Phase 2: von aussen einsehbare Bereiche. Fuer jede Spalte mit niedrigerer Nachbarspalte (Hang, Klippe,
        // Grube, Hauswand) liegen die Bloecke zwischen den beiden Oberflaechen zur Luft frei und sind sichtbar.
        // Offene Zellen darunter sind Oeffnungen (Fenster, Hoehleneingaenge): von dort wird begrenzt tief gesucht.
        LongList seeds = new LongList();
        int cxMin = (ex - radius) >> 4, cxMax = (ex + radius) >> 4;
        int czMin = (ez - radius) >> 4, czMax = (ez + radius) >> 4;
        for (int cx = cxMin; cx <= cxMax; cx++) {
            for (int cz = czMin; cz <= czMax; cz++) {
                Chunk ch = get(cx, cz);
                if (ch == null) continue;
                for (int col = 0; col < 256; col++) {
                    int x = (cx << 4) | (col & 15);
                    int z = (cz << 4) | (col >> 4);
                    if (Math.abs(x - ex) > radius || Math.abs(z - ez) > radius) continue;
                    int t = ch.top[col];
                    if (t == Short.MIN_VALUE) continue;
                    for (int d = 0; d < 4; d++) {
                        int nx = x + HDIRS[d][0];
                        int nz = z + HDIRS[d][1];
                        if (get(nx >> 4, nz >> 4) == null) continue;
                        int nt = top(nx, nz);
                        if (nt >= t) continue;
                        int lo = Math.max(nt == Short.MIN_VALUE ? minY : nt + 1, Math.max(minY, ey - radius));
                        int hi = Math.min(t - 1, Math.min(maxY() - 1, ey + radius));
                        for (int y = lo; y <= hi; y++) {
                            show(c.r.visible, x, y, z);
                            if (windowDepth > 0 && c.interior(x, y, z) && open(nx, y, nz) == 1 && c.mark(x, y, z)) {
                                seeds.add(pack(x, y, z));
                            }
                        }
                    }
                }
            }
        }
        expand(c, seeds, windowDepth);

        // Waende: jeder besuchte Block plus seine sechs Nachbarn ist sichtbar
        Map<Long, BitSet> out = c.r.visible;
        for (int i = 0; i < c.seenList.n; i++) {
            long p = c.seenList.a[i];
            int x = unpackX(p), y = unpackY(p), z = unpackZ(p);
            show(out, x, y, z);
            for (int[] d : DIRS) show(out, x + d[0], y + d[1], z + d[2]);
        }
        return c.r;
    }

    private void show(Map<Long, BitSet> out, int x, int y, int z) {
        if (y < minY || y >= maxY()) return;
        out.computeIfAbsent(key(x >> 4, z >> 4), k -> new BitSet())
                .set(((y - minY) << 8) | ((z & 15) << 4) | (x & 15));
    }

    private void expand(Ctx c, LongList start, int depthLimit) {
        LongList cur = start;
        int depth = 0;
        while (cur.n > 0) {
            if (depthLimit >= 0 && depth >= depthLimit) return;
            LongList next = new LongList();
            for (int i = 0; i < cur.n; i++) {
                long p = cur.a[i];
                int x = unpackX(p), y = unpackY(p), z = unpackZ(p);
                for (int[] d : DIRS) {
                    int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                    if (!c.inRange(nx, ny, nz)) continue;
                    if (!c.interior(nx, ny, nz)) continue;
                    if (!c.mark(nx, ny, nz)) continue;
                    next.add(pack(nx, ny, nz));
                    if (c.r.nodes >= c.nodeCap) {
                        c.r.capped = true;
                        return;
                    }
                }
            }
            cur = next;
            depth++;
        }
    }
}
