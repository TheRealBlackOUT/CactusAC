package dev.cactusac;

import java.lang.reflect.Method;

/**
 * Block-State-Tabelle des Servers (per Reflection auf Mojang-Namen, wie sie Paper ab 1.20.5 zur Laufzeit nutzt):
 * welche Zustaende "offen" (nicht vollstaendig undurchsichtig) sind, welche Luft sind, und die IDs der
 * Ersatzbloecke. Schlaegt etwas fehl, wird das Raum-Culling nicht aktiviert.
 */
final class RoomCullRegistry {

    final int stateCount;
    final int globalBits;
    final boolean[] open;
    final boolean[] air;
    final int stone;
    final int deepslate;
    private final Method getId;

    private RoomCullRegistry(int stateCount, boolean[] open, boolean[] air, int stone, int deepslate, Method getId) {
        this.stateCount = stateCount;
        this.globalBits = RoomCullCodec.ceilLog2(stateCount);
        this.open = open;
        this.air = air;
        this.stone = stone;
        this.deepslate = deepslate;
        this.getId = getId;
    }

    static RoomCullRegistry load() throws ReflectiveOperationException {
        Class<?> blockCls = Class.forName("net.minecraft.world.level.block.Block");
        Class<?> stateCls = Class.forName("net.minecraft.world.level.block.state.BlockState");
        Class<?> blocksCls = Class.forName("net.minecraft.world.level.block.Blocks");
        Object registry = blockCls.getField("BLOCK_STATE_REGISTRY").get(null);
        Method getId = blockCls.getMethod("getId", stateCls);
        Method isSolidRender = stateCls.getMethod("isSolidRender");
        Method isAir = stateCls.getMethod("isAir");
        Method size = registry.getClass().getMethod("size");
        int count = ((Number) size.invoke(registry)).intValue();
        boolean[] open = new boolean[count];
        boolean[] air = new boolean[count];
        int seen = 0;
        for (Object state : (Iterable<?>) registry) {
            int id = ((Number) getId.invoke(null, state)).intValue();
            if (id < 0 || id >= count) throw new IllegalStateException("Block-State-ID " + id + " ausserhalb 0.." + count);
            open[id] = !((Boolean) isSolidRender.invoke(state));
            air[id] = (Boolean) isAir.invoke(state);
            seen++;
        }
        if (seen != count) throw new IllegalStateException("Block-State-Registry: " + seen + " von " + count + " gelesen");
        Method defaultState = blockCls.getMethod("defaultBlockState");
        int stone = ((Number) getId.invoke(null, defaultState.invoke(blocksCls.getField("STONE").get(null)))).intValue();
        int deepslate = ((Number) getId.invoke(null, defaultState.invoke(blocksCls.getField("DEEPSLATE").get(null)))).intValue();
        if (open[stone] || open[deepslate]) throw new IllegalStateException("Stein ist nicht undurchsichtig?");
        return new RoomCullRegistry(count, open, air, stone, deepslate, getId);
    }

    /** Block-State-ID zu einem NMS-BlockState (z. B. aus WrappedBlockData#getHandle). */
    int idOf(Object blockState) throws ReflectiveOperationException {
        return ((Number) getId.invoke(null, blockState)).intValue();
    }
}
