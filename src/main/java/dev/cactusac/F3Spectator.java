package dev.cactusac;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;

/**
 * F3+N (Vanilla-Client): schickt "/gamemode spectator" bzw. zurück "/gamemode <vorheriger Modus>".
 * Spieler mit cactusac.godmode brauchen dafür kein Op und kein minecraft.command.gamemode: der Befehl
 * wird hier abgefangen und auf den Godmode umgeleitet (Geist: Creative <-> Spectator wie
 * /ac godmode noclip, Spectator-Godmode: ein/aus). Alle anderen /gamemode-Aufrufe bleiben unberührt.
 *
 * Der Client schickt den Befehl nur, wenn ihm der Server Op-Level 2 gemeldet hat; das übernimmt
 * OpLevelSender (braucht ProtocolLib). Ohne ProtocolLib bleibt F3+N für Nicht-Ops im Client gesperrt.
 */
final class F3Spectator implements Listener {

    private final CactusAC plugin;

    F3Spectator(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!p.hasPermission("cactusac.godmode")) return;

        String[] parts = e.getMessage().trim().split("\\s+");
        if (parts.length != 2) return;
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        if (cmd.startsWith("minecraft:")) cmd = cmd.substring("minecraft:".length());
        if (!cmd.equals("gamemode")) return;

        String mode = parts[1].toLowerCase(Locale.ROOT);
        if (!mode.equals("spectator") && !mode.equals("creative")) return;

        GodMode gm = plugin.godMode();
        if (gm == null) return;
        if (gm.isActive(p)) {
            e.setCancelled(true);
            if (gm.isGhost(p)) gm.toggleNoclip(p);   // Geist: Creative <-> Spectator
            else gm.toggle(p, true);                 // Spectator-Godmode: beenden
        } else if (mode.equals("spectator")) {
            e.setCancelled(true);
            gm.toggle(p, true);                      // Spectator-Godmode starten
        }
        // "/gamemode creative" außerhalb des Godmodes: nicht anfassen
    }
}
