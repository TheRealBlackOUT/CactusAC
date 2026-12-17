package dev.cactusac;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Paket-Rate-Limiter für Bewegungspakete (Position, Rotation, Boden), Standard 27 pro Sekunde.
 *
 * Ein normaler Client sendet 20 Bewegungspakete pro Sekunde (ein Tick). Mehr als 27 kommt nur von Timer-Cheats,
 * Blink-Bursts oder Paket-Floods. Pakete über dem Limit werden verworfen, bevor Paper und die Grim-Engine sie
 * sehen (Priorität LOWEST), damit Server und Prediction konsistent bleiben. Wer über mehrere Sekunden hinweg
 * im Limit hängt, wird gekickt (kick-after-seconds).
 *
 * Gezählt wird mit einem gleitenden 1-Sekunden-Fenster pro Spieler. Läuft im Netty-Thread, daher pro Spieler
 * nur von dessen Verbindungs-Thread beschrieben; Zähler für den Status sind atomar.
 *
 * Ein/Aus per /ac limiter on|off, gespeichert über eine Marker-Datei (wie Raum-Culling), Standard an.
 * Braucht das PacketEvents der eingebauten Grim-Engine; ohne laufende Engine ist der Limiter nicht verfügbar.
 *
 * NICHT gegen einen laufenden Server getestet.
 */
final class PacketLimiter extends PacketListenerAbstract implements Listener {

    private static final long SECOND_NS = 1_000_000_000L;

    private static final class State {
        long[] ring = new long[0];
        int head;
        int size;
        long windowStart;       // Beginn des aktuellen Verstoß-Fensters
        long lastViolationMark; // letzter gezählter Verstoß-Zeitpunkt (höchstens einer pro Sekunde)
        int violationSeconds;   // gezählte Verstoß-Sekunden im aktuellen Fenster
        boolean kickQueued;
        long lastAlert;
        volatile boolean exempt;
    }

    private final CactusAC plugin;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final AtomicLong droppedTotal = new AtomicLong();
    private final AtomicLong kicksTotal = new AtomicLong();

    private volatile boolean enabled;
    private volatile int maxPerSecond = 27;
    private volatile int kickAfterSeconds = 5;
    private volatile long violationWindowNs = 10L * SECOND_NS;

    private boolean registered;
    private BukkitTask exemptTask;

    PacketLimiter(CactusAC plugin) {
        super(PacketListenerPriority.LOWEST);
        this.plugin = plugin;
    }

    static boolean available() {
        try {
            var api = PacketEvents.getAPI();
            return api != null && api.isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ Lebenszyklus

    void register() {
        loadConfig();
        enabled = !marker().exists();
        PacketEvents.getAPI().getEventManager().registerListener(this);
        registered = true;
        exemptTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshExempt, 20L, 100L);
        plugin.getLogger().info("Paket-Limiter bereit (" + (enabled ? "an" : "aus per /ac limiter off")
                + ", max " + maxPerSecond + " Bewegungspakete/s).");
    }

    void unregister() {
        if (exemptTask != null) exemptTask.cancel();
        if (!registered) return;
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
            // beim Abschalten egal
        }
        registered = false;
    }

    void loadConfig() {
        var c = plugin.getConfig();
        maxPerSecond = Math.max(21, c.getInt("packet-limiter.max-per-second", 27));
        kickAfterSeconds = Math.max(0, c.getInt("packet-limiter.kick-after-seconds", 5));
        violationWindowNs = Math.max(2L, c.getLong("packet-limiter.violation-window-seconds", 10L)) * SECOND_NS;
    }

    private File marker() {
        return new File(plugin.getDataFolder(), "packetlimiter.off");
    }

    /** Bypass und Bedrock im Hauptthread vorberechnen, denn Rechteabfragen gehören nicht in den Netty-Thread. */
    private void refreshExempt() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            State st = states.computeIfAbsent(p.getUniqueId(), k -> new State());
            st.exempt = plugin.isBypassed(p) || plugin.isBedrock(p);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ Paketfluss

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!enabled) return;
        if (!WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())) return;
        Object po = event.getPlayer();
        if (!(po instanceof Player player)) return;

        State st = states.computeIfAbsent(player.getUniqueId(), k -> new State());
        if (st.exempt) return;

        int max = maxPerSecond;
        long now = System.nanoTime();
        if (st.ring.length != max) {
            st.ring = new long[max];
            st.head = 0;
            st.size = 0;
        }
        // Pakete aus dem Fenster werfen, die älter als eine Sekunde sind
        while (st.size > 0 && now - st.ring[st.head] >= SECOND_NS) {
            st.head = (st.head + 1) % max;
            st.size--;
        }
        if (st.size < max) {
            st.ring[(st.head + st.size) % max] = now;
            st.size++;
            return;
        }

        // Limit erreicht: Paket verwerfen
        event.setCancelled(true);
        droppedTotal.incrementAndGet();
        registerViolation(player, st, now);
    }

    private void registerViolation(Player player, State st, long now) {
        if (now - st.windowStart > violationWindowNs) {
            st.windowStart = now;
            st.violationSeconds = 0;
        }
        if (now - st.lastViolationMark >= SECOND_NS) {
            st.lastViolationMark = now;
            st.violationSeconds++;
            if (now - st.lastAlert >= violationWindowNs) {
                st.lastAlert = now;
                final int max = maxPerSecond;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        plugin.alert(player, "Paket-Limit: mehr als " + max + " Bewegungspakete/s, Überschuss wird verworfen");
                    }
                });
            }
        }
        int kickAfter = kickAfterSeconds;
        if (kickAfter > 0 && st.violationSeconds >= kickAfter && !st.kickQueued) {
            st.kickQueued = true;
            kicksTotal.incrementAndGet();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    plugin.punish(player, "Paket-Limit dauerhaft überschritten (" + maxPerSecond + " Bewegungspakete/s)",
                            plugin.getConfig().getString("packet-limiter.kick-message", "Unusual network activity"));
                }
            });
        }
    }

    // ------------------------------------------------------------------ Befehl

    /** /ac limiter [status|on|off] */
    void command(CommandSender s, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "on" -> {
                marker().delete();
                enabled = true;
                plugin.reply(s, "Paket-Limiter eingeschaltet (max " + maxPerSecond + " Bewegungspakete/s).");
            }
            case "off" -> {
                try {
                    plugin.getDataFolder().mkdirs();
                    marker().createNewFile();
                } catch (IOException ex) {
                    plugin.reply(s, "Hinweis: Marker-Datei konnte nicht geschrieben werden, nach einem Neustart ist er wieder an.");
                }
                enabled = false;
                states.values().forEach(st -> st.size = 0);
                plugin.reply(s, "Paket-Limiter ausgeschaltet.");
            }
            case "reload" -> {
                loadConfig();
                plugin.reply(s, "Paket-Limiter: Einstellungen neu geladen.");
            }
            default -> plugin.reply(s, statusLine());
        }
    }

    String statusLine() {
        return "Paket-Limiter: " + (enabled ? "an" : "aus") + " | max " + maxPerSecond + " Bewegungspakete/s"
                + " | Kick nach " + (kickAfterSeconds > 0 ? kickAfterSeconds + " Verstoß-Sekunden/" + (violationWindowNs / SECOND_NS) + "s" : "nie (nur verwerfen)")
                + " | verworfen: " + droppedTotal.get() + " | Kicks: " + kicksTotal.get();
    }
}
