package dev.cactusac;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Chat-Spam-Erkennung, portiert aus AvAAntiCheat (checks/ChatCheck.java, Apache-2.0-Lizenz des
 * Originalprojekts: https://github.com/nsharp-collab/AvAAntiCheat). Zwei Muster aus dem Original
 * übernommen: zu schnelles Nachrichten-Tempo (Rate Limit) und mehrfache exakte Wiederholung
 * derselben Nachricht in kurzer Zeit. Die Nachricht wird abgebrochen (wie im Original), es gibt
 * aber keinen automatischen Kick; ab der konfigurierten VL kommt nur ein Alert an Staff.
 * Nicht übernommen: das Auto-Update- und "/secretdisable"-Verhalten aus dem Original.
 */
final class ChatSpamCheck implements Listener {

    private static final class Data {
        long lastChatTime;
        String lastMessage = "";
        int violations;
    }

    private final CactusAC plugin;
    private final Map<UUID, Data> data = new HashMap<>();

    ChatSpamCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    private Data data(Player p) {
        return data.computeIfAbsent(p.getUniqueId(), k -> new Data());
    }

    @EventHandler(ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("chatspam.enabled", true)) return;
        Player p = e.getPlayer();
        if (plugin.isBypassed(p)) return;

        Data d = data(p);
        String message = e.getMessage().trim();
        long now = System.currentTimeMillis();
        long elapsed = now - d.lastChatTime;

        long minDelayMs = cfg.getLong("chatspam.min-delay-ms", 1500L);
        long repeatWindowMs = cfg.getLong("chatspam.repeat-window-ms", 5000L);
        int limit = cfg.getInt("chatspam.violation-limit", 6);

        boolean violated = false;
        if (elapsed < minDelayMs) {
            d.violations++;
            violated = true;
        } else if (message.equalsIgnoreCase(d.lastMessage) && elapsed < repeatWindowMs) {
            d.violations++;
            violated = true;
        }

        if (violated) {
            e.setCancelled(true);
            long remainMs = Math.max(0, minDelayMs - elapsed);
            p.sendMessage("§cBitte warte noch " + String.format(java.util.Locale.ROOT, "%.1f", remainMs / 1000.0)
                    + "s, bevor du wieder schreibst.");
            if (d.violations >= limit) {
                d.violations = 0;
                plugin.alert(p, "Chat-Spam: wiederholtes Rate-Limit/Wiederholungs-Muster");
            }
        } else {
            d.violations = Math.max(0, d.violations - 1); // langsamer Abbau bei normalem Chatten
        }

        d.lastChatTime = now;
        d.lastMessage = message;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        data.remove(e.getPlayer().getUniqueId());
    }
}
