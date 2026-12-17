package dev.cactusac;

import ac.grim.grimac.utils.FlagLog;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** /acdebug (Flag-Log), /flags (Kisten-GUI) und /letsfindyourbypass (Paket-Aufzeichnung). */
final class StaffTools implements CommandExecutor, Listener {

    private record Recording(BufferedWriter out, long start, long maxMillis) { }

    private record Back(Location location, GameMode mode) { }

    private static final class Gui implements InventoryHolder {
        private final Map<Integer, UUID> slots = new HashMap<>();
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final CactusAC plugin;
    private final Map<UUID, Recording> recordings = new ConcurrentHashMap<>();
    private final Map<UUID, Back> back = new HashMap<>();
    // Ein einziger Schreib-Thread: keine Dateizugriffe auf Main- oder Netzwerk-Thread
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "CactusAC-record"));
    private volatile boolean debug;

    StaffTools(CactusAC plugin) {
        this.plugin = plugin;
        FlagLog.setSink(this::logFlag);
        if (PacketLimiter.available()) {
            // LOWEST: der Puffer steht noch am Anfang der Paketdaten und auch später gecancelte Pakete zählen mit
            PacketEvents.getAPI().getEventManager().registerListener(new PacketListenerAbstract(PacketListenerPriority.LOWEST) {
                @Override
                public void onPacketReceive(PacketReceiveEvent event) {
                    record(event);
                }
            });
        }
    }

    // ------------------------------------------------------------ Debug-Log

    private void logFlag(UUID id, FlagLog.Entry entry) {
        // Flags stehen auch ohne Debug-Modus in einer laufenden Aufzeichnung, zwischen den Paketen
        Recording rec = recordings.get(id);
        if (rec != null) write(rec, (entry.at() - rec.start()) + "ms FLAG " + entry.check() + " " + entry.detail());
        if (!debug) return;
        Player p = Bukkit.getPlayer(id);
        String line = String.format(java.util.Locale.ROOT, "%s %s ping=%d tps=%.1f check=%s %s",
                LocalDateTime.now(), p != null ? p.getName() : id, p != null ? p.getPing() : -1,
                Bukkit.getTPS()[0], entry.check(), entry.detail());
        io.execute(() -> {
            try {
                Files.createDirectories(plugin.getDataFolder().toPath());
                Files.writeString(plugin.getDataFolder().toPath().resolve("debug.log"), line + System.lineSeparator(),
                        StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ex) {
                plugin.getLogger().warning("debug.log: " + ex.getMessage());
            }
        });
    }

    // ------------------------------------------------------------ Aufzeichnung

    private void write(Recording rec, String line) {
        io.execute(() -> {
            try {
                rec.out().write(line + System.lineSeparator());
            } catch (IOException ignored) {
                // Aufzeichnung wurde gerade beendet
            }
        });
    }

    private void record(PacketReceiveEvent event) {
        if (recordings.isEmpty() || !(event.getPlayer() instanceof Player p)) return;
        Recording rec = recordings.get(p.getUniqueId());
        if (rec == null) return;
        String name = String.valueOf(event.getPacketType());
        // Chat, Befehle und Login-Daten werden nie mitgeschrieben
        if (name.contains("CHAT") || name.contains("COMMAND") || name.contains("COOKIE") || name.contains("PLUGIN")) return;

        long t = System.currentTimeMillis() - rec.start();
        StringBuilder line = new StringBuilder().append(t).append("ms ").append(name)
                .append(" id=").append(event.getPacketId());
        if (event.getByteBuf() instanceof ByteBuf buf) line.append(" raw=").append(ByteBufUtil.hexDump(buf));
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_FLYING
                || event.getPacketType() == PacketType.Play.Client.PLAYER_POSITION
                || event.getPacketType() == PacketType.Play.Client.PLAYER_ROTATION
                || event.getPacketType() == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
            PacketReceiveEvent copy = event.clone();
            try {
                WrapperPlayClientPlayerFlying f = new WrapperPlayClientPlayerFlying(copy);
                line.append(" onGround=").append(f.isOnGround() ? 't' : 'f');
                if (f.hasPositionChanged()) {
                    line.append(" x=").append(f.getLocation().getX()).append(" y=").append(f.getLocation().getY())
                            .append(" z=").append(f.getLocation().getZ());
                }
                if (f.hasRotationChanged()) {
                    line.append(" yaw=").append(f.getLocation().getYaw()).append(" pitch=").append(f.getLocation().getPitch());
                }
            } finally {
                copy.cleanUp();
            }
        }
        write(rec, line.toString());
        if (rec.maxMillis() > 0 && t > rec.maxMillis()) stop(p.getUniqueId());
    }

    private void start(CommandSender s, Player target, long seconds, String comment) {
        try {
            Path dir = plugin.getDataFolder().toPath().resolve("bypass-records");
            Files.createDirectories(dir);
            Path file = dir.resolve(target.getName() + "-"
                    + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt.gz");
            BufferedWriter out = new BufferedWriter(new java.io.OutputStreamWriter(
                    new java.util.zip.GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8));
            // Kopfzeile: ohne Versionen lassen sich Paket-IDs und Rohdaten später nicht deuten
            out.write("# CactusAC " + plugin.getDescription().getVersion() + " | " + Bukkit.getVersion()
                    + " | client=" + PacketEvents.getAPI().getPlayerManager().getClientVersion(target)
                    + " | ping=" + target.getPing() + " | tps=" + Bukkit.getTPS()[0] + System.lineSeparator());
            if (!comment.isEmpty()) out.write("# Kommentar (" + s.getName() + "): " + comment + System.lineSeparator());
            long now = System.currentTimeMillis();
            for (FlagLog.Entry f : FlagLog.recent(target.getUniqueId())) {
                if (now - f.at() <= 60_000L) {
                    out.write("# Flag vor Start (" + (now - f.at()) / 1000 + "s): " + f.check() + " " + f.detail()
                            + System.lineSeparator());
                }
            }
            long max = seconds > 0 ? seconds * 1000L : plugin.getConfig().getLong("record.max-minutes", 30) * 60_000L;
            recordings.put(target.getUniqueId(), new Recording(out, now, max));
            s.sendMessage("Aufzeichnung läuft: " + file.getFileName());
        } catch (IOException ex) {
            s.sendMessage("Aufzeichnung fehlgeschlagen: " + ex.getMessage());
        }
    }

    private boolean stop(UUID id) {
        Recording rec = recordings.remove(id);
        if (rec == null) return false;
        io.execute(() -> {
            try {
                rec.out().close();
            } catch (IOException ex) {
                plugin.getLogger().warning("Aufzeichnung: " + ex.getMessage());
            }
        });
        return true;
    }

    void shutdown() {
        FlagLog.setSink(null);
        List.copyOf(recordings.keySet()).forEach(this::stop);
        io.shutdown();
        try {
            io.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------ Befehle und GUI

    @Override
    public boolean onCommand(CommandSender s, Command command, String label, String[] args) {
        if (!s.hasPermission("cactusac.admin")) {
            s.sendMessage("Keine Berechtigung.");
            return true;
        }
        switch (command.getName()) {
            case "acdebug" -> {
                debug = !debug;
                s.sendMessage("Debug-Log " + (debug ? "an (plugins/CactusAC/debug.log)" : "aus"));
            }
            case "letsfindyourbypass" -> {
                Player target = args.length > 0 ? Bukkit.getPlayerExact(args[0]) : null;
                if (target == null) s.sendMessage("/letsfindyourbypass <spieler> [sekunden] [kommentar]  (nochmal = Stopp)");
                else if (stop(target.getUniqueId())) s.sendMessage("Aufzeichnung gespeichert.");
                else if (!PacketLimiter.available()) s.sendMessage("Ohne Grim-Engine nicht möglich.");
                else {
                    long seconds = 0;
                    int first = 1;
                    if (args.length > 1 && args[1].matches("\\d{1,5}")) {
                        seconds = Long.parseLong(args[1]);
                        first = 2;
                    }
                    start(s, target, seconds, String.join(" ", java.util.Arrays.copyOfRange(args, first, args.length)));
                }
            }
            case "flags" -> {
                if (!(s instanceof Player staff)) return true;
                if (args.length > 0 && args[0].equalsIgnoreCase("back")) returnBack(staff);
                else open(staff);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void open(Player staff) {
        Gui gui = new Gui();
        gui.inventory = Bukkit.createInventory(gui, 54, "CactusAC Flags");
        int slot = 0;
        for (Map.Entry<UUID, Integer> e : FlagLog.totals().entrySet().stream()
                // Online zuerst, darin nach Anzahl der Flags
                .sorted(java.util.Comparator.<Map.Entry<UUID, Integer>, Boolean>comparing(x -> Bukkit.getPlayer(x.getKey()) == null)
                        .thenComparing(x -> -x.getValue()))
                .limit(54).toList()) {
            OfflinePlayer target = Bukkit.getOfflinePlayer(e.getKey());
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(target);
            meta.setDisplayName("§c" + target.getName() + " §7(" + e.getValue() + " Flags)");
            List<String> lore = new ArrayList<>(info(target));
            for (FlagLog.Entry flag : FlagLog.recent(e.getKey()).stream().limit(8).toList()) {
                lore.add("§e" + flag.check() + " §8vor " + (System.currentTimeMillis() - flag.at()) / 1000 + "s");
            }
            lore.add(target.isOnline() ? "§aKlick: als Zuschauer hin" : "§8offline");
            meta.setLore(lore);
            head.setItemMeta(meta);
            gui.slots.put(slot, e.getKey());
            gui.inventory.setItem(slot++, head);
        }
        staff.openInventory(gui.inventory);
    }

    private List<String> info(OfflinePlayer target) {
        List<String> lines = new ArrayList<>();
        Player p = target.getPlayer();
        long now = System.currentTimeMillis();
        if (p != null) {
            lines.add("§7Ping: §f" + p.getPing() + " ms");
            lines.add("§7Spielzeit seit Login: §f" + duration(now - p.getLastLogin()));
            lines.add("§7Welt: §f" + p.getWorld().getName() + " §7Modus: §f" + p.getGameMode().name().toLowerCase(java.util.Locale.ROOT));
            lines.add("§7Client: §f" + (p.getClientBrandName() == null ? "?" : p.getClientBrandName())
                    + (PacketLimiter.available() ? " " + PacketEvents.getAPI().getPlayerManager().getClientVersion(p) : ""));
        } else {
            lines.add("§8offline seit " + duration(now - target.getLastSeen()));
        }
        // PLAY_ONE_MINUTE zählt trotz des Namens Ticks
        lines.add("§7Spielzeit gesamt: §f" + duration(target.getStatistic(org.bukkit.Statistic.PLAY_ONE_MINUTE) * 50L));
        lines.add("§8--- letzte Flags ---");
        return lines;
    }

    private static String duration(long millis) {
        long minutes = Math.max(0, millis) / 60_000L;
        return minutes >= 60 ? minutes / 60 + "h " + minutes % 60 + "min" : minutes + "min";
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui gui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player staff)) return;
        UUID id = gui.slots.get(e.getRawSlot());
        Player target = id == null ? null : Bukkit.getPlayer(id);
        if (target == null || target.equals(staff)) return;
        // Erst im nächsten Tick, nicht mitten im Klick-Event
        Bukkit.getScheduler().runTask(plugin, () -> {
            staff.closeInventory();
            back.putIfAbsent(staff.getUniqueId(), new Back(staff.getLocation(), staff.getGameMode()));
            staff.setGameMode(GameMode.SPECTATOR);
            staff.teleport(target.getLocation());
            staff.sendMessage("Zurück mit /flags back");
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    private void returnBack(Player staff) {
        Back b = back.remove(staff.getUniqueId());
        if (b == null) {
            staff.sendMessage("Kein gespeicherter Ort.");
            return;
        }
        staff.teleport(b.location());
        staff.setGameMode(b.mode());
    }
}
