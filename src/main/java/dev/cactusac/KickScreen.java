package dev.cactusac;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Baut den Kick-Bildschirm: Pixel-Art aus eingefärbten Vollblock-Zeichen (aus der config.yml), eine zufällige
 * lustige Überschrift, "kicked-by" und der Grund. Alles konfigurierbar unter "kick-screen:".
 * Der interne Kick-Grund (reasonKey: Brand, Kanal, Probe-Name) wird NIE angezeigt, er wählt nur Themes aus. Angezeigt wird
 * entweder die allgemeine Meldung oder "Reason: <Client>" aus dem "reason"-Feld der passenden Themes (nennt den Client,
 * nie die Erkennungsmethode). Passen mehrere Themes, stehen alle Client-Namen in der Zeile.
 * Themes: Unter "kick-screen.themes" kann je Erkennung ein eigenes Bild und eigene Sprüche stehen. Ein Theme gilt, wenn
 * einer seiner "match"-Begriffe (Kleinschreibung) im Kick-Grund vorkommt, z. B. "wurst" in "Mod erkannt: wurst".
 * Fehlt im Theme "art", "palette" oder "headlines", gelten die Standardwerte von "kick-screen".
 *
 * Hinweis: Wie genau der Client die Blockzeichen zeichnet (Breite, Zeilenabstand), hängt von Schrift und GUI-Skalierung
 * ab; das Bild ist ungeprüft am echten Client. Bei kleinem Fenster/hoher Skalierung kann es abgeschnitten werden,
 * dann Zeilen aus "art" kürzen oder "enabled: false".
 */
final class KickScreen {

    private static final String BLOCK = "█";

    private KickScreen() { }

    static Component build(CactusAC plugin, String kickedBy, String message, String reasonKey) {
        String reasonText = reasonKey == null ? "" : reasonKey.toLowerCase(java.util.Locale.ROOT);
        Component generic = Component.text(kickedBy, NamedTextColor.RED)
                .append(Component.newline())
                .append(Component.text(message, NamedTextColor.GRAY));
        ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("kick-screen");
        if (cfg == null || !cfg.getBoolean("enabled", true)) return generic;

        try {
            List<ConfigurationSection> matched = cfg.getBoolean("themes-enabled", true)
                    ? findThemes(cfg, reasonText) : List.of();
            ConfigurationSection theme = matched.isEmpty() ? null : matched.get(0);

            // Grund-Zeile: "Reason: <Client>" aus den passenden Themes, sonst die allgemeine Meldung
            List<String> names = new ArrayList<>();
            for (ConfigurationSection t : matched) {
                String r = t.getString("reason");
                if (r != null && !r.isBlank() && !names.contains(r.trim())) names.add(r.trim());
            }
            Component footer = generic;
            if (!names.isEmpty()) {
                String label = cfg.getString("reason-label", "Reason:");
                footer = Component.text(kickedBy, NamedTextColor.RED)
                        .append(Component.newline())
                        .append(Component.text(label + " " + String.join(", ", names), NamedTextColor.GRAY));
            }

            List<String> art = cfg.getStringList("art");
            List<String> heads = cfg.getStringList("headlines");
            ConfigurationSection pal = cfg.getConfigurationSection("palette");
            ConfigurationSection themePal = null;
            if (theme != null) {
                if (!theme.getStringList("art").isEmpty()) art = theme.getStringList("art");
                if (!theme.getStringList("headlines").isEmpty()) heads = theme.getStringList("headlines");
                themePal = theme.getConfigurationSection("palette");
            }
            if (art.isEmpty() || (pal == null && themePal == null)) return footer;

            Component out = Component.empty();
            for (String row : art) {
                out = out.append(renderRow(row, themePal, pal)).append(Component.newline());
            }
            if (!heads.isEmpty()) {
                String h = heads.get(ThreadLocalRandom.current().nextInt(heads.size()));
                out = out.append(Component.newline()).append(Component.text(h, NamedTextColor.YELLOW)).append(Component.newline());
            }
            return out.append(Component.newline()).append(footer);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("kick-screen: Fehler in der Konfiguration (" + e.getMessage() + "), nutze einfachen Kick-Screen.");
            return generic;
        }
    }

    /** Alle Themes, deren "match"-Begriff im Grund vorkommt, in Config-Reihenfolge. */
    private static List<ConfigurationSection> findThemes(ConfigurationSection cfg, String reasonLower) {
        List<ConfigurationSection> out = new ArrayList<>();
        ConfigurationSection themes = cfg.getConfigurationSection("themes");
        if (themes == null || reasonLower.isEmpty()) return out;
        for (String name : themes.getKeys(false)) {
            ConfigurationSection t = themes.getConfigurationSection(name);
            if (t == null) continue;
            for (String m : t.getStringList("match")) {
                if (!m.isBlank() && reasonLower.contains(m.toLowerCase(java.util.Locale.ROOT).trim())) {
                    out.add(t);
                    break;
                }
            }
        }
        return out;
    }

    /** Gleichfarbige Zeichen werden zu einer Komponente zusammengefasst. */
    private static Component renderRow(String row, ConfigurationSection themePalette, ConfigurationSection palette) {
        List<Component> parts = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        TextColor runColor = null;
        for (int i = 0; i < row.length(); i++) {
            TextColor c = color(themePalette, palette, row.charAt(i));
            if (runColor != null && !c.equals(runColor)) {
                parts.add(Component.text(run.toString(), runColor));
                run.setLength(0);
            }
            runColor = c;
            run.append(BLOCK);
        }
        if (run.length() > 0 && runColor != null) parts.add(Component.text(run.toString(), runColor));
        return Component.join(net.kyori.adventure.text.JoinConfiguration.noSeparators(), parts);
    }

    private static TextColor color(ConfigurationSection themePalette, ConfigurationSection palette, char key) {
        String k = String.valueOf(key);
        for (ConfigurationSection src : new ConfigurationSection[] {themePalette, palette}) {
            if (src == null) continue;
            String hex = src.getString(k);
            if (hex != null) {
                TextColor c = TextColor.fromHexString(hex.trim());
                if (c != null) return c;
            }
        }
        return NamedTextColor.DARK_GRAY;
    }
}
