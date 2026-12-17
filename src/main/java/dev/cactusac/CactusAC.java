package dev.cactusac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import dev.cactusac.host.EngineLoader;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;

/**
 * CactusAC (Anzeigename im Kick-Screen und in Alerts: CactusAC).
 *
 * - blockt verbotene Clients (Meteor, LiquidBounce) über Client-Brand und Plugin-Kanäle
 * - Bypass-Liste (bypass.txt), verwaltet per /bypass; Bypass-Spieler werden nie gescannt
 * - gibt Bypass-Spielern die Exempt-Permissions von Grim, MX und Paper-Anti-Xray
 * - Staff-Alerts in Grün, Kick-Screen "Kicked by CactusAC"
 * - /cactusac kick <spieler>, damit Grim und MX über Konsolenbefehl einheitlich kicken
 */
public final class CactusAC extends JavaPlugin implements Listener, PluginMessageListener {

    private List<String> blockedBrands = List.of();
    private List<String> blockedChannels = List.of();

    /** UUID -> Name (Name nur zur Anzeige). */
    private final Map<UUID, String> fileBypass = new LinkedHashMap<>();
    private final Map<UUID, String> kickExempt = new LinkedHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private final Map<UUID, Double> violations = new HashMap<>();
    private final Map<String, Long> lastAlert = new HashMap<>();
    private final Map<UUID, String> brands = new HashMap<>();
    private final Set<UUID> mutedStaff = new HashSet<>();
    private ModProbe probe;
    private final Map<UUID, String[]> bedrockDevices = new HashMap<>();
    private SignProbe signProbe;
    private PacketLimiter limiter;
    private SteerInputHook steerHook;
    private GodMode godMode;
    private OpLevelSender opLevel;
    private RoomCull roomCull;
    private EngineLoader engine;
    private PacketMovementChecks packetMovement;
    private final Set<UUID> fakeOp = new HashSet<>();

    // ------------------------------------------------------------------ Lifecycle

    @Override
    public void onLoad() {
        loadEngine();
    }

    /** Grim-Engine (uebernommen, siehe NOTICE.md) laden. Fehler legen nur die Engine lahm, nicht CactusAC. */
    private void loadEngine() {
        if (!getConfig().getBoolean("engine.enabled", true)) {
            getLogger().info("Grim-Engine ist in der config.yml ausgeschaltet (engine.enabled).");
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("GrimAC") != null) {
            getLogger().warning("GrimAC ist als eigenes Plugin installiert: Die eingebaute Engine bleibt aus. "
                    + "Entweder GrimAC entfernen oder engine.enabled auf false setzen.");
            return;
        }
        try {
            engine = new EngineLoader(this);
            engine.load();
        } catch (Throwable t) {
            getLogger().log(java.util.logging.Level.SEVERE, "Grim-Engine konnte nicht geladen werden, CactusAC laeuft ohne sie.", t);
            engine = null;
        }
    }

    /** True, wenn die eingebaute Grim-Engine geladen und gestartet ist. */
    boolean engineRunning() {
        return engine != null;
    }

    /**
     * True, wenn der eigene Check {@code module} (Schlüssel wie in movement.* bzw. "speed") an die Grim-Engine
     * abgegeben ist (engine.replaces). Gilt nur, solange die Engine wirklich läuft; sonst bleibt der eigene
     * Check aktiv, damit nie eine Schutzlücke entsteht.
     */
    boolean handedToGrim(String module) {
        if (engine == null) return false;
        for (String m : getConfig().getStringList("engine.replaces")) {
            if (m.equalsIgnoreCase(module)) return true;
        }
        return false;
    }

    private StaffTools staffTools;

    private void startEngine() {
        if (engine == null) return;
        try {
            engine.start();
            getLogger().info("Grim-Engine gestartet (Konfiguration unter plugins/CactusAC/grim/).");
        } catch (Throwable t) {
            getLogger().log(java.util.logging.Level.SEVERE, "Grim-Engine konnte nicht gestartet werden, CactusAC laeuft ohne sie.", t);
            engine = null;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        startEngine();
        staffTools = new StaffTools(this);
        getServer().getPluginManager().registerEvents(staffTools, this);
        for (String name : List.of("flags", "acdebug", "letsfindyourbypass")) getCommand(name).setExecutor(staffTools);
        installBundled();
        loadBypassFile();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getMessenger().registerIncomingPluginChannel(this, "minecraft:brand", this);
        godMode = new GodMode(this);
        getServer().getPluginManager().registerEvents(godMode, this);
        getServer().getPluginManager().registerEvents(new XrayCheck(this), this);
        getServer().getPluginManager().registerEvents(new SilentAimCheck(this), this);
        getServer().getPluginManager().registerEvents(new AutoBlockCheck(this), this);
        getServer().getPluginManager().registerEvents(new LegitScaffoldCheck(this), this);
        getServer().getPluginManager().registerEvents(new ScaffoldCheck(this), this);
        getServer().getPluginManager().registerEvents(new ChatSpamCheck(this), this);
        getServer().getPluginManager().registerEvents(new TriggerBotCheck(this), this);
        getServer().getPluginManager().registerEvents(new BreakCheck(this), this);
        getServer().getPluginManager().registerEvents(new InventoryDupeCheck(this), this);
        getServer().getPluginManager().registerEvents(new FastUseCheck(this), this);
        MXAimConstantCheck mxAim = new MXAimConstantCheck(this);
        getServer().getPluginManager().registerEvents(mxAim, this);
        hookProtocolLib(mxAim);
        hookF3Spectator();
        hookRoomCull();
        loadKickExempt();
        getServer().getPluginManager().registerEvents(new CombatCheck(this), this);
        ac.grim.grimac.utils.CombatScore.configure(getConfig().getInt("combat-score.window-seconds", 5),
                getConfig().getInt("combat-score.ghost-seconds", 5), getConfig().getDouble("combat-score.threshold", 6.0));
        getServer().getPluginManager().registerEvents(new GhostHit(this), this);
        getServer().getPluginManager().registerEvents(new SpeedCheck(this), this);
        MovementChecks movementChecks = new MovementChecks(this);
        getServer().getPluginManager().registerEvents(movementChecks, this);
        getServer().getPluginManager().registerEvents(new PearlGuard(this, movementChecks), this);
        getServer().getPluginManager().registerEvents(new AuraChecks(this, movementChecks), this);
        hookPacketMovement(movementChecks);
        hookSignProbe();
        hookLimiter();
        hookUserChecks();
        Bukkit.getScheduler().runTaskTimer(this, this::decayViolations, 20L, 20L);
        // Permission-Änderungen (z. B. LuckPerms-Gruppe) alle 5 s auf Grim/MX/Anti-Xray übertragen
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                syncBypassPermissions(online);
                syncOpLevel(online);
            }
        }, 100L, 100L);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isBypassed(p)) giveBypassPermissions(p);
        }
    }

    @Override
    public void onDisable() {
        if (staffTools != null) staffTools.shutdown();
        if (engine != null) {
            try {
                engine.stop();
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "Grim-Engine konnte nicht sauber gestoppt werden.", t);
            }
        }
        if (godMode != null) godMode.shutdown();
        if (roomCull != null) roomCull.shutdown();
        if (packetMovement != null) packetMovement.unregister();
        if (signProbe != null) signProbe.unregister();
        if (limiter != null) limiter.unregister();
        if (steerHook != null) steerHook.unregister();
        getServer().getMessenger().unregisterIncomingPluginChannel(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            removeBypassPermissions(p);
        }
    }

    /**
     * Optional: Wenn ProtocolLib läuft, bekommt MXAimConstantCheck paketgenaue Rotationsdaten statt
     * der einmal pro Tick zusammengefassten Werte aus PlayerMoveEvent. PacketRotationSource
     * referenziert ProtocolLib-Klassen direkt; ist das Plugin nicht installiert, wirft bereits das
     * Laden dieser Klasse ein NoClassDefFoundError, deshalb die Instanziierung in try/catch.
     */
    private void hookProtocolLib(MXAimConstantCheck mxAim) {
        if (!getConfig().getBoolean("mxaim.use-protocollib", true)) return;
        if (PacketLimiter.available()) new PacketRotationSource(mxAim);
    }

    /** Paketbasierte Movement-Checks (NoFall, Blink, Timer, Spruenge, Strafe, NoWeb, NoClip, Velocity); braucht ProtocolLib. */
    private void hookPacketMovement(MovementChecks movementChecks) {
        if (!Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            getLogger().info("Paketbasierte Movement-Checks brauchen ProtocolLib und bleiben aus.");
            return;
        }
        try {
            packetMovement = new PacketMovementChecks(this, movementChecks);
            packetMovement.register();
        } catch (Throwable t) {
            getLogger().warning("Paketbasierte Movement-Checks konnten nicht gestartet werden: " + t);
            packetMovement = null;
        }
    }

    /** Raum-Culling (gegen Freecam und Xray-Texturepacks); braucht ProtocolLib, Fehler lassen das Plugin trotzdem starten. */
    private void hookRoomCull() {
        if (!Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            getLogger().info("Raum-Culling braucht ProtocolLib und bleibt aus.");
            return;
        }
        try {
            roomCull = new RoomCull(this);
            roomCull.setup();
        } catch (Throwable t) {
            getLogger().warning("Raum-Culling konnte nicht gestartet werden: " + t);
            roomCull = null;
        }
    }

    /** F3+N für Godmode-Staff ohne Op: Befehl umleiten (immer) und dem Client Op-Level 2 melden (PacketEvents). */
    private void hookF3Spectator() {
        if (!getConfig().getBoolean("godmode.f3-spectator", true)) return;
        getServer().getPluginManager().registerEvents(new F3Spectator(this), this);
        if (!PacketLimiter.available()) return;
        try {
            opLevel = new OpLevelSender();
            getLogger().info("F3+N für Spieler mit cactusac.godmode aktiv (Op-Level 2 nur im Client, experimentell).");
        } catch (Throwable t) {
            getLogger().warning("F3+N-Anbindung fehlgeschlagen (" + t + "). Nutze /ac godmode noclip.");
            opLevel = null;
        }
    }

    /** Meldet dem Client Op-Level 2, solange er cactusac.godmode hat und kein echter Op ist; setzt es sonst zurück. */
    private void syncOpLevel(Player p) {
        if (opLevel == null) return;
        UUID id = p.getUniqueId();
        if (p.hasPermission("cactusac.godmode") && !p.isOp()) {
            fakeOp.add(id);
            opLevel.send(p, 2);
        } else if (fakeOp.remove(id) && !p.isOp()) {
            opLevel.send(p, 0);
        }
    }

    /**
     * Handgeschriebene Heuristik-Checks: VClip, FastClimb, GhostHand, EntitySpeed, NoSaddle sowie Fly und EntityFly als
     * zusätzliche Schicht (Standard aus). Steuer-Eingaben kommen über PacketEvents (neue Clients) oder ProtocolLib (alte).
     */
    private void hookUserChecks() {
        var pm = getServer().getPluginManager();
        pm.registerEvents(new VClipCheck(this), this);
        pm.registerEvents(new FastClimbCheck(this), this);
        pm.registerEvents(new GhostHandCheck(this), this);
        pm.registerEvents(new EntitySpeedCheck(this), this);

        NoSaddleCheck noSaddle = new NoSaddleCheck(this);
        EntityFlyCheck entityFly = new EntityFlyCheck(this);
        pm.registerEvents(noSaddle, this);
        pm.registerEvents(entityFly, this);

        steerHook = new SteerInputHook(this, noSaddle, entityFly);
        steerHook.register();

    }

    /** Paket-Limiter für Bewegungspakete; braucht das PacketEvents der Grim-Engine. */
    private void hookLimiter() {
        try {
            if (PacketLimiter.available()) {
                PacketLimiter l = new PacketLimiter(this);
                l.register();
                getServer().getPluginManager().registerEvents(l, this);
                limiter = l;
                return;
            }
        } catch (Throwable t) {
            getLogger().warning("Paket-Limiter konnte nicht aktiviert werden (" + t + ").");
            limiter = null;
            return;
        }
        getLogger().warning("Paket-Limiter nicht verfügbar: Grim-Engine (PacketEvents) läuft nicht.");
    }

    /**
     * Mod-Erkennung: bevorzugt SignProbe (paketbasiert, PacketEvents der eingebauten Grim-Engine). Läuft die
     * Engine nicht oder schlägt das Registrieren fehl, bleibt ModProbe (echter Block über Bukkit-Events).
     */
    private void hookSignProbe() {
        try {
            if (SignProbe.available()) {
                SignProbe sp = new SignProbe(this);
                sp.register();
                getServer().getPluginManager().registerEvents(sp, this);
                signProbe = sp;
                getLogger().info("Mod-Erkennung: SignProbe aktiv (paketbasiert, experimentell).");
                return;
            }
        } catch (Throwable t) {
            getLogger().warning("SignProbe konnte nicht aktiviert werden (" + t + "). Es läuft ModProbe.");
            signProbe = null;
        }
        probe = new ModProbe(this);
        getServer().getPluginManager().registerEvents(probe, this);
        getLogger().info("Mod-Erkennung: ModProbe aktiv (SignProbe nicht verfügbar).");
    }

    private void loadSettings() {
        reloadConfig();
        blockedBrands = lower(getConfig().getStringList("blocked-brands"));
        blockedChannels = lower(getConfig().getStringList("blocked-channels"));
    }

    private static List<String> lower(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) out.add(s.toLowerCase(Locale.ROOT));
        return out;
    }

    // ------------------------------------------------------------------ Eingebettete Plugins

    /**
     * Kopiert Plugin-Jars, die beim Build unter resources/bundled/ eingebettet wurden, in den
     * plugins-Ordner. Vorhandene Plugins (gleicher Name oder gleiche Datei) bleiben unberührt.
     * Geladen werden sie erst nach einem Neustart.
     */
    private void installBundled() {
        if (!getConfig().getBoolean("bundled.install", true)) return;
        File pluginsDir = getDataFolder().getParentFile();
        if (pluginsDir == null) return;

        try (JarFile self = new JarFile(getFile())) {
            Enumeration<JarEntry> entries = self.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String path = entry.getName();
                if (entry.isDirectory() || !path.startsWith("bundled/") || !path.endsWith(".jar")) continue;
                String fileName = path.substring("bundled/".length());
                if (fileName.contains("/")) continue;

                String pluginName;
                try (InputStream in = self.getInputStream(entry)) {
                    pluginName = embeddedPluginName(in);
                }
                File target = new File(pluginsDir, fileName);
                boolean loaded = pluginName != null && Bukkit.getPluginManager().getPlugin(pluginName) != null;
                if (loaded || target.exists()) continue;

                try (InputStream in = self.getInputStream(entry)) {
                    Files.copy(in, target.toPath());
                }
                getLogger().warning("Eingebettetes Plugin installiert: " + fileName
                        + (pluginName != null ? " (" + pluginName + ")" : "")
                        + " -> Server neu starten, damit es geladen wird.");
            }
        } catch (IOException e) {
            getLogger().warning("Eingebettete Plugins konnten nicht installiert werden: " + e.getMessage());
        }
    }

    private String embeddedPluginName(InputStream in) {
        try (JarInputStream jis = new JarInputStream(in)) {
            JarEntry e;
            while ((e = jis.getNextJarEntry()) != null) {
                if (e.getName().equals("plugin.yml") || e.getName().equals("paper-plugin.yml")) {
                    YamlConfiguration y = YamlConfiguration.loadConfiguration(
                            new InputStreamReader(jis, StandardCharsets.UTF_8));
                    return y.getString("name");
                }
            }
        } catch (IOException ignored) {
            // Name nicht lesbar -> nur über den Dateinamen prüfen
        }
        return null;
    }

    // ------------------------------------------------------------------ Bypass

    /** Permission für die LuckPerms-Staff-Gruppe: wer sie hat, bekommt Bypass in CactusAC, Grim, MX und Anti-Xray. */
    public static final String STAFF_PERMISSION = "cactusac.staff";

    /** Zentrale Prüfung: für diese Spieler läuft kein Check, sie werden nie geflaggt. */
    public boolean isBypassed(Player p) {
        return fileBypass.containsKey(p.getUniqueId()) || isStaff(p);
    }

    /** cactusac.staff, oder (Config bypass.admins, Standard an) cactusac.admin: zählt als Staff. */
    private boolean isStaff(Player p) {
        if (p.hasPermission(STAFF_PERMISSION)) return true;
        return getConfig().getBoolean("bypass.admins", true) && p.hasPermission("cactusac.admin");
    }

    /** Gleicht die Exempt-Permissions (Grim, MX, Anti-Xray) mit dem aktuellen Bypass-Status ab. */
    private void syncBypassPermissions(Player p) {
        boolean should = isBypassed(p);
        boolean has = attachments.containsKey(p.getUniqueId());
        if (should && !has) giveBypassPermissions(p);
        else if (!should && has) removeBypassPermissions(p);
    }

    /** Ausgenommen von VL-basierten Auto-Kicks (z. B. ScaffoldCheck), aber NICHT von Checks/Alerts selbst. */
    public boolean isKickExempt(Player p) {
        return kickExempt.containsKey(p.getUniqueId());
    }

    private void loadKickExempt() {
        kickExempt.clear();
        File f = new File(getDataFolder(), "kickexempt.txt");
        try {
            if (!f.exists()) {
                getDataFolder().mkdirs();
                saveKickExempt();
                return;
            }
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                int h = line.indexOf('#');
                String id = (h >= 0 ? line.substring(0, h) : line).trim();
                String name = h >= 0 ? line.substring(h + 1).trim() : "";
                if (id.isEmpty()) continue;
                try {
                    kickExempt.put(UUID.fromString(id), name);
                } catch (IllegalArgumentException ex) {
                    getLogger().warning("Ungültige UUID in kickexempt.txt: " + id);
                }
            }
        } catch (IOException e) {
            getLogger().warning("kickexempt.txt konnte nicht gelesen werden: " + e.getMessage());
        }
    }

    private void saveKickExempt() {
        StringBuilder sb = new StringBuilder("# Eine UUID pro Zeile. Nach # darf ein Name stehen.\n"
                + "# Diese Spieler werden nie automatisch gekickt (z. B. Scaffold-VL), Alerts bleiben aber bestehen.\n");
        kickExempt.forEach((id, n) -> sb.append(id).append("  # ").append(n).append('\n'));
        try {
            getDataFolder().mkdirs();
            Files.writeString(new File(getDataFolder(), "kickexempt.txt").toPath(), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            getLogger().warning("kickexempt.txt konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    private void changeKickExempt(CommandSender sender, String input, boolean add) {
        UUID id = resolve(input);
        if (id == null) {
            reply(sender, "Spieler nicht gefunden. Online sein, schon mal gejoint, oder UUID angeben.");
            return;
        }
        Player online = Bukkit.getPlayer(id);
        String shown = online != null ? online.getName() : id.toString();
        if (add) {
            kickExempt.put(id, online != null ? online.getName() : input);
            saveKickExempt();
            reply(sender, "Von Auto-Kick ausgenommen: " + shown);
        } else {
            kickExempt.remove(id);
            saveKickExempt();
            reply(sender, "Auto-Kick-Ausnahme entfernt: " + shown);
        }
    }

    private void loadBypassFile() {
        File f = new File(getDataFolder(), "bypass.txt");
        fileBypass.clear();
        try {
            if (!f.exists()) {
                getDataFolder().mkdirs();
                saveBypassFile();
                return;
            }
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                int h = line.indexOf('#');
                String id = (h >= 0 ? line.substring(0, h) : line).trim();
                String name = h >= 0 ? line.substring(h + 1).trim() : "";
                if (id.isEmpty()) continue;
                try {
                    fileBypass.put(UUID.fromString(id), name);
                } catch (IllegalArgumentException ex) {
                    getLogger().warning("Ungültige UUID in bypass.txt: " + id);
                }
            }
        } catch (IOException e) {
            getLogger().warning("bypass.txt konnte nicht gelesen werden: " + e.getMessage());
        }
    }

    private void saveBypassFile() {
        StringBuilder sb = new StringBuilder("# Eine UUID pro Zeile. Nach # darf ein Name stehen.\n");
        fileBypass.forEach((id, n) -> sb.append(id).append("  # ").append(n).append('\n'));
        try {
            getDataFolder().mkdirs();
            Files.writeString(new File(getDataFolder(), "bypass.txt").toPath(), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            getLogger().warning("bypass.txt konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    private void giveBypassPermissions(Player p) {
        removeBypassPermissions(p);
        PermissionAttachment a = p.addAttachment(this);
        for (String perm : getConfig().getStringList("bypass.permissions")) {
            a.setPermission(perm, true);
        }
        attachments.put(p.getUniqueId(), a);
    }

    private void removeBypassPermissions(Player p) {
        PermissionAttachment a = attachments.remove(p.getUniqueId());
        if (a != null) {
            try {
                p.removeAttachment(a);
            } catch (IllegalArgumentException ignored) {
                // Attachment war schon weg
            }
        }
    }

    private UUID resolve(String input) {
        try {
            return UUID.fromString(input);
        } catch (IllegalArgumentException ignored) {
            // kein UUID-Format, dann als Name versuchen
        }
        Player online = Bukkit.getPlayerExact(input);
        if (online != null) return online.getUniqueId();
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(input);
        return cached == null ? null : cached.getUniqueId();
    }

    private void changeBypass(CommandSender sender, String input, boolean add) {
        UUID id = resolve(input);
        if (id == null) {
            reply(sender, "Spieler nicht gefunden. Online sein, schon mal gejoint, oder UUID angeben.");
            return;
        }
        Player online = Bukkit.getPlayer(id);
        String shown = online != null ? online.getName() : id.toString();
        if (add) {
            fileBypass.put(id, online != null ? online.getName() : input);
            saveBypassFile();
            if (online != null) giveBypassPermissions(online);
            reply(sender, "Bypass vergeben: " + shown);
        } else {
            fileBypass.remove(id);
            saveBypassFile();
            if (online != null) removeBypassPermissions(online);
            reply(sender, "Bypass entfernt: " + shown);
        }
    }

    // ------------------------------------------------------------------ Events

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (isBypassed(p)) giveBypassPermissions(p);
        // Server schickt beim Join selbst Op-Level 0: kurz danach unser Level nachschieben
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) syncOpLevel(p);
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        attachments.remove(e.getPlayer().getUniqueId());
        fakeOp.remove(e.getPlayer().getUniqueId());
        violations.remove(e.getPlayer().getUniqueId());
        brands.remove(e.getPlayer().getUniqueId());
        bedrockDevices.remove(e.getPlayer().getUniqueId());
    }

    /** Client-Brand (kommt kurz nach dem Join als Plugin-Message). */
    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        // Brand ist ein String mit VarInt-Längenpräfix; Steuerzeichen entfernen
        String brand = new String(message, StandardCharsets.UTF_8)
                .replaceAll("\\p{Cntrl}", "")
                .toLowerCase(Locale.ROOT);
        brands.put(player.getUniqueId(), brand);
        if (isBypassed(player)) return;
        for (String bad : blockedBrands) {
            if (brand.contains(bad)) {
                punishClient(player, "Brand: " + brand);
                return;
            }
        }
    }

    /** Kanäle, die der Client registriert (z. B. eigene Mod-Channels). */
    @EventHandler
    public void onRegister(PlayerRegisterChannelEvent e) {
        Player p = e.getPlayer();
        if (isBypassed(p)) return;
        String ch = e.getChannel().toLowerCase(Locale.ROOT);
        for (String bad : blockedChannels) {
            if (ch.contains(bad)) {
                punishClient(p, "Channel: " + ch);
                return;
            }
        }
    }

    /** Spectator ohne Erlaubnis: nur Alert, kein Kick. */
    @EventHandler
    public void onGameMode(PlayerGameModeChangeEvent e) {
        if (e.getNewGameMode() != GameMode.SPECTATOR) return;
        Player p = e.getPlayer();
        if (isBypassed(p) || p.hasPermission("cactusac.spectate") || godMode.isActive(p)) return;
        alert(p, "Spectator-Modus ohne Erlaubnis");
    }

    // ------------------------------------------------------------------ Alerts und Kicks

    /** Nur Meldung an Staff, kein Kick. */
    /**
     * Bedrock-Spieler über Geyser/Floodgate: Floodgate vergibt Bedrock-Spielern UUIDs mit den oberen
     * 64 Bit gleich 0. Bei Mojang-authentifizierten Java-Spielern (online-mode=true) ist das nicht
     * möglich, ein Java-Cheater kann sich so nicht als Bedrock-Spieler ausgeben. Bewusst NICHT über den
     * Namenspräfix erkannt, weil der sich bei Offline-Servern fälschen ließe. Setzt Floodgate voraus;
     * Geyser ohne Floodgate hat keine solche UUID-Konvention, dann wird niemand als Bedrock erkannt.
     */
    public boolean isBedrock(Player p) {
        return p.getUniqueId().getMostSignificantBits() == 0L;
    }

    /** Bedrock-Spieler, für die die angepassten (lockereren) Regeln gelten. Abschaltbar zum Vergleichen. */
    /**
     * Gelockerte Regeln gelten nur für Bedrock-Spieler mit Touch- oder Controller-Eingabe (oder Mobil-/Konsolen-
     * Gerät). Bedrock-Spieler am PC mit Tastatur und Maus haben dieselbe Eingabe wie Java-Spieler und bekommen
     * die strengen Java-Regeln. Achtung: Geräteart und Eingabeart meldet der Client selbst, ein Cheat-Client
     * könnte sie fälschen und sich so die lockeren Regeln erschleichen.
     */
    public boolean isBedrockRelaxed(Player p) {
        if (!isBedrock(p) || !getConfig().getBoolean("bedrock.relaxed-checks", true)) return false;
        String[] dev = bedrockDevice(p);
        String os = dev[0];
        String input = dev[1];
        if (input.contains("TOUCH") || input.contains("CONTROLLER") || input.contains("VR")) return true;
        if (input.contains("KEYBOARD") || input.contains("MOUSE")) return false;
        // Eingabeart unbekannt: nach Betriebssystem entscheiden, sonst nach Config
        if (os.contains("ANDROID") || os.contains("IOS") || os.contains("GOOGLE") || os.contains("AMAZON")
                || os.contains("XBOX") || os.contains("PS4") || os.contains("PS5") || os.equals("NX")) return true;
        return getConfig().getBoolean("bedrock.unknown-device-relaxed", false);
    }

    /**
     * {Betriebssystem, Eingabeart} in Großbuchstaben aus der Floodgate-API (per Reflection, damit Floodgate
     * keine Pflicht ist). {"UNKNOWN","UNKNOWN"}, wenn Floodgate fehlt oder die Abfrage scheitert. Nur
     * erfolgreiche Abfragen werden gemerkt.
     */
    String[] bedrockDevice(Player p) {
        String[] cached = bedrockDevices.get(p.getUniqueId());
        if (cached != null) return cached;
        String os = "UNKNOWN";
        String input = "UNKNOWN";
        try {
            Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Class<?> playerClass = Class.forName("org.geysermc.floodgate.api.player.FloodgatePlayer");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            Object fp = apiClass.getMethod("getPlayer", UUID.class).invoke(api, p.getUniqueId());
            if (fp != null) {
                Object o = playerClass.getMethod("getDeviceOs").invoke(fp);
                Object i = playerClass.getMethod("getInputMode").invoke(fp);
                if (o != null) os = (o instanceof Enum<?> e ? e.name() : o.toString()).toUpperCase(Locale.ROOT);
                if (i != null) input = (i instanceof Enum<?> e ? e.name() : i.toString()).toUpperCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
            // Floodgate nicht vorhanden oder API weicht ab: Gerät bleibt unbekannt
        }
        String[] result = {os, input};
        if (!os.equals("UNKNOWN") || !input.equals("UNKNOWN")) bedrockDevices.put(p.getUniqueId(), result);
        return result;
    }

    public void alert(Player p, String reason) {
        ac.grim.grimac.utils.FlagLog.add(p.getUniqueId(), reason.split(":")[0], reason);
        String tag = "";
        if (isBedrock(p)) {
            String[] dev = bedrockDevice(p);
            tag = " [Bedrock " + dev[0] + "/" + dev[1] + "]";
        }
        getLogger().warning(p.getName() + tag + ": " + reason);
        Component msg = Component.text("[CactusAC] ", NamedTextColor.GREEN)
                .append(Component.text(p.getName() + tag + ": " + reason, NamedTextColor.WHITE));
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("cactusac.alerts") && !mutedStaff.contains(staff.getUniqueId())) {
                staff.sendMessage(msg);
            }
        }
    }

    GodMode godMode() {
        return godMode;
    }

    /** Verstoß melden: Alert an Staff, ab "kick-vl" Kick. Bypass-Spieler werden ignoriert. */
    public void flag(Player p, String check, double weight, String detail) {
        if (isBypassed(p)) return;
        // Combat: nur Flag und Ghost Hit, keine Kick-VL
        if (check.startsWith("KillAura") || check.equals("Reach")) {
            combatFlag(p, check);
            alert(p, check + ": " + detail);
            return;
        }
        double vl = violations.merge(p.getUniqueId(), weight, Double::sum);

        String key = p.getUniqueId() + check;
        long nowMs = System.currentTimeMillis();
        Long last = lastAlert.get(key);
        if (last == null || nowMs - last > 2000) {
            lastAlert.put(key, nowMs);
            alert(p, check + ": " + detail + " (VL " + String.format(Locale.ROOT, "%.1f", vl) + ")");
        }
        if (vl >= getConfig().getDouble("kick-vl", 10.0)) {
            violations.remove(p.getUniqueId());
            punish(p, check + " sicher erkannt");
        }
    }

    /** Punkte ins Combat-Konto; die Meldung an Staff kommt von GhostHit. */
    void combatFlag(Player p, String check) {
        if (isBypassed(p)) return;
        ac.grim.grimac.utils.CombatScore.add(p.getUniqueId(), check, false);
    }

    private void decayViolations() {
        double decay = getConfig().getDouble("vl-decay", 0.5);
        violations.replaceAll((id, v) -> v - decay);
        violations.values().removeIf(v -> v <= 0);
        long nowMs = System.currentTimeMillis();
        lastAlert.values().removeIf(t -> nowMs - t > 60_000);
    }

    /** Sicher erkannt (Grim/MX per Konsolenbefehl): Standard-Meldung. */
    public void punish(Player p, String reason) {
        punish(p, reason, getConfig().getString("kick-message", "Hacking is forbidden on this server"));
    }

    /** Verbotener Client erkannt (Meteor, LiquidBounce): eigene Meldung. */
    public void punishClient(Player p, String reason) {
        punish(p, reason, getConfig().getString("client-kick-message", "No hacked clients are allowed"));
    }

    void punish(Player p, String reason, String message) {
        if (isBypassed(p)) return;
        alert(p, reason + " -> Kick");
        Component screen = KickScreen.build(this, getConfig().getString("kicked-by", "Kicked by CactusAC"), message, reason);
        Bukkit.getScheduler().runTask(this, () -> {
            if (p.isOnline()) p.kick(screen);
        });
    }

    void reply(CommandSender s, String text) {
        s.sendMessage(Component.text("[CactusAC] ", NamedTextColor.GREEN)
                .append(Component.text(text, NamedTextColor.WHITE)));
    }

    // ------------------------------------------------------------------ Commands
    // Ein Befehl: /cactusac (Aliase: /ac, /cac) mit Unterbefehlen. Grim und MX laufen über
    // /ac grim ... und /ac mx ... durch denselben Einstieg.

    private static final List<String> SUBS = List.of(
            "help", "status", "info", "vl", "alerts", "bypass", "kickexempt", "godmode", "kick", "probe", "antixray", "limiter", "reload", "grim", "mx");

    private boolean canManageBypass(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender.hasPermission("cactusac.bypass");
    }

    private boolean isAdmin(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender.hasPermission("cactusac.admin");
    }

    /** Mindestens ein CactusAC-Recht (oder Konsole), sonst gibt es nicht einmal die Hilfe. */
    private boolean hasAnyAccess(CommandSender s) {
        return s instanceof ConsoleCommandSender
                || s.hasPermission("cactusac.admin") || s.hasPermission("cactusac.bypass")
                || s.hasPermission("cactusac.godmode") || s.hasPermission("cactusac.alerts");
    }

    /** Unterbefehle, die dieser Absender tatsächlich nutzen darf (für Tab-Completion). */
    private List<String> allowedSubs(CommandSender s) {
        List<String> out = new ArrayList<>();
        if (!hasAnyAccess(s)) return out;
        out.add("help");
        if (s instanceof ConsoleCommandSender || s.hasPermission("cactusac.alerts")) out.add("alerts");
        if (canManageBypass(s)) out.add("bypass");
        if (s.hasPermission("cactusac.godmode")) out.add("godmode");
        if (isAdmin(s)) out.addAll(List.of("status", "info", "vl", "kick", "probe", "antixray", "roomcull", "limiter", "kickexempt", "reload", "grim", "mx"));
        return out;
    }

    private void deny(CommandSender s) {
        s.sendMessage(Component.text("Keine Berechtigung.", NamedTextColor.RED));
    }

    private void adminOnly(CommandSender sender, Runnable action) {
        if (!isAdmin(sender)) {
            deny(sender);
            return;
        }
        action.run();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("cactusac")) return false;
        if (!hasAnyAccess(sender)) {
            deny(sender);
            return true;
        }

        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "help";
        String[] rest = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];

        switch (sub) {
            case "alerts" -> cmdAlerts(sender);
            case "bypass" -> cmdBypass(sender, rest);
            case "godmode" -> cmdGodmode(sender, rest);
            case "kickexempt" -> cmdKickExempt(sender, rest);
            case "status" -> adminOnly(sender, () -> cmdStatus(sender));
            case "info" -> adminOnly(sender, () -> cmdInfo(sender, rest));
            case "vl" -> adminOnly(sender, () -> cmdVl(sender, rest));
            case "kick" -> adminOnly(sender, () -> cmdKick(sender, rest));
            case "probe" -> adminOnly(sender, () -> cmdProbe(sender, rest));
            case "antixray" -> adminOnly(sender, () -> cmdAntiXray(sender));
            case "roomcull" -> adminOnly(sender, () -> {
                if (roomCull == null) reply(sender, "Raum-Culling ist nicht gestartet (ProtocolLib fehlt oder Fehler beim Start, siehe Serverlog).");
                else roomCull.command(sender, rest);
            });
            case "limiter" -> adminOnly(sender, () -> {
                if (limiter == null) reply(sender, "Paket-Limiter ist nicht gestartet (Grim-Engine läuft nicht, siehe Serverlog).");
                else limiter.command(sender, rest);
            });
            case "reload" -> adminOnly(sender, () -> cmdReload(sender));
            case "grim", "mx" -> adminOnly(sender, () -> passthrough(sender, sub, rest));
            default -> sendHelp(sender);
        }
        return true;
    }

    private void sendHelp(CommandSender s) {
        reply(s, "Befehle (/cactusac, Aliase /ac und /cac):");
        s.sendMessage("  /ac status | info <spieler> | vl <spieler> [reset] | alerts");
        s.sendMessage("  /ac bypass add|remove <name|uuid> | bypass list");
        s.sendMessage("  F3+N im Client: Godmode-Spectator bzw. Noclip (falls godmode.f3-spectator an ist)");
        s.sendMessage("  /ac godmode (Geist) | godmode noclip | godmode spectator | godmode vein <erz> [größe] | godmode clear");
        s.sendMessage("  /ac kick <spieler> [grund] | probe <spieler> | antixray | reload");
        s.sendMessage("  /ac roomcull [status|on|off|reload]  (Raum-Culling gegen Freecam)");
        s.sendMessage("  /ac limiter [status|on|off|reload]  (Paket-Limiter, Standard an, max 27 Bewegungspakete/s)");
        s.sendMessage("  /ac kickexempt add|remove <name|uuid> | kickexempt list");
        s.sendMessage("  /ac grim <befehl>  (alerts, brands, debug, dump, history, list, log, perf, profile,");
        s.sendMessage("                      reload, sendalert, spectate, stopspectating, verbose, version)");
        s.sendMessage("  /ac mx <befehl>    (activity, alert, broadcast, debug, info, log, ml, punish, reload, stats)");
    }

    private void cmdAlerts(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            reply(sender, "Nur für Spieler.");
            return;
        }
        if (!p.hasPermission("cactusac.alerts")) {
            deny(sender);
            return;
        }
        boolean nowMuted = mutedStaff.add(p.getUniqueId());
        if (!nowMuted) mutedStaff.remove(p.getUniqueId());
        reply(sender, "CactusAC-Alerts: " + (nowMuted ? "aus" : "an")
                + " (Grim und MX schaltest du mit /ac grim alerts bzw. /ac mx alert)");
    }

    private void cmdBypass(CommandSender sender, String[] rest) {
        if (!canManageBypass(sender)) {
            deny(sender);
            return;
        }
        String sub = rest.length > 0 ? rest[0].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("list")) {
            reply(sender, "Bypass-Einträge: " + fileBypass.size());
            fileBypass.forEach((id, n) -> sender.sendMessage(id + "  " + n));
            sender.sendMessage("Zusätzlich: jeder mit " + STAFF_PERMISSION + " (z. B. LuckPerms-Gruppe)"
                    + (getConfig().getBoolean("bypass.admins", true) ? " oder cactusac.admin" : ""));
        } else if (sub.equals("add") && rest.length == 2) {
            changeBypass(sender, rest[1], true);
        } else if ((sub.equals("delete") || sub.equals("remove")) && rest.length == 2) {
            changeBypass(sender, rest[1], false);
        } else {
            reply(sender, "/ac bypass add <name|uuid> | delete <name|uuid> | list");
        }
    }

    private static String onOff(boolean b) {
        return b ? "an" : "aus";
    }

    private static String pluginState(String name) {
        return Bukkit.getPluginManager().isPluginEnabled(name) ? "aktiv" : "nicht geladen";
    }

    private void cmdStatus(CommandSender sender) {
        reply(sender, "Speed: " + onOff(getConfig().getBoolean("speed.enabled", true))
                + " | Kampf: " + onOff(getConfig().getBoolean("combat.enabled", true))
                + " | Mod-Probe: " + onOff(getConfig().getBoolean("probe.enabled", true)));
        reply(sender, limiter != null ? limiter.statusLine() : "Paket-Limiter: nicht verfügbar (Engine aus)");
        reply(sender, "Grim-Engine: " + (engineRunning() ? "läuft" : "aus")
                + " | an Grim abgegeben: " + (engineRunning() && !getConfig().getStringList("engine.replaces").isEmpty()
                ? String.join(", ", getConfig().getStringList("engine.replaces")) : "nichts"));
        sender.sendMessage("Bypass-Einträge: " + fileBypass.size() + " | Spieler mit VL: " + violations.size());
        sender.sendMessage("Grim: " + pluginState("GrimAC") + " | MX: " + pluginState("MX")
                + " | ProtocolLib: " + pluginState("ProtocolLib"));
    }

    private void cmdInfo(CommandSender sender, String[] rest) {
        Player t = rest.length == 1 ? Bukkit.getPlayerExact(rest[0]) : null;
        if (t == null) {
            reply(sender, "/ac info <spieler> (muss online sein)");
            return;
        }
        String[] dev = bedrockDevice(t);
        reply(sender, "Info: " + t.getName() + (isBedrock(t)
                ? " (Bedrock über Geyser: " + dev[0] + ", " + dev[1] + ", " + (isBedrockRelaxed(t) ? "gelockerte" : "strenge") + " Regeln)"
                : " (Java)"));
        sender.sendMessage("Ping: " + t.getPing() + " ms | Modus: " + t.getGameMode());
        sender.sendMessage("Client: " + brands.getOrDefault(t.getUniqueId(), "unbekannt"));
        sender.sendMessage("Bypass: " + (!isBypassed(t) ? "nein"
                : fileBypass.containsKey(t.getUniqueId()) ? "ja (bypass.txt)"
                : t.hasPermission(STAFF_PERMISSION) ? "ja (" + STAFF_PERMISSION + ")" : "ja (cactusac.admin)")
                + " | VL: " + String.format(Locale.ROOT, "%.1f", violations.getOrDefault(t.getUniqueId(), 0.0)));
    }

    private void cmdVl(CommandSender sender, String[] rest) {
        Player t = rest.length >= 1 ? Bukkit.getPlayerExact(rest[0]) : null;
        if (t == null) {
            reply(sender, "/ac vl <spieler> [reset]");
            return;
        }
        if (rest.length == 2 && rest[1].equalsIgnoreCase("reset")) {
            violations.remove(t.getUniqueId());
            reply(sender, "VL von " + t.getName() + " zurückgesetzt.");
            return;
        }
        reply(sender, t.getName() + ": VL " + String.format(Locale.ROOT, "%.1f",
                violations.getOrDefault(t.getUniqueId(), 0.0)));
    }

    private void cmdKick(CommandSender sender, String[] rest) {
        Player target = rest.length >= 1 ? Bukkit.getPlayerExact(rest[0]) : null;
        if (target == null) {
            reply(sender, "/ac kick <spieler> [grund]  (Grund wählt das Kick-Theme, z. B. wurst; Bypass-Spieler werden nicht gekickt)");
            return;
        }
        String why = rest.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(rest, 1, rest.length)) : "sicher erkannt (extern)";
        punish(target, why);
    }

    private void cmdProbe(CommandSender sender, String[] rest) {
        Player target = rest.length == 1 ? Bukkit.getPlayerExact(rest[0]) : null;
        if (target == null) {
            reply(sender, "/ac probe <spieler> (muss online sein)");
            return;
        }
        if (signProbe != null) signProbe.start(target, sender);
        else probe.start(target, sender);
        reply(sender, "Probe gestartet, Ergebnis folgt.");
    }

    /**
     * Schreibt plugins/CactusAC/antixray-ores.yml mit ALLEN Erz-Blöcken dieser Server-Version,
     * getrennt nach Overworld und Nether, fertig für paper-world-defaults.yml bzw. die Nether-Welt.
     */
    private void cmdAntiXray(CommandSender sender) {
        List<String> overworld = new ArrayList<>();
        List<String> nether = new ArrayList<>();
        for (Material m : Material.values()) {
            if (m.isLegacy() || !m.isBlock()) continue;
            String n = m.name().toLowerCase(Locale.ROOT);
            if (!n.endsWith("_ore")) continue;
            if (n.contains("nether")) nether.add(n);
            else overworld.add(n);
        }
        nether.add("ancient_debris");

        // Engine-Mode 1: versteckte Erze werden nur zu Stone / Deepslate / Netherrack, keine Fake-Erze
        YamlConfiguration y = new YamlConfiguration();
        y.set("overworld.engine-mode", 1);
        y.set("overworld.hidden-blocks", overworld);
        y.set("nether.engine-mode", 1);
        y.set("nether.hidden-blocks", nether);
        try {
            getDataFolder().mkdirs();
            y.save(new File(getDataFolder(), "antixray-ores.yml"));
            reply(sender, "antixray-ores.yml geschrieben: " + overworld.size() + " Overworld-Erze, "
                    + nether.size() + " Nether-Erze (inkl. Ancient Debris).");
        } catch (IOException e) {
            reply(sender, "Speichern fehlgeschlagen: " + e.getMessage());
        }
    }

    private void cmdKickExempt(CommandSender sender, String[] rest) {
        if (!isAdmin(sender)) {
            deny(sender);
            return;
        }
        String sub = rest.length > 0 ? rest[0].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("list")) {
            reply(sender, "Auto-Kick-Ausnahmen: " + kickExempt.size());
            kickExempt.forEach((id, n) -> sender.sendMessage(id + "  " + n));
        } else if (sub.equals("add") && rest.length == 2) {
            changeKickExempt(sender, rest[1], true);
        } else if ((sub.equals("remove") || sub.equals("delete")) && rest.length == 2) {
            changeKickExempt(sender, rest[1], false);
        } else {
            reply(sender, "/ac kickexempt add <name|uuid> | remove <name|uuid> | list");
        }
    }

    private void cmdGodmode(CommandSender sender, String[] rest) {
        if (!(sender instanceof Player p)) {
            reply(sender, "Nur für Spieler.");
            return;
        }
        if (!p.hasPermission("cactusac.godmode")) {
            deny(sender);
            return;
        }
        String sub = rest.length > 0 ? rest[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "" -> godMode.toggle(p, false);
            case "spectator" -> godMode.toggle(p, true);
            case "noclip", "fly" -> godMode.toggleNoclip(p);
            case "vein" -> {
                if (rest.length < 2) {
                    reply(sender, "/ac godmode vein <erz> [größe]");
                    return;
                }
                int size = 6;
                if (rest.length >= 3) {
                    try {
                        size = Integer.parseInt(rest[2]);
                    } catch (NumberFormatException ex) {
                        reply(sender, "Größe muss eine Zahl sein.");
                        return;
                    }
                }
                godMode.vein(p, rest[1], size);
            }
            case "clear" -> godMode.clear(sender);
            default -> reply(sender, "/ac godmode | noclip | spectator | vein <erz> [größe] | clear");
        }
    }

    private void cmdReload(CommandSender sender) {
        loadSettings();
        if (roomCull != null) roomCull.loadConfig();
        if (limiter != null) limiter.loadConfig();
        loadBypassFile();
        loadKickExempt();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isBypassed(p)) giveBypassPermissions(p);
            else removeBypassPermissions(p);
        }
        reply(sender, "Config, bypass.txt und kickexempt.txt neu geladen. (Grim: /ac grim reload, MX: /ac mx reload)");
    }

    /** Reicht einen Befehl an Grim bzw. MX weiter, mit den Rechten des Absenders. */
    private void passthrough(CommandSender sender, String root, String[] rest) {
        if (Bukkit.getCommandMap().getCommand(root) == null) {
            reply(sender, root + " ist nicht installiert oder nicht geladen.");
            return;
        }
        if (rest.length == 0) {
            reply(sender, "/ac " + root + " <befehl>");
            return;
        }
        Bukkit.dispatchCommand(sender, root + " " + String.join(" ", rest));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equalsIgnoreCase("cactusac")) return out;
        String prefix = args.length > 0 ? args[args.length - 1].toLowerCase(Locale.ROOT) : "";

        if (args.length == 1) {
            out.addAll(allowedSubs(sender));
        } else {
            String sub = args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "bypass" -> {
                    if (!canManageBypass(sender)) return out;
                    if (args.length == 2) out.addAll(List.of("add", "delete", "list"));
                    else if (args.length == 3 && !args[1].equalsIgnoreCase("list")) addOnline(out);
                }
                case "info", "kick", "probe" -> {
                    if (args.length == 2) addOnline(out);
                }
                case "vl" -> {
                    if (args.length == 2) addOnline(out);
                    else if (args.length == 3) out.add("reset");
                }
                case "roomcull" -> {
                    if (isAdmin(sender) && args.length == 2) out.addAll(List.of("status", "on", "off", "reload"));
                }
                case "limiter" -> {
                    if (isAdmin(sender) && args.length == 2) out.addAll(List.of("status", "on", "off", "reload"));
                }
                case "kickexempt" -> {
                    if (!isAdmin(sender)) return out;
                    if (args.length == 2) out.addAll(List.of("add", "remove", "list"));
                    else if (args.length == 3 && !args[1].equalsIgnoreCase("list")) addOnline(out);
                }
                case "godmode" -> {
                    if (!sender.hasPermission("cactusac.godmode")) return out;
                    if (args.length == 2) {
                        out.addAll(List.of("noclip", "spectator", "vein", "clear"));
                    } else if (args.length == 3 && args[1].equalsIgnoreCase("vein")) {
                        out.addAll(List.of("coal", "iron", "copper", "gold", "redstone", "lapis",
                                "diamond", "emerald", "quartz", "nether_gold", "ancient_debris"));
                    } else if (args.length == 4 && args[1].equalsIgnoreCase("vein")) {
                        out.addAll(List.of("4", "8", "12", "16"));
                    }
                }
                case "grim", "mx" -> {
                    if (!isAdmin(sender)) return out;
                    Command target = Bukkit.getCommandMap().getCommand(sub);
                    if (target != null) {
                        List<String> sug = target.tabComplete(sender, sub, Arrays.copyOfRange(args, 1, args.length));
                        if (sug != null) out.addAll(sug);
                    }
                }
                default -> { }
            }
        }
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }

    private void addOnline(List<String> out) {
        for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
    }
}
