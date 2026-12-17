package dev.cactusac;

import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.reflect.accessors.Accessors;
import com.comphenix.protocol.reflect.accessors.FieldAccessor;
import com.comphenix.protocol.utility.MinecraftReflection;

import java.util.ArrayList;
import java.util.List;

/**
 * Zugriff auf die Daten und Block-Entities eines Chunk-Pakets (ClientboundLevelChunkPacketData) per ProtocolLib.
 * Vorgehen nach Orebfuscator (Imprex, GPL-3.0).
 */
final class RoomCullPacket {

    private static final Class<?> DATA_CLASS = MinecraftReflection.getMinecraftClass(
            "network.protocol.game.ClientboundLevelChunkPacketData");
    private static final FieldAccessor BUFFER = Accessors.getFieldAccessor(DATA_CLASS, byte[].class, true);
    private static final FieldAccessor BLOCK_ENTITIES = Accessors.getFieldAccessor(DATA_CLASS, List.class, true);
    private static final Class<?> INFO_CLASS = MinecraftReflection.getMinecraftClass(
            "network.protocol.game.ClientboundLevelChunkPacketData$BlockEntityInfo",
            "network.protocol.game.ClientboundLevelChunkPacketData$a");
    private static final FieldAccessor[] INT_FIELDS = Accessors.getFieldAccessorArray(INFO_CLASS, int.class, true);
    private static final FieldAccessor PACKED_XZ = INT_FIELDS.length == 2
            ? INT_FIELDS[0] : Accessors.getFieldAccessor(INFO_CLASS, byte.class, true);
    private static final FieldAccessor Y = INT_FIELDS.length == 2
            ? INT_FIELDS[1] : Accessors.getFieldAccessor(INFO_CLASS, short.class, true);

    /** Erzwingt das Laden der Reflection-Zugriffe (Fehler werden hier sichtbar statt mitten im Betrieb). */
    static void probe() {
        if (DATA_CLASS == null || BUFFER == null || BLOCK_ENTITIES == null || PACKED_XZ == null || Y == null) {
            throw new IllegalStateException("Chunk-Paket-Felder nicht gefunden");
        }
    }

    private final Object handle;

    RoomCullPacket(PacketContainer packet) {
        this.handle = packet.getSpecificModifier(DATA_CLASS).read(0);
    }

    byte[] buffer() {
        return (byte[]) BUFFER.get(handle);
    }

    void setBuffer(byte[] data) {
        BUFFER.set(handle, data);
    }

    /** Entfernt Block-Entities (Kisten, Schilder ...), deren Position (relX, absY, relZ) das Praedikat trifft. */
    void removeBlockEntities(java.util.function.Predicate<int[]> hidden) {
        List<?> all = (List<?>) BLOCK_ENTITIES.get(handle);
        List<Object> kept = new ArrayList<>(all.size());
        for (Object info : all) {
            int packed = ((Number) PACKED_XZ.get(info)).intValue();
            int y = ((Number) Y.get(info)).intValue();
            if (!hidden.test(new int[]{(packed >> 4) & 15, y, packed & 15})) kept.add(info);
        }
        if (kept.size() != all.size()) BLOCK_ENTITIES.set(handle, kept);
    }
}
