package dev.cactusac;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Inventar-Dupe-Alarm, portiert aus AvAAntiCheat (checks/DupeCheck.java, Apache-2.0-Lizenz des
 * Originalprojekts: https://github.com/nsharp-collab/AvAAntiCheat).
 *
 * Prinzip: Wird ein Inventar geschlossen, während noch ein Item am Mauszeiger "klebt", ist das
 * ein bekanntes Muster einiger Dupe-Exploits (das Item verschwindet aus der Übertragung, bleibt
 * aber clientseitig am Cursor). Reiner Alert, kein automatischer Kick oder Item-Entzug, weil
 * dieses Muster auch durch Lag oder Client-Eigenheiten entstehen kann und ich das ohne Testserver
 * nicht als sicher genug für automatische Strafen einschätzen kann. Shulker-Boxen werden wie im
 * Original ausgenommen, weil deren Cursor-Verhalten beim Schließen abweicht.
 */
final class InventoryDupeCheck implements Listener {

    private final CactusAC plugin;
    private final Map<UUID, Long> lastSuspicion = new HashMap<>();
    private final Map<UUID, Integer> violations = new HashMap<>();

    InventoryDupeCheck(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("dupecheck.enabled", true)) return;
        if (!(e.getPlayer() instanceof Player p)) return;
        if (plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return;

        ItemStack cursor = e.getView().getCursor();
        if (cursor == null || cursor.getType() == Material.AIR) return;
        if (cursor.getType().name().contains("SHULKER_BOX")) return;

        long now = System.currentTimeMillis();
        long repeatWindowMs = cfg.getLong("dupecheck.repeat-window-ms", 20_000L);
        boolean repeat = now - lastSuspicion.getOrDefault(p.getUniqueId(), Long.MIN_VALUE) <= repeatWindowMs;
        lastSuspicion.put(p.getUniqueId(), now);

        int v = violations.merge(p.getUniqueId(), 1, Integer::sum);
        if (!repeat) {
            p.sendMessage("§eInventar mit Item am Mauszeiger geschlossen — bitte sauber schließen.");
            return; // erstes Mal: nur Hinweis an den Spieler, noch kein Alert
        }

        plugin.alert(p, "Inventory-Dupe-Verdacht: Inventar wiederholt mit Item am Cursor geschlossen ("
                + cursor.getType().name().toLowerCase(java.util.Locale.ROOT) + " x" + cursor.getAmount()
                + ", " + v + ". Mal)");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastSuspicion.remove(e.getPlayer().getUniqueId());
        violations.remove(e.getPlayer().getUniqueId());
    }
}
