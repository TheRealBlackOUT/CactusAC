package dev.cactusac;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.nbt.NBTByte;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTList;
import com.github.retrooper.packetevents.protocol.nbt.NBTString;
import com.github.retrooper.packetevents.protocol.nbt.NBTType;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.blockentity.BlockEntityTypes;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUpdateSign;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCloseWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenSignEditor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Erkennt installierte Client-Mods ueber Schild-Editor-Antworten. Ersetzt ModProbe (echter Block) und
 * GhostSignProbe (ProtocolLib, ungetestet) durch eine rein paketbasierte Variante auf dem PacketEvents der
 * eingebauten Grim-Engine. Der Ablauf (Schild per Paket, Marker-Zeile, Antwort per UPDATE_SIGN abfangen)
 * folgt dem "Blackouts Mini Mod Blocker" des Autors, dessen Paketablauf aus Paragon Anticheat (Apache-2.0)
 * stammt; der Code ist neu geschrieben und verändert (Änderungen siehe unten, Herkunft siehe NOTICE.md).
 *
 * Gegenueber dem Original:
 *  - Marker und Fallback-Texte sind pro Probe zufaellig, kein fester Praefix, den ein Cheat filtern koennte.
 *  - Ein Kontroll-Schild mit garantiert unbekannten Keys laeuft zuerst. Loest der Client dort etwas auf
 *    (oder liefert er den Rohtext zurueck), gelten seine Antworten als unzuverlaessig und es gibt KEINEN Kick.
 *  - Keybind-Probe zusaetzlich zur Translation-Probe (probe.keybinds), mit eigener Kontrolle.
 *  - Block-Entity-Typ ueber BlockEntityTypes.SIGN statt fester Zahl; Schildhoehe wird begrenzt.
 *  - Nur Clients ab 1.21.5 (dort ist Schildtext ein NBT-Textkomponenten-Format), sonst keine Probe.
 *  - Zustand pro Spieler gegen Netty-/Hauptthread-Rennen abgesichert.
 *
 * Erkannt wird nur, ob die Mod installiert ist, nicht, welches Modul aktiv ist.
 * NICHT gegen einen laufenden Server getestet: erst mit /cactusac probe <spieler> pruefen.
 */
final class SignProbe extends PacketListenerAbstract implements Listener {

    private static final int LINES = 4;
    private static final int KEYS_PER_SIGN = LINES - 1; // letzte Zeile ist der Marker
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private static final SecureRandom RANDOM = new SecureRandom();

    private record ProbeKey(String name, String key, boolean keybind, boolean control) { }

    private static final class SignSpec {
        final ProbeKey[] keys = new ProbeKey[KEYS_PER_SIGN];
        final String[] fallbacks = new String[KEYS_PER_SIGN];
        final String marker = random(16);
        boolean answered;
    }

    private static final class Session {
        final UUID player;
        final CommandSender notify;
        final List<SignSpec> signs = new ArrayList<>();
        final Vector3i position;
        final UUID worldId;
        final long startedAt = System.currentTimeMillis();
        int index;
        int answeredSigns;
        boolean controlSeen;
        boolean translationOk;
        boolean keybindOk;
        boolean finished;
        boolean reported;
        final Set<String> found = new LinkedHashSet<>();

        Session(UUID player, CommandSender notify, Vector3i position, UUID worldId) {
            this.player = player;
            this.notify = notify;
            this.position = position;
            this.worldId = worldId;
        }
    }

    private final CactusAC plugin;
    private final Map<UUID, Session> active = new ConcurrentHashMap<>();
    /** Fertige Sitzungen: nehmen noch verspaetete Antworten an, bis sie ablaufen. */
    private final Map<UUID, Session> completed = new ConcurrentHashMap<>();
    private boolean registered;

    SignProbe(CactusAC plugin) {
        super(PacketListenerPriority.LOW);
        this.plugin = plugin;
    }

    /** True, wenn das PacketEvents der Grim-Engine laeuft und diese Probe nutzbar ist. */
    static boolean available() {
        try {
            var api = PacketEvents.getAPI();
            return api != null && api.isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }

    void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
        registered = true;
    }

    void unregister() {
        if (!registered) return;
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
            // beim Abschalten egal
        }
        registered = false;
    }

    // ------------------------------------------------------------------ Bukkit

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
        UUID id = e.getPlayer().getUniqueId();
        active.remove(id);
        completed.remove(id);
    }

    // ------------------------------------------------------------------ Start

    /** notify != null: nur Ergebnis an den Absender melden, kein Kick (fuer Tests). */
    void start(Player p, CommandSender notify) {
        if (active.containsKey(p.getUniqueId())) {
            if (notify != null) plugin.reply(notify, "Fuer diesen Spieler laeuft schon eine Probe.");
            return;
        }
        if (plugin.isBedrock(p)) {
            if (notify != null) plugin.reply(notify, "Bedrock-Spieler (Geyser): keine Java-Mods, Probe uebersprungen.");
            return;
        }
        ClientVersion cv = PacketEvents.getAPI().getPlayerManager().getClientVersion(p);
        if (cv == ClientVersion.UNKNOWN || cv.isOlderThan(ClientVersion.V_1_21_5)) {
            if (notify != null) {
                plugin.reply(notify, "Client-Version " + cv + " wird nicht geprueft (Schildtext-Format erst ab 1.21.5 sicher).");
            }
            return;
        }

        List<ProbeKey> probes = new ArrayList<>();
        readSection("probe.keys", false, probes);
        readSection("probe.keybinds", true, probes);
        if (probes.isEmpty()) {
            if (notify != null) plugin.reply(notify, "Keine Keys unter probe.keys / probe.keybinds konfiguriert.");
            return;
        }

        Location loc = p.getLocation();
        World world = loc.getWorld();
        if (world == null) return;
        int y = Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 2, loc.getBlockY() + 40));
        Session s = new Session(p.getUniqueId(), notify, new Vector3i(loc.getBlockX(), y, loc.getBlockZ()), world.getUID());

        // 1. Kontroll-Schild: Uebersetzung (unbekannt), Keybind (unbekannt), Uebersetzung (unbekannt)
        SignSpec control = new SignSpec();
        control.keys[0] = new ProbeKey("control-t1", "cactusac.control." + random(10), false, true);
        control.keys[1] = new ProbeKey("control-k", "cactusac.control." + random(10), true, true);
        control.keys[2] = new ProbeKey("control-t2", "cactusac.control." + random(10), false, true);
        fillFallbacks(control);
        s.signs.add(control);

        // 2. echte Keys, je KEYS_PER_SIGN pro Schild
        SignSpec cur = null;
        int slot = KEYS_PER_SIGN;
        for (ProbeKey k : probes) {
            if (slot == KEYS_PER_SIGN) {
                if (cur != null) fillFallbacks(cur);
                cur = new SignSpec();
                s.signs.add(cur);
                slot = 0;
            }
            cur.keys[slot++] = k;
        }
        if (cur != null) fillFallbacks(cur);

        active.put(p.getUniqueId(), s);
        long totalMs = plugin.getConfig().getLong("probe.timeout-seconds", 30L) * 1000L;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Session still = active.get(p.getUniqueId());
            if (still == s) {
                synchronized (s) {
                    finishSession(p.getUniqueId(), s, true);
                }
            }
        }, totalMs / 50L);

        synchronized (s) {
            sendCurrentSign(p, s);
        }
    }

    private void readSection(String path, boolean keybind, List<ProbeKey> out) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection(path);
        if (sec == null) return;
        for (String name : sec.getKeys(false)) {
            String key = sec.getString(name);
            if (key == null || key.isBlank()) continue;
            out.add(new ProbeKey(name, key.trim(), keybind, false));
        }
    }

    private static void fillFallbacks(SignSpec spec) {
        for (int i = 0; i < KEYS_PER_SIGN; i++) {
            if (spec.keys[i] != null) spec.fallbacks[i] = random(12);
        }
    }

    // ------------------------------------------------------------------ Senden

    /** Muss unter synchronized(session) laufen. */
    private void sendCurrentSign(Player p, Session s) {
        if (!p.isOnline()) {
            active.remove(s.player);
            return;
        }
        SignSpec spec = s.signs.get(s.index);

        NBTCompound front = new NBTCompound();
        NBTList<NBTCompound> messages = new NBTList<>(NBTType.COMPOUND);
        for (int line = 0; line < LINES; line++) {
            messages.addTag(line < KEYS_PER_SIGN && spec.keys[line] != null
                    ? component(spec.keys[line], spec.fallbacks[line])
                    : plain(line == LINES - 1 ? spec.marker : ""));
        }
        front.setTag("messages", messages);
        front.setTag("color", new NBTString("black"));
        front.setTag("has_glowing_text", new NBTByte((byte) 0));
        NBTCompound root = new NBTCompound();
        root.setTag("front_text", front);

        ClientVersion cv = PacketEvents.getAPI().getPlayerManager().getClientVersion(p);
        int stateId = WrappedBlockState.getDefaultState(cv, StateTypes.OAK_SIGN).getGlobalId();
        var pm = PacketEvents.getAPI().getPlayerManager();
        pm.sendPacketSilently(p, new WrapperPlayServerBlockChange(s.position, stateId));
        pm.sendPacketSilently(p, new WrapperPlayServerBlockEntityData(s.position, BlockEntityTypes.SIGN, root));
        pm.sendPacketSilently(p, new WrapperPlayServerOpenSignEditor(s.position, true));
        pm.sendPacketSilently(p, new WrapperPlayServerCloseWindow(0));

        final int expected = s.index;
        long perSignTicks = Math.max(4L, plugin.getConfig().getLong("probe.sign-timeout-ms", 800L) / 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            synchronized (s) {
                if (s.finished || s.index != expected) return;
                advance(s.player, s, false);
            }
        }, perSignTicks);
    }

    private static NBTCompound component(ProbeKey k, String fallback) {
        NBTCompound inner = new NBTCompound();
        if (k.keybind()) {
            inner.setTag("keybind", new NBTString(k.key()));
        } else {
            inner.setTag("translate", new NBTString(k.key()));
            inner.setTag("fallback", new NBTString(fallback));
        }
        NBTList<NBTCompound> extra = new NBTList<>(NBTType.COMPOUND);
        extra.addTag(inner);
        NBTCompound outer = new NBTCompound();
        outer.setTag("text", new NBTString(""));
        outer.setTag("extra", extra);
        return outer;
    }

    private static NBTCompound plain(String text) {
        NBTCompound c = new NBTCompound();
        c.setTag("text", new NBTString(text));
        return c;
    }

    // ------------------------------------------------------------------ Antwort

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.UPDATE_SIGN) return;
        Object po = event.getPlayer();
        if (!(po instanceof Player player)) return;
        UUID id = player.getUniqueId();
        Session s = active.get(id);
        boolean late = false;
        if (s == null) {
            s = completed.get(id);
            late = true;
        }
        if (s == null) return;

        WrapperPlayClientUpdateSign wrapper = new WrapperPlayClientUpdateSign(event);
        if (!wrapper.getBlockPosition().equals(s.position)) return;
        String[] text = wrapper.getTextLines();
        if (text == null || text.length < LINES) return;

        SignSpec match = null;
        synchronized (s) {
            for (SignSpec spec : s.signs) {
                if (!spec.answered && spec.marker.equals(text[LINES - 1])) {
                    match = spec;
                    break;
                }
            }
            if (match == null) return;

            event.setCancelled(true); // Paper soll das Paket nie sehen
            match.answered = true;
            s.answeredSigns++;
            evaluate(s, match, text);

            boolean isCurrent = s.signs.indexOf(match) == s.index;
            if (late || s.finished) {
                if (!s.found.isEmpty()) {
                    final Session ls = s;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        synchronized (ls) {
                            report(player, ls, true);
                        }
                    });
                }
            } else if (isCurrent) {
                final Session fs = s;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    synchronized (fs) {
                        if (!fs.finished) advance(fs.player, fs, false);
                    }
                });
            }
        }
    }

    /** Muss unter synchronized(session) laufen. */
    private void evaluate(Session s, SignSpec spec, String[] text) {
        for (int line = 0; line < KEYS_PER_SIGN; line++) {
            ProbeKey k = spec.keys[line];
            if (k == null) continue;
            String echoed = text[line] == null ? "" : text[line];
            if (k.control()) {
                boolean ok = k.keybind() ? echoed.equals(k.key()) : echoed.equals(spec.fallbacks[line]);
                if (!s.controlSeen) {
                    s.translationOk = true;
                    s.keybindOk = true;
                    s.controlSeen = true;
                }
                if (!ok) {
                    if (k.keybind()) s.keybindOk = false;
                    else s.translationOk = false;
                }
                continue;
            }
            boolean reliable = k.keybind() ? s.keybindOk : s.translationOk;
            if (!s.controlSeen || !reliable) continue;
            boolean resolved = !echoed.isEmpty() && !echoed.equals(k.key())
                    && (k.keybind() || !echoed.equals(spec.fallbacks[line]));
            if (resolved) s.found.add(k.name());
        }
    }

    // ------------------------------------------------------------------ Ablauf / Ende

    /** Muss unter synchronized(session) laufen. */
    private void advance(UUID id, Session s, boolean forceFinish) {
        s.index++;
        Player p = Bukkit.getPlayer(id);
        if (forceFinish || p == null || !p.isOnline() || s.index >= s.signs.size()) {
            finishSession(id, s, false);
            return;
        }
        sendCurrentSign(p, s);
    }

    /** Muss unter synchronized(session) laufen. */
    private void finishSession(UUID id, Session s, boolean timedOut) {
        if (s.finished) return;
        s.finished = true;
        active.remove(id, s);
        completed.put(id, s);
        Bukkit.getScheduler().runTaskLater(plugin, () -> completed.remove(id, s), 20L * 60L);

        Player p = Bukkit.getPlayer(id);
        if (p != null && p.isOnline()) {
            restoreBlock(p, s);
            report(p, s, false);
        }
    }

    private void restoreBlock(Player p, Session s) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || !p.getWorld().getUID().equals(s.worldId)) return;
            Location l = new Location(p.getWorld(), s.position.getX(), s.position.getY(), s.position.getZ());
            if (!p.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
            p.sendBlockChange(l, l.getBlock().getBlockData());
        });
    }

    /** Muss unter synchronized(session) laufen. */
    private void report(Player p, Session s, boolean late) {
        if (s.notify != null) {
            String prefix = late ? "Probe (nachtraeglich): " : "Probe: ";
            String state = s.answeredSigns + "/" + s.signs.size() + " Schilder beantwortet";
            if (!s.controlSeen) {
                plugin.reply(s.notify, prefix + "keine verwertbare Antwort (" + state + "), Kontrolle fehlt.");
            } else if (!s.translationOk && !s.keybindOk) {
                plugin.reply(s.notify, prefix + "Kontrolle fehlgeschlagen, Ergebnisse verworfen (" + state + ").");
            } else {
                String warn = (!s.translationOk ? " [Translation-Kontrolle fehlgeschlagen, verworfen]" : "")
                        + (!s.keybindOk ? " [Keybind-Kontrolle fehlgeschlagen, verworfen]" : "");
                plugin.reply(s.notify, prefix + (s.found.isEmpty()
                        ? "keine bekannte Mod erkannt (" + state + ")." + warn
                        : "erkannt: " + String.join(", ", s.found) + " (" + state + ")." + warn));
            }
            return;
        }
        if (s.found.isEmpty() || s.reported || plugin.isBypassed(p)) return;
        s.reported = true;
        plugin.punish(p, "Mod erkannt: " + String.join(", ", s.found),
                plugin.getConfig().getString("probe.kick-message", "No hacked clients are allowed"));
    }

    private static String random(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return sb.toString();
    }
}
