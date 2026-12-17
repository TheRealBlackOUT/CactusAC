package dev.cactusac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.RayTraceResult;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Godmode für Staff, in zwei Varianten:
 *
 * Geist (Standard, /ac godmode): Creative mit Flug und Hotbar. Unsichtbarkeits-Effekt plus gemeinsames
 * Team ("sieht befreundete Unsichtbare") ergibt: andere Godmode-Spieler sehen dich leicht durchsichtig.
 * Alle anderen Spieler bekommen dich per hidePlayer gar nicht mehr gesendet (auch nicht in der Tab-Liste).
 * Das Inventar wird vorher auf Platte gesichert, damit nach einem Absturz nichts verloren geht.
 * Die Hotbar enthält Erz-Items: Rechtsklick auf einen Block platziert dahinter einen versteckten Honeypot-Vein.
 *
 * Spectator (/ac godmode spectator): Vanilla-Spectator mit Flug durch Blöcke, ohne Hotbar-Nutzung.
 *
 * Honeypots: Wer so ein Erz abbaut, löst einen Alert aus (XrayCheck) und bekommt keine Drops.
 */
final class GodMode implements Listener {

    private record Saved(GameMode mode, Location origin, boolean ghost, String prevTeam) { }

    private static final String TEAM = "gx_godmode";

    /** Hotbar im Geist-Modus: Material, Anzeigename. */
    private static final String[][] TOOLBAR = {
            {"COAL_ORE", "Kohle"}, {"IRON_ORE", "Eisen"}, {"COPPER_ORE", "Kupfer"},
            {"GOLD_ORE", "Gold"}, {"REDSTONE_ORE", "Redstone"},
            {"DIAMOND_ORE", "Diamant"}, {"EMERALD_ORE", "Smaragd"}, {"ANCIENT_DEBRIS", "Ancient Debris"}
    };

    private static final String NOCLIP = "NOCLIP";

    private final CactusAC plugin;
    private final NamespacedKey veinKey;
    private final File dir;
    private final Map<UUID, Saved> active = new HashMap<>();
    /** Schlüssel "welt;x;y;z" -> ursprünglicher Block. Nur im Speicher, geht beim Neustart verloren. */
    private final Map<String, Material> planted = new HashMap<>();

    GodMode(CactusAC plugin) {
        this.plugin = plugin;
        this.veinKey = new NamespacedKey(plugin, "vein");
        this.dir = new File(plugin.getDataFolder(), "godmode");
    }

    boolean isActive(Player p) {
        return active.containsKey(p.getUniqueId());
    }

    boolean isGhost(Player p) {
        Saved s = active.get(p.getUniqueId());
        return s != null && s.ghost();
    }

    // ------------------------------------------------------------------ An und aus

    void toggle(Player p, boolean spectator) {
        if (isActive(p)) {
            exit(p);
            plugin.reply(p, "Godmode aus.");
            return;
        }

        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team prev = sb.getEntryTeam(p.getName());
        Saved s = new Saved(p.getGameMode(), p.getLocation().clone(), !spectator,
                prev != null && !prev.getName().equals(TEAM) ? prev.getName() : null);

        if (s.ghost() && !saveToDisk(p, s)) {
            plugin.reply(p, "Inventar konnte nicht gesichert werden, Godmode nicht gestartet.");
            return;
        }

        active.put(p.getUniqueId(), s);
        applyVisibility(p);

        if (s.ghost()) {
            Team t = ghostTeam(sb);
            t.addEntry(p.getName());
            p.getInventory().clear();
            giveToolbar(p);
            p.setGameMode(GameMode.CREATIVE);
            p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY,
                    PotionEffect.INFINITE_DURATION, 0, false, false, false));
            plugin.reply(p, "Godmode (Geist) an. Hotbar: Erz-Item in der Hand, Rechtsklick auf einen Block = Honeypot-Vein "
                    + "(Sneaken = größer). Zurücksetzen: /ac godmode clear");
        } else {
            p.setGameMode(GameMode.SPECTATOR);
            plugin.reply(p, "Godmode (Spectator) an. Veins per /ac godmode vein <erz> [größe].");
        }
    }

    /**
     * Wechselt im Geist-Modus zwischen Creative (Hotbar, Bauen) und Spectator (fliegt durch Blöcke).
     * Inventar, Unsichtbarkeit und Sichtbarkeit bleiben gleich. Beim Zurückwechseln innerhalb von
     * Blöcken wird auf die nächste freie Stelle darüber gesetzt.
     */
    void toggleNoclip(Player p) {
        Saved s = active.get(p.getUniqueId());
        if (s == null) {
            plugin.reply(p, "Nur im Godmode möglich (/ac godmode).");
            return;
        }
        if (!s.ghost()) {
            plugin.reply(p, "Du bist im Spectator-Godmode, dort fliegst du schon durch Blöcke.");
            return;
        }
        if (p.getGameMode() == GameMode.SPECTATOR) {
            Location safe = safeSpot(p.getLocation());
            p.setGameMode(GameMode.CREATIVE);
            if (safe != null) p.teleport(safe);
            plugin.reply(p, "Noclip aus (Creative).");
        } else {
            p.setGameMode(GameMode.SPECTATOR);
            plugin.reply(p, "Noclip an: du fliegst durch Blöcke, aber ohne Hotbar. Zurück: /ac godmode noclip");
        }
    }

    /** null, wenn die Position frei ist oder keine freie Stelle in 32 Blöcken Höhe gefunden wurde. */
    private Location safeSpot(Location loc) {
        Block feet = loc.getBlock();
        if (feet.isPassable() && feet.getRelative(BlockFace.UP).isPassable()) return null;
        for (int dy = 1; dy <= 32; dy++) {
            Block b = feet.getRelative(0, dy, 0);
            if (b.isPassable() && b.getRelative(BlockFace.UP).isPassable()) {
                Location out = b.getLocation().add(0.5, 0, 0.5);
                out.setYaw(loc.getYaw());
                out.setPitch(loc.getPitch());
                return out;
            }
        }
        return null;
    }

    private void exit(Player p) {
        Saved s = active.remove(p.getUniqueId());
        if (s == null) return;

        for (Player q : Bukkit.getOnlinePlayers()) {
            if (!q.equals(p)) q.showPlayer(plugin, p);
        }

        if (s.ghost()) {
            removeGhostState(p, s.prevTeam());
            if (!restoreFromFile(p)) {
                p.setGameMode(s.mode());
                teleportBack(p, s.origin());
            }
        } else {
            p.setGameMode(s.mode());
            teleportBack(p, s.origin());
        }
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isActive(p)) exit(p);
        }
    }

    private void teleportBack(Player p, Location origin) {
        if (origin != null && plugin.getConfig().getBoolean("godmode.return-on-exit", true)) {
            p.teleport(origin);
        }
    }

    // ------------------------------------------------------------------ Sichtbarkeit und Team

    /** Nicht-Godmode-Spieler sehen den Godmode-Spieler nicht; Godmode-Spieler sehen sich gegenseitig. */
    private void applyVisibility(Player g) {
        for (Player q : Bukkit.getOnlinePlayers()) {
            if (q.equals(g)) continue;
            if (isActive(q)) {
                q.showPlayer(plugin, g);
                g.showPlayer(plugin, q);
            } else {
                q.hidePlayer(plugin, g);
            }
        }
    }

    private Team ghostTeam(Scoreboard sb) {
        Team t = sb.getTeam(TEAM);
        if (t == null) {
            t = sb.registerNewTeam(TEAM);
            t.setCanSeeFriendlyInvisibles(true);
            t.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        }
        return t;
    }

    private void removeGhostState(Player p, String prevTeam) {
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = sb.getTeam(TEAM);
        if (t != null) t.removeEntry(p.getName());
        if (prevTeam != null) {
            Team prev = sb.getTeam(prevTeam);
            if (prev != null) prev.addEntry(p.getName());
        }
    }

    // ------------------------------------------------------------------ Inventar sichern und wiederherstellen

    private File file(UUID id) {
        return new File(dir, id + ".yml");
    }

    private boolean saveToDisk(Player p, Saved s) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("mode", s.mode().name());
        y.set("origin", s.origin());
        y.set("contents", Arrays.asList(p.getInventory().getContents()));
        try {
            dir.mkdirs();
            y.save(file(p.getUniqueId()));
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Godmode-Inventar konnte nicht gesichert werden: " + e.getMessage());
            return false;
        }
    }

    /** Spielt Inventar, Spielmodus und Position aus der Sicherung zurück und löscht sie. */
    private boolean restoreFromFile(Player p) {
        File f = file(p.getUniqueId());
        if (!f.exists()) return false;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);

        List<?> raw = y.getList("contents");
        if (raw != null) {
            ItemStack[] items = new ItemStack[raw.size()];
            for (int i = 0; i < items.length; i++) {
                items[i] = raw.get(i) instanceof ItemStack is ? is : null;
            }
            p.getInventory().setContents(items);
        }
        try {
            p.setGameMode(GameMode.valueOf(y.getString("mode", "SURVIVAL")));
        } catch (IllegalArgumentException ignored) {
            p.setGameMode(GameMode.SURVIVAL);
        }
        teleportBack(p, y.getLocation("origin"));
        if (!f.delete()) {
            plugin.getLogger().warning("Godmode-Sicherung konnte nicht gelöscht werden: " + f.getName());
        }
        return true;
    }

    // ------------------------------------------------------------------ Events

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player j = e.getPlayer();

        // Wiederherstellung nach Absturz oder Neustart im Godmode
        if (!isActive(j) && file(j.getUniqueId()).exists()) {
            removeGhostState(j, null);
            restoreFromFile(j);
            plugin.reply(j, "Godmode-Zustand nach dem Neustart wiederhergestellt.");
        }

        // Aktive Godmode-Spieler vor dem Beitretenden verstecken
        for (UUID id : active.keySet()) {
            Player g = Bukkit.getPlayer(id);
            if (g != null && !g.equals(j)) j.hidePlayer(plugin, g);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        exit(e.getPlayer());
    }

    /** Rechtsklick mit einem Vein-Item auf einen Block. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()) return;
        String ore = it.getItemMeta().getPersistentDataContainer().get(veinKey, PersistentDataType.STRING);
        if (ore == null) return;

        e.setCancelled(true); // nicht platzieren, nicht abbauen
        Player p = e.getPlayer();
        if (!isActive(p)) {
            p.getInventory().remove(it); // Vein-Item außerhalb des Godmodes: einziehen
            return;
        }
        if (ore.equals(NOCLIP)) {
            if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
                toggleNoclip(p);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;

        Material m = Material.matchMaterial(ore);
        if (m == null) return;
        int size = p.isSneaking()
                ? plugin.getConfig().getInt("godmode.vein-size-sneak", 12)
                : plugin.getConfig().getInt("godmode.vein-size", 6);
        spawnVein(p, e.getClickedBlock(), m, size);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isGhost(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p && isGhost(p)) e.setCancelled(true); // keine Kisten im Geist-Modus
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!plugin.getConfig().getBoolean("godmode.block-pvp", true)) return;
        if (e.getDamager() instanceof Player p && isActive(p) && e.getEntity() instanceof Player) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ Hotbar

    private void giveToolbar(Player p) {
        for (int i = 0; i < TOOLBAR.length; i++) {
            Material m = Material.matchMaterial(TOOLBAR[i][0]);
            if (m == null) continue;
            ItemStack it = new ItemStack(m);
            ItemMeta meta = it.getItemMeta();
            meta.displayName(Component.text("Vein: " + TOOLBAR[i][1], NamedTextColor.AQUA));
            meta.lore(List.of(
                    Component.text("Rechtsklick auf einen Block:", NamedTextColor.GRAY),
                    Component.text("versteckter Honeypot-Vein dahinter", NamedTextColor.GRAY),
                    Component.text("Sneaken = größerer Vein", NamedTextColor.GRAY)));
            meta.getPersistentDataContainer().set(veinKey, PersistentDataType.STRING, m.name());
            it.setItemMeta(meta);
            p.getInventory().setItem(i, it);
        }

        // Slot 9: Noclip-Schalter (Wechsel Creative <-> Spectator)
        ItemStack eye = new ItemStack(Material.ENDER_EYE);
        ItemMeta em = eye.getItemMeta();
        em.displayName(Component.text("Noclip an/aus", NamedTextColor.LIGHT_PURPLE));
        em.lore(List.of(
                Component.text("Rechtsklick: durch Wände fliegen (Spectator)", NamedTextColor.GRAY),
                Component.text("Zurück: /ac godmode noclip", NamedTextColor.GRAY)));
        em.getPersistentDataContainer().set(veinKey, PersistentDataType.STRING, NOCLIP);
        eye.setItemMeta(em);
        p.getInventory().setItem(8, eye);
    }

    // ------------------------------------------------------------------ Veins

    /** Befehlsvariante: Vein an dem Block, auf den Staff schaut. */
    void vein(Player p, String oreArg, int size) {
        if (!isActive(p)) {
            plugin.reply(p, "Nur im Godmode möglich (/ac godmode).");
            return;
        }
        RayTraceResult hit = p.rayTraceBlocks(80);
        if (hit == null || hit.getHitBlock() == null) {
            plugin.reply(p, "Kein Block im Blick (max. 80 Blöcke).");
            return;
        }
        Block start = hit.getHitBlock();
        Material ore = resolveOre(oreArg, start.getType());
        if (ore == null) {
            plugin.reply(p, "Unbekanntes Erz: " + oreArg + " (z. B. diamond, iron, gold, emerald, ancient_debris)");
            return;
        }
        spawnVein(p, start, ore, size);
    }

    /** Platziert einen versteckten Erz-Blob um den Startblock (nur in Gestein, nie an sichtbaren Stellen). */
    private void spawnVein(Player p, Block start, Material ore, int size) {
        int max = plugin.getConfig().getInt("godmode.max-vein-size", 16);
        size = Math.max(1, Math.min(size, max));

        List<Block> frontier = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        frontier.add(start);
        seen.add(start);
        int placed = 0;
        int guard = 0;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        while (!frontier.isEmpty() && placed < size && guard++ < 500) {
            Block b = frontier.remove(rnd.nextInt(frontier.size()));
            if (replaceable(b.getType()) && !OreUtil.isExposed(b)) {
                planted.put(key(b), b.getType());
                b.setType(ore, false);
                placed++;
            }
            for (BlockFace f : OreUtil.faces()) {
                Block n = b.getRelative(f);
                if (seen.add(n)) frontier.add(n);
            }
        }

        plugin.reply(p, placed == 0
                ? "Nichts platziert: dahinter gibt es keinen versteckten Stein."
                : placed + "x " + ore.name().toLowerCase(Locale.ROOT) + " als Honeypot platziert.");
    }

    void clear(CommandSender sender) {
        int n = 0;
        for (Map.Entry<String, Material> en : planted.entrySet()) {
            String[] k = en.getKey().split(";");
            World w = Bukkit.getWorld(k[0]);
            if (w == null) continue;
            Block b = w.getBlockAt(Integer.parseInt(k[1]), Integer.parseInt(k[2]), Integer.parseInt(k[3]));
            if (OreUtil.isOre(b.getType())) {
                b.setType(en.getValue(), false);
                n++;
            }
        }
        planted.clear();
        plugin.reply(sender, n + " Honeypot-Blöcke zurückgesetzt.");
    }

    /** true, wenn der Block ein platzierter Honeypot war (und merkt ihn nicht mehr vor). */
    boolean takePlanted(Block b) {
        return !planted.isEmpty() && planted.remove(key(b)) != null;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private static boolean replaceable(Material m) {
        return Tag.BASE_STONE_OVERWORLD.isTagged(m) || Tag.BASE_STONE_NETHER.isTagged(m);
    }

    private static Material resolveOre(String arg, Material under) {
        String a = arg.toUpperCase(Locale.ROOT);
        Material direct = Material.matchMaterial(a);
        if (direct != null && OreUtil.isOre(direct)) return direct;

        if (a.equals("QUARTZ")) a = "NETHER_QUARTZ";

        if (under.name().contains("DEEPSLATE")) {
            Material deep = Material.matchMaterial("DEEPSLATE_" + a + "_ORE");
            if (deep != null && OreUtil.isOre(deep)) return deep;
        }
        Material m = Material.matchMaterial(a + "_ORE");
        return m != null && OreUtil.isOre(m) ? m : null;
    }
}
