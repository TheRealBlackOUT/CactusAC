package dev.cactusac;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import org.bukkit.entity.Player;

/**
 * Meldet einem Client ein Op-Level (Entity-Status 24..28 = Level 0..4), ohne dass der Spieler Op ist.
 * Damit schaltet der Vanilla-Client F3+N und F3+F4 frei. Server-seitig ändert sich nichts.
 * Nutzt das PacketEvents der Grim-Engine.
 */
final class OpLevelSender {

    boolean send(Player p, int level) {
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(p,
                    new WrapperPlayServerEntityStatus(p.getEntityId(), 24 + Math.max(0, Math.min(4, level))));
            return true;
        } catch (Exception ex) {
            return false;
        }
    }
}
