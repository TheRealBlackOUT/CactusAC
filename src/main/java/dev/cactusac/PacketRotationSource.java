package dev.cactusac;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.bukkit.entity.Player;

/** Liefert MXAimConstantCheck paketgenaue Rotation über das PacketEvents der Grim-Engine. */
final class PacketRotationSource extends PacketListenerAbstract {

    private final MXAimConstantCheck target;

    PacketRotationSource(MXAimConstantCheck target) {
        super(PacketListenerPriority.MONITOR);
        this.target = target;
        PacketEvents.getAPI().getEventManager().registerListener(this);
        target.setPacketSourceActive(true);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) return;
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_ROTATION
                && event.getPacketType() != PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) return;
        if (!(event.getPlayer() instanceof Player p)) return;
        WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
        target.process(p, flying.getLocation().getYaw(), flying.getLocation().getPitch());
    }
}
