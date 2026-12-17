package dev.cactusac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Erkennt installierte Client-Mods, die rein clientseitig laufen (z. B. Freecam) und deshalb im
 * Netzwerkverkehr nicht auftauchen.
 *
 * Prinzip: Dem Client wird kurz ein Schild-Editor geöffnet, dessen Zeilen übersetzbare Texte mit
 * einem Translation-Key der gesuchten Mod enthalten. Der Client löst den Key selbst auf und schickt
 * den aufgelösten Text beim Schließen zurück. Ist die Mod nicht installiert, kommt der Fallback-Text
 * zurück. Ein Schild hat zwei Seiten mit je vier Zeilen (Paper: Player#openSign(Sign, Side),
 * SignChangeEvent#getSide()), die Probe läuft deshalb zweistufig: erst Vorderseite, nach deren
 * Ergebnis die Rückseite mit den restlichen Keys — macht bis zu 8 Mods pro Durchlauf statt 4.
 *
 * Erkannt wird nur, ob die Mod installiert ist, nicht, welches Modul aktiv ist.
 * Experimentell: erst mit /cactusac probe <spieler> testen.
 */
final class ModProbe implements Listener {

    private static final String FALLBACK = "gx-none";
    private static final int MAX_KEYS = 8; // zwei Schildseiten je 4 Zeilen

    private record Pending(Block block, BlockData original, List<String> allNames, List<String> allKeys,
                            Side side, List<String> foundSoFar, CommandSender reportTo) { }

    private final CactusAC plugin;
    private final Map<UUID, Pending> pending = new HashMap<>();

    ModProbe(CactusAC plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!plugin.getConfig().getBoolean("probe.enabled", true)) return;
        Player p = e.getPlayer();
        long delay = plugin.getConfig().getLong("probe.delay-ticks", 40L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !plugin.isBypassed(p)) start(p, null);
        }, delay);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Pending pr = pending.remove(e.getPlayer().getUniqueId());
        if (pr != null) restore(pr);
    }

    /** notify != null: nur Ergebnis an den Absender melden, kein Kick (für Tests). */
    void start(Player p, CommandSender notify) {
        if (pending.containsKey(p.getUniqueId())) return;
        if (plugin.isBedrock(p)) {
            if (notify != null) plugin.reply(notify, "Bedrock-Spieler (Geyser): keine Java-Mods, Probe übersprungen.");
            return;
        }

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("probe.keys");
        List<String> names = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        if (sec != null) {
            for (String name : sec.getKeys(false)) {
                String key = sec.getString(name);
                if (key == null || key.isBlank()) continue;
                names.add(name);
                keys.add(key);
                if (names.size() == MAX_KEYS) break; // zwei Schildseiten, je 4 Zeilen
            }
        }
        if (names.isEmpty()) {
            if (notify != null) plugin.reply(notify, "Keine Keys unter probe.keys konfiguriert.");
            return;
        }

        Block block = findFreeBlock(p);
        if (block == null) {
            if (notify != null) plugin.reply(notify, "Kein freier Platz über dem Spieler.");
            return;
        }
        BlockData original = block.getBlockData();
        block.setType(Material.OAK_SIGN, false);
        if (!(block.getState() instanceof Sign sign)) {
            block.setBlockData(original, false);
            return;
        }
        sign.update(true, false);

        openStage(p, block, original, names, keys, Side.FRONT, new ArrayList<>(), notify);
    }

    /** Schreibt die Zeilen der angegebenen Seite und öffnet sie für den Spieler. */
    private void openStage(Player p, Block block, BlockData original, List<String> allNames, List<String> allKeys,
                            Side side, List<String> foundSoFar, CommandSender notify) {
        if (!(block.getState() instanceof Sign sign)) {
            block.setBlockData(original, false);
            return;
        }
        int offset = side == Side.FRONT ? 0 : 4;
        SignSide signSide = sign.getSide(side);
        for (int i = 0; i < 4 && offset + i < allKeys.size(); i++) {
            signSide.line(i, Component.translatable(allKeys.get(offset + i), FALLBACK));
        }
        sign.update(true, false);

        Pending pr = new Pending(block, original, allNames, allKeys, side, foundSoFar, notify);
        pending.put(p.getUniqueId(), pr);
        p.openSign(sign, side);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && pending.get(p.getUniqueId()) == pr) p.closeInventory();
        }, 4L);

        // Sicherheitsnetz: keine Antwort -> Probe an dieser Stelle abbrechen und Block wiederherstellen
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pending.remove(p.getUniqueId(), pr)) {
                finish(p, pr, pr.foundSoFar());
            }
        }, 40L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSign(SignChangeEvent e) {
        Player p = e.getPlayer();
        Pending pr = pending.get(p.getUniqueId());
        if (pr == null || !pr.block().equals(e.getBlock()) || e.getSide() != pr.side()) return;

        pending.remove(p.getUniqueId());
        e.setCancelled(true);

        int offset = pr.side() == Side.FRONT ? 0 : 4;
        List<Component> lines = e.lines();
        List<String> found = new ArrayList<>(pr.foundSoFar());
        for (int i = 0; i < 4 && offset + i < pr.allKeys().size() && i < lines.size(); i++) {
            String text = PlainTextComponentSerializer.plainText().serialize(lines.get(i));
            if (!text.isBlank() && !text.equals(FALLBACK)) found.add(pr.allNames().get(offset + i));
        }

        if (pr.side() == Side.FRONT && pr.allKeys().size() > 4) {
            // Zweite Stufe: Rückseite mit den restlichen Keys, derselbe Block
            Bukkit.getScheduler().runTask(plugin, () ->
                    openStage(p, pr.block(), pr.original(), pr.allNames(), pr.allKeys(), Side.BACK, found, pr.reportTo()));
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> restore(pr));
            finish(p, pr, found);
        }
    }

    private void finish(Player p, Pending pr, List<String> found) {
        if (pr.reportTo() != null) {
            plugin.reply(pr.reportTo(), found.isEmpty()
                    ? "Probe: keine bekannte Mod erkannt."
                    : "Probe: erkannt: " + String.join(", ", found));
            return;
        }
        if (!found.isEmpty() && !plugin.isBypassed(p)) {
            plugin.punish(p, "Mod erkannt: " + String.join(", ", found),
                    plugin.getConfig().getString("probe.kick-message", "No hacked clients are allowed"));
        }
    }

    private Block findFreeBlock(Player p) {
        Block base = p.getLocation().getBlock();
        for (int dy = 2; dy <= 3; dy++) {
            Block b = base.getRelative(0, dy, 0);
            if (b.getY() >= b.getWorld().getMaxHeight()) break;
            if (b.getType().isAir()) return b;
        }
        return null;
    }

    private void restore(Pending pr) {
        pr.block().setBlockData(pr.original(), false);
    }
}
