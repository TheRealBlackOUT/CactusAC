package dev.cactusac;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientSteerVehicle;
import org.bukkit.entity.Player;

/**
 * Delivers the client's vehicle steering input to NoSaddleCheck and EntityFlyCheck on the main thread.
 *
 * Replaces the old ProtocolLib hooks. Since 1.21.2 the client no longer sends two steering floats but a "player input"
 * packet with key flags, so reading floats from it threw an exception that the old hook swallowed: on current clients
 * it never delivered anything. PacketEvents (the one inside the Grim engine) knows both packet shapes, which is what
 * Grim itself relies on. Without a running engine the legacy float packet is still read through ProtocolLib.
 */
final class SteerInputHook {
    private final CactusAC plugin;
    private final NoSaddleCheck noSaddle;
    private final EntityFlyCheck entityFly;
    private PacketListenerAbstract listener;

    SteerInputHook(CactusAC plugin, NoSaddleCheck noSaddle, EntityFlyCheck entityFly) {
        this.plugin = plugin;
        this.noSaddle = noSaddle;
        this.entityFly = entityFly;
    }

    void register() {
        try {
            if (SignProbe.available()) {
                registerPacketEvents();
                plugin.getLogger().info("Steuer-Eingaben für NoSaddle und EntityFly: PacketEvents.");
                return;
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("SteerInputHook über PacketEvents nicht möglich (" + t + ").");
        }
        plugin.getLogger().warning("Ohne Engine keine Steuer-Eingaben für NoSaddle und EntityFly.");
    }

    void unregister() {
        if (listener == null) return;
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(listener);
        } catch (Throwable ignored) {
            // beim Abschalten egal
        }
        listener = null;
    }

    private void registerPacketEvents() {
        listener = new PacketListenerAbstract(PacketListenerPriority.MONITOR) {
            @Override
            public void onPacketReceive(PacketReceiveEvent event) {
                final float sideways;
                final float forward;
                if (event.getPacketType() == PacketType.Play.Client.STEER_VEHICLE) {
                    WrapperPlayClientSteerVehicle steer = new WrapperPlayClientSteerVehicle(event);
                    sideways = steer.getSideways();
                    forward = steer.getForward();
                } else if (event.getPacketType() == PacketType.Play.Client.PLAYER_INPUT) {
                    WrapperPlayClientPlayerInput input = new WrapperPlayClientPlayerInput(event);
                    forward = (input.isForward() ? 1.0F : 0.0F) - (input.isBackward() ? 1.0F : 0.0F);
                    sideways = (input.isLeft() ? 1.0F : 0.0F) - (input.isRight() ? 1.0F : 0.0F);
                } else {
                    return;
                }
                Object user = event.getPlayer();
                if (!(user instanceof Player player)) return;
                deliver(player, sideways, forward);
            }
        };
        PacketEvents.getAPI().getEventManager().registerListener(listener);
    }


    /** Runs on the packet thread: only copies primitives, everything Bukkit happens on the main thread. */
    void deliver(Player player, float sideways, float forward) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            noSaddle.handleSteering(player, sideways, forward);
            entityFly.handleControl(player, sideways, forward);
        });
    }
}
