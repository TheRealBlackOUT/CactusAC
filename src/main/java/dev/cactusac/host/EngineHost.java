package dev.cactusac.host;

import ac.grim.grimac.platform.bukkit.sender.BukkitSenderFactory;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Statischer Zugriff auf das Host-Plugin (CactusAC) fuer den uebernommenen Grim-Bukkit-Kleber. In Grim war das
 * GrimACBukkitLoaderPlugin.LOADER (die Plugin-Klasse selbst); hier ist CactusAC das JavaPlugin, der Rest laeuft ueber
 * {@link EngineLoader}.
 */
public final class EngineHost {

    private static JavaPlugin plugin;
    private static EngineLoader loader;

    private EngineHost() { }

    static void init(JavaPlugin host, EngineLoader l) {
        plugin = host;
        loader = l;
    }

    public static JavaPlugin plugin() {
        return plugin;
    }

    public static BukkitSenderFactory senderFactory() {
        return loader.getBukkitSenderFactory();
    }

    public static EngineLoader loader() {
        return loader;
    }
}
