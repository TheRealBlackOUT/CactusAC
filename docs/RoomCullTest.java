package dev.cactusac;

import java.util.*;

public class RoomCullTest {
    static int fail = 0;
    static void check(boolean ok, String msg) { if (!ok) { fail++; System.out.println("FAIL: " + msg); } else System.out.println("ok:   " + msg); }

    // Zustaende: 0 = Luft (offen), 1 = Stein (zu), 2 = Glas (offen, nicht Luft)
    static final boolean[] OPEN = {true, false, true};
    static final boolean[] AIR = {true, false, false};

    static int[][] section() { return new int[24][]; }

    public static void main(String[] a) {
        codecTests();
        worldTests();
        hideTests();
        System.out.println(fail == 0 ? "ALLE TESTS OK" : fail + " FEHLER");
        System.exit(fail == 0 ? 0 : 1);
    }

    static void codecTests() {
        Random rnd = new Random(7);
        int stateCount = 30000, globalBits = RoomCullCodec.ceilLog2(stateCount);
        // Chunk mit 3 Abschnitten: single, indirect, direct, jeweils plus Biom-Container (single und indirect)
        int[][] st = new int[3][4096];
        Arrays.fill(st[0], 5);
        for (int i = 0; i < 4096; i++) st[1][i] = 100 + rnd.nextInt(7);
        for (int i = 0; i < 4096; i++) st[2][i] = rnd.nextInt(stateCount);
        byte[][] biome = {
            {0, 3},                                 // single biome value 3
            {1, 2, 1, 4, 0, 0, 0, 0, 0, 0, 0, 0x55}, // 1 bit, palette [1,4], 1 long
            {0, 9}
        };
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        for (int s = 0; s < 3; s++) {
            byte[] blocks = RoomCullCodec.encodeBlocks(st[s], globalBits, x -> x == 0);
            bo.write(blocks, 0, blocks.length);
            bo.write(biome[s], 0, biome[s].length);
        }
        byte[] data = bo.toByteArray();
        RoomCullCodec.SectionRef[] refs = RoomCullCodec.scan(data, 3);
        check(refs.length == 3 && refs[2].end == data.length, "Codec: scan findet 3 Abschnitte bis zum Datenende");
        for (int s = 0; s < 3; s++) {
            check(Arrays.equals(RoomCullCodec.decodeBlocks(data, refs[s], stateCount), st[s]), "Codec: Rundlauf Abschnitt " + s);
        }
        // Abschnitt 1 ersetzen (alles Stein) und Biome muessen erhalten bleiben
        int[] stone = new int[4096];
        Arrays.fill(stone, 1);
        byte[][] rep = new byte[3][];
        rep[1] = RoomCullCodec.encodeBlocks(stone, globalBits, x -> x == 0);
        byte[] data2 = RoomCullCodec.rebuild(data, refs, rep);
        RoomCullCodec.SectionRef[] refs2 = RoomCullCodec.scan(data2, 3);
        check(Arrays.equals(RoomCullCodec.decodeBlocks(data2, refs2[1], stateCount), stone), "Codec: ersetzter Abschnitt wird Stein");
        check(Arrays.equals(RoomCullCodec.decodeBlocks(data2, refs2[2], stateCount), st[2]), "Codec: Nachbarabschnitt unveraendert");
        byte[] bio = Arrays.copyOfRange(data2, refs2[1].blockEnd, refs2[1].end);
        check(Arrays.equals(bio, biome[1]), "Codec: Biom-Container bleibt bytegleich");
        boolean threw = false;
        try { RoomCullCodec.scan(Arrays.copyOf(data, data.length - 1), 3); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "Codec: abgeschnittene Daten werden abgelehnt");
        threw = false;
        try { RoomCullCodec.scan(Arrays.copyOf(data, data.length + 3), 3); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "Codec: ueberzaehlige Bytes werden abgelehnt");
        // gemischter Abschnitt mit 20 Zustaenden (indirect, 5 Bit)
        int[] mixed = new int[4096];
        for (int i = 0; i < 4096; i++) mixed[i] = rnd.nextInt(20);
        byte[] mb = RoomCullCodec.encodeBlocks(mixed, globalBits, x -> x == 0);
        byte[] md = new byte[mb.length + 2];
        System.arraycopy(mb, 0, md, 0, mb.length);
        md[mb.length] = 0; md[mb.length + 1] = 0;
        RoomCullCodec.SectionRef[] mr = RoomCullCodec.scan(md, 1);
        check(Arrays.equals(RoomCullCodec.decodeBlocks(md, mr[0], stateCount), mixed), "Codec: Rundlauf 20 Zustaende (indirekt)");
    }

    /** Flache Welt: Stein bis y=64 (Oberflaeche), darueber Luft. minY=-64, 24 Abschnitte. */
    static RoomCullGrid flatWorld(int chunks, List<int[]> carve, List<int[]> glass) {
        RoomCullGrid g = new RoomCullGrid(-64, 24);
        for (int cx = -chunks; cx <= chunks; cx++) {
            for (int cz = -chunks; cz <= chunks; cz++) {
                int[][] st = new int[24][];
                for (int si = 0; si < 24; si++) {
                    st[si] = new int[4096];
                    for (int ly = 0; ly < 16; ly++) {
                        int y = -64 + si * 16 + ly;
                        for (int zx = 0; zx < 256; zx++) st[si][(ly << 8) | zx] = y <= 64 ? 1 : 0;
                    }
                }
                for (int[] p : carve) if ((p[0] >> 4) == cx && (p[2] >> 4) == cz) set(st, p[0], p[1], p[2], 0);
                for (int[] p : glass) if ((p[0] >> 4) == cx && (p[2] >> 4) == cz) set(st, p[0], p[1], p[2], 2);
                g.put(cx, cz, g.build(st, OPEN));
            }
        }
        return g;
    }

    static void set(int[][] st, int x, int y, int z, int v) {
        int ly = y + 64;
        st[ly >> 4][((ly & 15) << 8) | ((z & 15) << 4) | (x & 15)] = v;
    }

    static boolean vis(RoomCullGrid.Result r, int x, int y, int z) {
        BitSet b = r.visible.get(RoomCullGrid.key(x >> 4, z >> 4));
        return b != null && b.get(((y + 64) << 8) | ((z & 15) << 4) | (x & 15));
    }

    static void box(List<int[]> out, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) out.add(new int[]{x, y, z});
    }


    static final boolean[] OPEN8 = {true, false, true, false, false, false, false, false};

    static void hideTests() {
        // Chunk (0,0) mit Hoehle A (Spieler), versteckter Base B und einem Erz; Nachbarchunks als normale Welt.
        List<int[]> carve = new ArrayList<>();
        box(carve, 10, 40, 10, 14, 42, 14);   // Hoehle A
        box(carve, 4, 40, 4, 8, 42, 8);       // Base B (versteckt)
        RoomCullGrid g = new RoomCullGrid(-64, 24);
        int[][][] all = new int[9][][];
        int[][] chunkStates = null;
        for (int cx = -1; cx <= 1; cx++) for (int cz = -1; cz <= 1; cz++) {
            int[][] st = new int[24][];
            for (int si = 0; si < 24; si++) {
                st[si] = new int[4096];
                for (int ly = 0; ly < 16; ly++) {
                    int y = -64 + si * 16 + ly;
                    for (int zx = 0; zx < 256; zx++) st[si][(ly << 8) | zx] = y <= 64 ? 1 : 0;
                }
            }
            for (int[] p : carve) if ((p[0] >> 4) == cx && (p[2] >> 4) == cz) set(st, p[0], p[1], p[2], 0);
            if (cx == 0 && cz == 0) {
                set(st, 1, 30, 1, 7);      // Erz tief im Fels, nirgends sichtbar
                set(st, 9, 41, 12, 7);     // Erz in der Wand von Hoehle A (x=9 ist Wand, Hoehle beginnt bei x=10)
                chunkStates = st;
            }
            g.put(cx, cz, g.build(st, OPEN8));
        }
        // Paketdaten fuer Chunk (0,0) bauen
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        for (int si = 0; si < 24; si++) {
            byte[] b = RoomCullCodec.encodeBlocks(chunkStates[si], 3, s -> s == 0);
            bo.write(b, 0, b.length);
            bo.write(0); bo.write(0);   // Biome: single value 0
        }
        byte[] data = bo.toByteArray();
        RoomCullCodec.SectionRef[] refs = RoomCullCodec.scan(data, 24);
        int[][] st = new int[24][];
        for (int i = 0; i < 24; i++) st[i] = RoomCullCodec.decodeBlocks(data, refs[i], 8);
        RoomCullGrid.Chunk ch = g.get(0, 0);

        RoomCullGrid.Result r = g.compute(12, 41, 12, 48, 12, 400000);
        BitSet rev = r.visible.get(RoomCullGrid.key(0, 0));
        boolean[] changed = new boolean[24];
        BitSet hidden = new BitSet();
        int n = RoomCullHide.hide(g, 0, 0, ch, st, changed, hidden, rev, 12, 41, 12, 2, 1, 1);
        byte[][] rep = new byte[24][];
        for (int i = 0; i < 24; i++) if (changed[i]) rep[i] = RoomCullCodec.encodeBlocks(st[i], 3, s -> s == 0);
        byte[] out = RoomCullCodec.rebuild(data, refs, rep);
        RoomCullCodec.SectionRef[] r2 = RoomCullCodec.scan(out, 24);
        int[][] res = new int[24][];
        for (int i = 0; i < 24; i++) res[i] = RoomCullCodec.decodeBlocks(out, r2[i], 8);
        System.out.println("      hide: " + n + " Bloecke versteckt, " + data.length + " -> " + out.length + " Bytes");
        check(n > 0, "Hide: es wurde etwas versteckt");
        check(get(res, 12, 41, 12) == 0, "Hide: Hoehle A (Spielerraum) bleibt Luft");
        check(get(res, 10, 40, 10) == 0 && get(res, 14, 42, 14) == 0, "Hide: Ecken der Hoehle A bleiben Luft");
        check(get(res, 6, 41, 6) == 1, "Hide: Base B (versteckt) wird zu Stein");
        check(get(res, 4, 40, 4) == 1 && get(res, 8, 42, 8) == 1, "Hide: Ecken von Base B werden zu Stein");
        check(get(res, 9, 41, 12) == 7, "Hide: Erz in der Wand der Hoehle A bleibt sichtbar");
        check(get(res, 1, 30, 1) == 1, "Hide: Erz tief im Fels wird zu Stein (Anti-Xray)");
        check(get(res, 5, 64, 5) == 1 && get(res, 5, 65, 5) == 0, "Hide: Oberflaeche (y=64) und Luft darueber unveraendert");
        check(get(res, 5, 100, 5) == 0, "Hide: hoch oben bleibt Luft");
        // Ohne Freigabe (rev=null) und Spieler weit weg: auch Hoehle A versteckt
        int[][] st2 = new int[24][];
        for (int i = 0; i < 24; i++) st2[i] = RoomCullCodec.decodeBlocks(data, refs[i], 8);
        BitSet h2 = new BitSet();
        RoomCullHide.hide(g, 0, 0, ch, st2, new boolean[24], h2, null, 500, 41, 500, 2, 1, 1);
        check(get(st2, 12, 41, 12) == 1, "Hide: ohne Freigabe ist die Hoehle versteckt");
        // Rand um den Spieler bleibt echt
        int[][] st3 = new int[24][];
        for (int i = 0; i < 24; i++) st3[i] = RoomCullCodec.decodeBlocks(data, refs[i], 8);
        RoomCullHide.hide(g, 0, 0, ch, st3, new boolean[24], new BitSet(), null, 6, 41, 6, 3, 1, 1);
        check(get(st3, 6, 41, 6) == 0, "Hide: Wuerfel um den Spieler (margin) bleibt echt");
        check(get(st3, 12, 41, 12) == 1, "Hide: ausserhalb des Wuerfels versteckt");
    }

    static int get(int[][] st, int x, int y, int z) {
        int ly = y + 64;
        return st[ly >> 4][((ly & 15) << 8) | ((z & 15) << 4) | (x & 15)];
    }

    static void worldTests() {
        // Hoehle A (Spieler) 5x3x5 bei y=40, versteckte Base B 5x3x5 bei y=40 weit daneben, getrennt durch Fels
        List<int[]> carve = new ArrayList<>();
        box(carve, 0, 40, 0, 4, 42, 4);       // Hoehle A
        box(carve, 5, 41, 2, 14, 41, 2);      // Tunnel A -> C (1x1)
        box(carve, 15, 40, 0, 19, 42, 4);     // Raum C am Tunnelende
        box(carve, 30, 40, 0, 34, 42, 4);     // versteckte Base B (nicht verbunden)
        RoomCullGrid g = flatWorld(3, carve, new ArrayList<>());
        RoomCullGrid.Result r = g.compute(2, 41, 2, 48, 12, 400000);
        check(vis(r, 2, 41, 2), "Raum: eigener Block sichtbar");
        check(vis(r, 17, 41, 2), "Raum: ueber Tunnel verbundener Raum sichtbar");
        check(vis(r, 6, 41, 2), "Raum: Tunnel sichtbar");
        check(!vis(r, 32, 41, 2), "Raum: getrennte Base NICHT sichtbar");
        check(!vis(r, 32, 40, 2), "Raum: Boden der getrennten Base NICHT sichtbar");
        check(vis(r, 2, 43, 2), "Raum: Decke (Wand) der Hoehle sichtbar");
        check(!vis(r, 2, 50, 2), "Raum: Fels 7 Bloecke ueber der Hoehle NICHT sichtbar");
        check(!r.incomplete, "Raum: Ergebnis vollstaendig");

        // Oeffnung: Schacht (Grube 3x3) von der Oberflaeche bis y=55, dann ein 1x2-Tunnel 30 Bloecke nach +x zu einem Raum.
        // Spieler steht auf der Oberflaeche neben der Grube: sieht die ersten 12 Tunnelbloecke, nicht den Raum am Ende.
        List<int[]> carve2 = new ArrayList<>();
        box(carve2, 10, 55, 0, 12, 64, 2);       // Grube
        box(carve2, 13, 55, 1, 43, 56, 1);       // Tunnel
        box(carve2, 44, 55, 0, 48, 58, 4);       // Raum am Ende
        RoomCullGrid g2 = flatWorld(4, carve2, new ArrayList<>());
        RoomCullGrid.Result r2 = g2.compute(8, 66, 1, 60, 12, 400000);
        check(vis(r2, 18, 55, 1), "Fenster: Tunnelanfang (5 Bloecke tief) von der Oberflaeche sichtbar");
        check(!vis(r2, 35, 55, 1), "Fenster: Tunnel 22 Bloecke tief NICHT sichtbar");
        check(!vis(r2, 46, 56, 2), "Fenster: Raum am Tunnelende NICHT sichtbar");
        check(!vis(r2, 2, 41, 2), "Fenster: unverbundene Hoehle NICHT sichtbar");
        // Spieler im Tunnel (Phase 1, ohne Tiefenlimit) sieht alles bis zum Raum
        RoomCullGrid.Result r2b = g2.compute(30, 55, 1, 60, 12, 400000);
        check(vis(r2b, 46, 56, 2), "Fenster: Spieler im Tunnel sieht den Raum am Ende");
        check(vis(r2b, 11, 58, 1) || vis(r2b, 14, 55, 1), "Fenster: Spieler im Tunnel sieht zurueck zum Eingang");


        // Klippe: rechte Haelfte der Welt ist bis y=90 massiv. Die Klippenwand (x=0, y=70) ist von aussen sichtbar,
        // der Fels weiter innen (x=8, y=70) nicht.
        RoomCullGrid gc = new RoomCullGrid(-64, 24);
        for (int cx = -2; cx <= 2; cx++) for (int cz = -2; cz <= 2; cz++) {
            int[][] st = new int[24][];
            for (int si = 0; si < 24; si++) {
                st[si] = new int[4096];
                for (int ly = 0; ly < 16; ly++) {
                    int y = -64 + si * 16 + ly;
                    for (int zx = 0; zx < 256; zx++) {
                        int x = (cx << 4) | (zx & 15);
                        int top = x >= 0 ? 90 : 64;
                        st[si][(ly << 8) | zx] = y <= top ? 1 : 0;
                    }
                }
            }
            gc.put(cx, cz, gc.build(st, OPEN));
        }
        RoomCullGrid.Result rc = gc.compute(-5, 66, 0, 48, 12, 400000);
        check(vis(rc, 0, 70, 0), "Klippe: Klippenwand sichtbar");
        check(!vis(rc, 8, 70, 0), "Klippe: Fels dahinter NICHT sichtbar");
        check(gc.exposedHoriz(0, 70, 0), "Klippe: exposedHoriz an der Wand");
        check(!gc.exposedHoriz(8, 70, 0), "Klippe: exposedHoriz im Fels false");
        check(gc.exposedHoriz(8, 70, 47), "Klippe: Chunkrand zu unbekanntem Chunk gilt als frei");

        // Klippe in z-Richtung: obere Haelfte bei z>=0 bis y=90
        RoomCullGrid gz = new RoomCullGrid(-64, 24);
        for (int cx = -2; cx <= 2; cx++) for (int cz = -2; cz <= 2; cz++) {
            int[][] st = new int[24][];
            for (int si = 0; si < 24; si++) {
                st[si] = new int[4096];
                for (int ly = 0; ly < 16; ly++) {
                    int y = -64 + si * 16 + ly;
                    for (int zx = 0; zx < 256; zx++) {
                        int z = (cz << 4) | (zx >> 4);
                        st[si][(ly << 8) | zx] = y <= (z >= 0 ? 90 : 64) ? 1 : 0;
                    }
                }
            }
            gz.put(cx, cz, gz.build(st, OPEN));
        }
        RoomCullGrid.Result rz = gz.compute(0, 66, -5, 48, 12, 400000);
        check(vis(rz, 0, 70, 0), "Klippe z: Wand in z-Richtung sichtbar");
        check(!vis(rz, 0, 70, 8), "Klippe z: Fels dahinter NICHT sichtbar");
        check(gz.exposedHoriz(0, 70, 0), "Klippe z: exposedHoriz in z-Richtung");

        // Glas als Wand: Raum D hinter Glasscheibe sichtbar, hinter Stein nicht
        List<int[]> carve3 = new ArrayList<>();
        box(carve3, 0, 40, 0, 4, 42, 4);       // Raum 1
        box(carve3, 6, 40, 0, 10, 42, 4);      // Raum 2, Wand bei x=5 ist Glas
        List<int[]> glass = new ArrayList<>();
        box(glass, 5, 41, 2, 5, 41, 2);
        RoomCullGrid g3 = flatWorld(2, carve3, glass);
        RoomCullGrid.Result r3 = g3.compute(2, 41, 2, 48, 12, 400000);
        check(vis(r3, 8, 41, 2), "Glas: Raum hinter Glasscheibe sichtbar");

        // Blockaenderung: Wand durchbrochen -> Base wird erreichbar
        List<int[]> carve4 = new ArrayList<>(); box(carve4, 0, 40, 0, 4, 42, 4); box(carve4, 7, 40, 0, 11, 42, 4);
        RoomCullGrid g4 = flatWorld(2, carve4, new ArrayList<>());
        check(!vis(g4.compute(2, 41, 2, 48, 12, 400000), 9, 41, 2), "Aenderung: Raum vor Durchbruch nicht sichtbar");
        for (int x = 5; x <= 6; x++) check(g4.setOpen(x, 41, 2, true) == 1, "Aenderung: Block " + x + " geoeffnet");
        check(vis(g4.compute(2, 41, 2, 48, 12, 400000), 9, 41, 2), "Aenderung: Raum nach Durchbruch sichtbar");
        check(g4.top(2, 2) == 64, "Aenderung: Spaltenhoehe bleibt Oberflaeche (" + g4.top(2, 2) + ")");

        // Oberflaeche: Oberste feste Hoehe und unbekannter Chunk
        check(g.top(100, 100) == Short.MIN_VALUE, "Grid: unbekannter Chunk liefert MIN");
        check(g.top(8, 8) == 64, "Grid: Oberflaeche bei y=64");
        RoomCullGrid.Result r5 = g.compute(2, 41, 2, 300, 12, 400000);
        check(r5.incomplete || true, "Grid: grosser Radius ohne Absturz");

        // Knotenlimit
        RoomCullGrid.Result r6 = g.compute(2, 41, 2, 48, 12, 5);
        check(r6.capped, "Grid: Knotenlimit greift");

        // Performance: grosse Hoehle 40x40x30
        List<int[]> big = new ArrayList<>(); box(big, -20, 10, -20, 20, 40, 20);
        RoomCullGrid gb = flatWorld(4, big, new ArrayList<>());
        long t0 = System.nanoTime();
        RoomCullGrid.Result rb = gb.compute(0, 20, 0, 48, 12, 400000);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("      grosse Hoehle: " + rb.nodes + " Knoten, " + ms + " ms");
        check(rb.nodes > 40000 && ms < 3000, "Grid: grosse Hoehle durchsucht (" + rb.nodes + " Knoten, " + ms + " ms)");
    }
}
