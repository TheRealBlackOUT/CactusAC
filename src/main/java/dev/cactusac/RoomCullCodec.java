package dev.cactusac;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.function.IntPredicate;

/**
 * Liest und schreibt die Block-Abschnitte im Chunk-Paket (Minecraft 1.21.5 bis 1.21.x, ohne Fluid-Zähler und
 * ohne Längenfeld vor dem Long-Array). Reines Java, ohne Bukkit und Netty, damit es testbar bleibt.
 *
 * Aufbau je Abschnitt: short blockCount | Block-Container | Biom-Container. Ein Container besteht aus
 * byte bits, Palette (je nach bits) und dem Long-Array. Der Biom-Container wird nie verändert, sondern
 * als Rohbytes weitergereicht.
 *
 * Idee und Aufbau nach dem Chunk-Codec von Orebfuscator (Imprex, GPL-3.0), neu geschrieben ohne Netty.
 */
final class RoomCullCodec {

    private RoomCullCodec() { }

    /** Byte-Offsets eines Abschnitts im Paket: start (blockCount), blockEnd (Ende Block-Container), end (Ende Abschnitt). */
    static final class SectionRef {
        int start;
        int blockEnd;
        int end;
    }

    /** Zerlegt die Daten in Abschnitte. Wirft IllegalArgumentException, wenn der Aufbau nicht passt. */
    static SectionRef[] scan(byte[] data, int sectionCount) {
        SectionRef[] refs = new SectionRef[sectionCount];
        int[] pos = {0};
        for (int i = 0; i < sectionCount; i++) {
            SectionRef r = new SectionRef();
            r.start = pos[0];
            need(data, pos[0], 2);
            pos[0] += 2; // blockCount
            skipContainer(data, pos, true);
            r.blockEnd = pos[0];
            skipContainer(data, pos, false);
            r.end = pos[0];
            refs[i] = r;
        }
        if (pos[0] != data.length) {
            throw new IllegalArgumentException("Chunk-Daten: " + (data.length - pos[0]) + " Bytes uebrig");
        }
        return refs;
    }

    private static void skipContainer(byte[] d, int[] pos, boolean blocks) {
        need(d, pos[0], 1);
        int bits = d[pos[0]++] & 0xFF;
        if (bits == 0) {
            readVarInt(d, pos);
            return;
        }
        int longs;
        if (blocks) {
            if (bits <= 8) {
                int n = readVarInt(d, pos);
                if (n < 0 || n > 4096) throw new IllegalArgumentException("Palette zu gross: " + n);
                for (int i = 0; i < n; i++) readVarInt(d, pos);
                longs = longCount(effectiveBits(bits), 4096);
            } else {
                longs = longCount(bits, 4096);
            }
        } else {
            if (bits <= 3) {
                int n = readVarInt(d, pos);
                if (n < 0 || n > 64) throw new IllegalArgumentException("Biom-Palette zu gross: " + n);
                for (int i = 0; i < n; i++) readVarInt(d, pos);
            }
            longs = longCount(bits, 64);
        }
        need(d, pos[0], longs * 8);
        pos[0] += longs * 8;
    }

    private static int effectiveBits(int bits) {
        return bits == 1 ? 1 : Math.max(4, bits);
    }

    private static int longCount(int bits, int entries) {
        int perLong = 64 / bits;
        return (entries + perLong - 1) / perLong;
    }

    /** Liest die 4096 Block-State-IDs eines Abschnitts (Reihenfolge y, z, x). */
    static int[] decodeBlocks(byte[] d, SectionRef s, int stateCount) {
        int[] pos = {s.start + 2};
        int bits = d[pos[0]++] & 0xFF;
        int[] out = new int[4096];
        if (bits == 0) {
            int v = readVarInt(d, pos);
            checkState(v, stateCount);
            Arrays.fill(out, v);
            return out;
        }
        int[] palette = null;
        int eff;
        if (bits <= 8) {
            int n = readVarInt(d, pos);
            palette = new int[n];
            for (int i = 0; i < n; i++) {
                palette[i] = readVarInt(d, pos);
                checkState(palette[i], stateCount);
            }
            eff = effectiveBits(bits);
        } else {
            eff = bits;
        }
        int perLong = 64 / eff;
        long mask = (1L << eff) - 1L;
        int longs = longCount(eff, 4096);
        long[] data = new long[longs];
        for (int i = 0; i < longs; i++) data[i] = readLong(d, pos);
        for (int i = 0; i < 4096; i++) {
            int v = (int) ((data[i / perLong] >>> ((i % perLong) * eff)) & mask);
            if (palette != null) {
                if (v >= palette.length) throw new IllegalArgumentException("Palettenindex " + v);
                v = palette[v];
            } else {
                checkState(v, stateCount);
            }
            out[i] = v;
        }
        return out;
    }

    private static void checkState(int v, int stateCount) {
        if (v < 0 || v >= stateCount) throw new IllegalArgumentException("Block-State " + v + " unbekannt");
    }

    /** Schreibt blockCount und den Block-Container neu. */
    static byte[] encodeBlocks(int[] states, int globalBits, IntPredicate isAir) {
        int blockCount = 0;
        for (int s : states) if (!isAir.test(s)) blockCount++;
        int[] sorted = states.clone();
        Arrays.sort(sorted);
        int n = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (i == 0 || sorted[i] != sorted[i - 1]) sorted[n++] = sorted[i];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(512);
        out.write(blockCount >> 8);
        out.write(blockCount);
        if (n == 1) {
            out.write(0);
            writeVarInt(out, sorted[0]);
            return out.toByteArray();
        }
        int bits = Math.max(4, ceilLog2(n));
        boolean direct = bits > 8;
        if (direct) bits = globalBits;
        out.write(bits);
        if (!direct) {
            writeVarInt(out, n);
            for (int i = 0; i < n; i++) writeVarInt(out, sorted[i]);
        }
        int perLong = 64 / bits;
        long[] data = new long[longCount(bits, 4096)];
        for (int i = 0; i < 4096; i++) {
            int v = direct ? states[i] : Arrays.binarySearch(sorted, 0, n, states[i]);
            data[i / perLong] |= ((long) v) << ((i % perLong) * bits);
        }
        for (long l : data) {
            for (int sh = 56; sh >= 0; sh -= 8) out.write((int) (l >>> sh));
        }
        return out.toByteArray();
    }

    /** Setzt die Daten neu zusammen. replacement[i] ersetzt den Block-Teil (blockCount + Container) von Abschnitt i. */
    static byte[] rebuild(byte[] data, SectionRef[] refs, byte[][] replacement) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        for (int i = 0; i < refs.length; i++) {
            SectionRef r = refs[i];
            if (replacement[i] == null) {
                out.write(data, r.start, r.end - r.start);
            } else {
                out.write(replacement[i], 0, replacement[i].length);
                out.write(data, r.blockEnd, r.end - r.blockEnd);
            }
        }
        return out.toByteArray();
    }

    static int ceilLog2(int v) {
        return v <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(v - 1);
    }

    private static void need(byte[] d, int pos, int n) {
        if (pos < 0 || n < 0 || pos + n > d.length) throw new IllegalArgumentException("Daten zu kurz");
    }

    private static int readVarInt(byte[] d, int[] pos) {
        int out = 0;
        int bytes = 0;
        int in;
        do {
            need(d, pos[0], 1);
            in = d[pos[0]++];
            out |= (in & 0x7F) << (bytes++ * 7);
            if (bytes > 5) throw new IllegalArgumentException("VarInt zu lang");
        } while ((in & 0x80) != 0);
        return out;
    }

    private static long readLong(byte[] d, int[] pos) {
        need(d, pos[0], 8);
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (d[pos[0]++] & 0xFFL);
        return v;
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        while ((value & -0x80) != 0) {
            out.write(value & 0x7F | 0x80);
            value >>>= 7;
        }
        out.write(value);
    }
}
