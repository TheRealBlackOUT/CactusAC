package dev.cactusac;

import java.util.BitSet;

/** Versteckt in den Block-States eines Chunks alles, was der Spieler nicht sehen darf. Reines Java. */
final class RoomCullHide {

    private RoomCullHide() { }

    /** Je Spalte: Hoehe, ab der Bloecke zur Seite zur Luft frei liegen (kleinste Oberflaeche der Nachbarspalten). */
    static short[] columnExposure(RoomCullGrid g, int cx, int cz, RoomCullGrid.Chunk ch) {
        short[] out = new short[256];
        int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int col = 0; col < 256; col++) {
            int lx = col & 15, lz = col >> 4;
            short min = Short.MAX_VALUE;
            for (int[] dd : d) {
                int nlx = lx + dd[0], nlz = lz + dd[1];
                short t;
                if (nlx >= 0 && nlx < 16 && nlz >= 0 && nlz < 16) {
                    t = ch.top[(nlz << 4) | nlx];
                } else {
                    RoomCullGrid.Chunk nb = g.get(cx + (nlx < 0 ? -1 : nlx > 15 ? 1 : 0), cz + (nlz < 0 ? -1 : nlz > 15 ? 1 : 0));
                    t = nb == null ? Short.MIN_VALUE : nb.top[((nlz & 15) << 4) | (nlx & 15)];
                }
                if (t < min) min = t;
            }
            out[col] = min;
        }
        return out;
    }

    /**
     * Ersetzt versteckte Bloecke in st durch Stein (ab y=0) bzw. Deepslate (darunter).
     * Versteckt wird ein Block, wenn er unter der Oberflaeche seiner Spalte liegt, zur Seite nicht zur Luft frei
     * liegt, ausserhalb des Wuerfels (margin) um den Spieler liegt und nicht freigegeben (rev) ist.
     *
     * @param changed Abschnitte, deren States veraendert wurden (Ausgabe)
     * @param hidden  Bit (Abschnitt * 4096 + Index) jedes versteckten Blocks (Ausgabe)
     * @return Anzahl versteckter Bloecke
     */
    static int hide(RoomCullGrid g, int cx, int cz, RoomCullGrid.Chunk ch, int[][] st, boolean[] changed,
                    BitSet hidden, BitSet rev, int ex, int ey, int ez, int margin, int stone, int deepslate) {
        short[] exposure = columnExposure(g, cx, cz, ch);
        int maxTop = Short.MIN_VALUE;
        for (short t : ch.top) if (t > maxTop) maxTop = t;
        int count = 0;
        for (int si = 0; si < st.length; si++) {
            int[] s = st[si];
            for (int ly = 0; ly < 16; ly++) {
                int y = g.minY + si * 16 + ly;
                if (y >= maxTop) break;
                boolean nearY = Math.abs(y - ey) <= margin;
                int repl = y >= 0 ? stone : deepslate;
                for (int col = 0; col < 256; col++) {
                    int top = ch.top[col];
                    if (top == Short.MIN_VALUE || y >= top) continue;
                    if (y > exposure[col]) continue;
                    if (nearY) {
                        int x = (cx << 4) | (col & 15), z = (cz << 4) | (col >> 4);
                        if (Math.abs(x - ex) <= margin && Math.abs(z - ez) <= margin) continue;
                    }
                    int idx = (ly << 8) | col;
                    int bit = si * 4096 + idx;
                    if (rev != null && rev.get(bit)) continue;
                    if (s[idx] != repl) {
                        s[idx] = repl;
                        changed[si] = true;
                    }
                    hidden.set(bit);
                    count++;
                }
            }
        }
        return count;
    }
}
