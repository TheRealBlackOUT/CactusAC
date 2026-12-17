package dev.cactusac;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

/** Hilfsmethoden für Erze und die Frage, ob ein Erz sichtbar (freigelegt) ist. */
final class OreUtil {

    private static final BlockFace[] FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN
    };

    private OreUtil() { }

    /** Alle Blöcke mit "_ore" im Namen (alle Overworld- und Nether-Erze) plus Ancient Debris. */
    static boolean isOre(Material m) {
        return m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    /** Luft (inkl. Höhlenluft), Wasser und Glas gelten als "sichtbar". */
    static boolean isExposedMaterial(Material m) {
        return m.isAir() || m == Material.WATER || m.name().contains("GLASS");
    }

    /** true, wenn mindestens eine der sechs Seiten an Luft, Glas oder Wasser grenzt. */
    static boolean isExposed(Block b) {
        for (BlockFace f : FACES) {
            if (isExposedMaterial(b.getRelative(f).getType())) return true;
        }
        return false;
    }

    static BlockFace[] faces() {
        return FACES;
    }
}
