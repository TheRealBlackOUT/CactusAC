package dev.cactusac;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Einfache Checks gegen offensichtliche Movement-Cheats: Step, Jesus, Wasser-Speed, Spider und Paket-Crits.
 * (NoFall, Blink und Timer stecken jetzt in PacketMovementChecks.)
 *
 * Die Schwellenwerte und Ideen stammen aus den Regeln von LinoAC (MIT, Copyright (c) 2026 Lino): step-a,
 * jesus-a/c/e, wallclimb-a, criticals-a/b. Der Code ist neu geschrieben (LinoAC haengt an einem
 * eigenen Messwert-Sammler), siehe NOTICE.md. Es ist eine einfache Bukkit-Variante ohne Prediction-Engine:
 * deshalb sind die Grenzen bewusst grosszuegig, und standardmaessig wird nur gewarnt (movement.alert-only).
 */
final class MovementChecks implements Listener {

    private static final class S {
        Location last;
        Location safe;
        boolean lastGround;
        int groundStreak;
        int stepStrikes;
        int spoofB;
        int jesusFlat;
        int spiderStreak;
        int critStrikes;
        long exemptUntil;
        long teleportUntil;
        long critResetAt;
        boolean ownTeleport;
        final double[] water = new double[5];
        int waterIdx;
        int waterFilled;
        final Map<String, Long> lastAlert = new HashMap<>();

        void resetCounters() {
            stepStrikes = 0;
            spoofB = 0;
            jesusFlat = 0;
            spiderStreak = 0;
            waterFilled = 0;
            waterIdx = 0;
        }
    }

    private final CactusAC plugin;
    private final Map<UUID, S> states = new HashMap<>();
    private long now;

    MovementChecks(CactusAC plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private S state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> new S());
    }

    // ------------------------------------------------------------------ Meldung

    /** Warnt nur (movement.alert-only: true) oder zaehlt auf die VL (false). Hauptthread. */
    void report(Player p, String check, double weight, String detail) {
        if (plugin.isBypassed(p)) return;
        if (plugin.getConfig().getBoolean("movement.alert-only", true)) {
            S s = state(p);
            long ms = System.currentTimeMillis();
            Long last = s.lastAlert.get(check);
            if (last != null && ms - last < 2000) return;
            s.lastAlert.put(check, ms);
            plugin.alert(p, check + ": " + detail + " [nur Alert]");
        } else {
            plugin.flag(p, check, weight, detail);
        }
    }

    private boolean on(String key) {
        return plugin.getConfig().getBoolean("movement." + key + ".enabled", true) && !plugin.handedToGrim(key);
    }

    private double weight(String key, double def) {
        return plugin.getConfig().getDouble("movement." + key + ".weight", def);
    }

    // ------------------------------------------------------------------ Takt

    private void tick() {
        now++;
        FileConfiguration cfg = plugin.getConfig();
        boolean step = on("step"), jesus = on("jesus"), spider = on("spider");
        boolean skipBedrock = cfg.getBoolean("movement.skip-bedrock", true);
        for (Player p : Bukkit.getOnlinePlayers()) {
            S s = state(p);
            Location cur = p.getLocation();
            Location prev = s.last;
            boolean ground = p.isOnGround();
            s.last = cur;
            if (prev == null || prev.getWorld() != cur.getWorld()) {
                s.lastGround = ground;
                s.groundStreak = ground ? 1 : 0;
                s.resetCounters();
                continue;
            }
            double dx = cur.getX() - prev.getX();
            double dy = cur.getY() - prev.getY();
            double dz = cur.getZ() - prev.getZ();
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            boolean wasGround = s.lastGround;
            s.lastGround = ground;
            s.groundStreak = ground ? s.groundStreak + 1 : 0;

            if (plugin.isBypassed(p) || exempt(p, s) || skipBedrock && plugin.isBedrockRelaxed(p)) {
                s.resetCounters();
                if (ground) s.safe = cur.clone();
                continue;
            }
            if (!cur.getWorld().isChunkLoaded(cur.getBlockX() >> 4, cur.getBlockZ() >> 4)) continue;

            if (bounceNear(cur)) s.exemptUntil = now + 60;   // Schleimblock-/Bett-Spruenge steigen lange
            boolean flagged = false;
            if (step) flagged = checkStep(p, s, prev, wasGround, ground, dy);
            if (!flagged && jesus) flagged = checkJesus(p, s, cur, ground, dy, horizontal);
            if (!flagged && spider) flagged = checkSpider(p, s, cur, ground, dy);
            if (!flagged && ground && s.groundStreak >= 2) s.safe = cur.clone();
        }
    }

    private boolean exempt(Player p, S s) {
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return true;
        if (p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isRiptiding() || p.isInsideVehicle()
                || p.isDead() || p.isSleeping()) {
            s.exemptUntil = now + 20;
            return true;
        }
        if (p.hasPotionEffect(PotionEffectType.LEVITATION)) {
            s.exemptUntil = now + 20;
            return true;
        }
        return now < s.exemptUntil || now < s.teleportUntil;
    }

    private void setback(Player p, S s, Location cur) {
        if (!plugin.getConfig().getBoolean("movement.setback", true) || s.safe == null
                || s.safe.getWorld() != cur.getWorld()) return;
        Location back = s.safe.clone();
        back.setYaw(cur.getYaw());
        back.setPitch(cur.getPitch());
        s.ownTeleport = true;
        p.teleport(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
        s.ownTeleport = false;
        s.last = back;
        s.resetCounters();
    }

    // ------------------------------------------------------------------ Step (LinoAC step-a)

    private boolean checkStep(Player p, S s, Location prev, boolean wasGround, boolean ground, double dy) {
        if (!wasGround || !ground) {
            s.stepStrikes = 0;
            return false;
        }
        AttributeInstance a = p.getAttribute(Attribute.STEP_HEIGHT);
        double height = a != null ? a.getValue() : 0.6;
        double limit = height + plugin.getConfig().getDouble("movement.step.tolerance", 0.1);
        if (dy <= limit) {
            s.stepStrikes = 0;
            return false;
        }
        if (nearMovingBlocks(prev) || nearMovingBlocks(s.last)) return false;
        report(p, "Step", weight("step", 4.0), String.format(Locale.ROOT, "Aufstieg %.2f in einem Tick bei onGround (Limit %.2f)", dy, limit));
        setback(p, s, s.last);
        return true;
    }

    /** Kolben, Shulkerkisten und bewegte Bloecke koennen Spieler legitim in einem Tick anheben. */
    private boolean nearMovingBlocks(Location l) {
        if (l == null) return false;
        World w = l.getWorld();
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        for (int x = -1; x <= 1; x++) {
            for (int y = -2; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (!w.isChunkLoaded((bx + x) >> 4, (bz + z) >> 4)) continue;
                    Material m = w.getBlockAt(bx + x, by + y, bz + z).getType();
                    if (m == Material.MOVING_PISTON || m == Material.PISTON_HEAD || m == Material.PISTON
                            || m == Material.STICKY_PISTON || Tag.SHULKER_BOXES.isTagged(m)
                            || m == Material.SLIME_BLOCK || m == Material.HONEY_BLOCK || Tag.BEDS.isTagged(m)
                            || m == Material.BUBBLE_COLUMN) return true;
                }
            }
        }
        return false;
    }

    private boolean standingOnEntity(Player p) {
        for (Entity e : p.getNearbyEntities(1.6, 2.0, 1.6)) {
            if (e instanceof Vehicle || e instanceof Shulker) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ Jesus und Wasser-Speed (LinoAC jesus-a/c/e)

    private boolean checkJesus(Player p, S s, Location cur, boolean ground, double dy, double horizontal) {
        World w = cur.getWorld();
        Block lb = w.getBlockAt(cur.getBlockX(), (int) Math.floor(cur.getY() - 0.05), cur.getBlockZ());
        Block above = lb.getRelative(BlockFace.UP);
        Block below = lb.getRelative(BlockFace.DOWN);
        boolean liquid = lb.isLiquid();
        boolean surface = liquid && !above.isLiquid() && below.isLiquid()
                && lb.getType() != Material.BUBBLE_COLUMN && below.getType() != Material.BUBBLE_COLUMN;
        if (surface && standingOnEntity(p)) surface = false;

        // a: Bodenkontakt auf der Wasseroberflaeche (tiefes Wasser) und Bewegung
        if (surface && ground && horizontal > 0.1) {
            report(p, "Jesus", weight("jesus", 3.0), String.format(Locale.ROOT, "geht auf Fluessigkeit (%.2f/Tick)", horizontal));
            setback(p, s, cur);
            return true;
        }
        // c: auf der Oberflaeche, Hoehe bleibt exakt gleich waehrend der Bewegung
        if (surface && Math.abs(dy) < 0.001 && horizontal > 0.05) {
            if (++s.jesusFlat >= 8) {
                report(p, "Jesus", weight("jesus", 3.0), "konstante Hoehe auf Fluessigkeit");
                setback(p, s, cur);
                return true;
            }
        } else {
            s.jesusFlat = 0;
        }
        // e: zu schnell im Wasser (Mittel ueber 5 Ticks)
        if (liquid || w.getBlockAt(cur.getBlockX(), cur.getBlockY(), cur.getBlockZ()).isLiquid()) {
            s.water[s.waterIdx] = horizontal;
            s.waterIdx = (s.waterIdx + 1) % s.water.length;
            if (s.waterFilled < s.water.length) s.waterFilled++;
            if (s.waterFilled == s.water.length) {
                double avg = 0;
                for (double d : s.water) avg += d;
                avg /= s.water.length;
                double limit = waterLimit(p);
                if (avg > limit) {
                    report(p, "Jesus", weight("jesus", 3.0), String.format(Locale.ROOT, "zu schnell im Wasser (%.2f > %.2f pro Tick)", avg, limit));
                    s.waterFilled = 0;
                    return true;
                }
            }
        } else {
            s.waterFilled = 0;
        }
        return false;
    }

    private double waterLimit(Player p) {
        double limit = plugin.getConfig().getDouble("movement.jesus.water-speed-limit", 0.42);
        PotionEffect speed = p.getPotionEffect(PotionEffectType.SPEED);
        if (speed != null) limit *= 1.0 + 0.2 * (speed.getAmplifier() + 1);
        if (p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE)) limit *= 3.0;
        ItemStack boots = p.getInventory().getBoots();
        if (boots != null) limit *= 1.0 + 0.25 * boots.getEnchantmentLevel(Enchantment.DEPTH_STRIDER);
        return limit;
    }

    // ------------------------------------------------------------------ Spider (LinoAC wallclimb-a)

    /** Ticks mit Aufwaertsbewegung (dy > 0.1) nach einem Sprung; amp = -1 ohne Sprungkraft-Effekt. */
    static int maxAscentTicks(int amp) {
        double dy = 0.42 + 0.1 * (amp + 1);
        int n = 0;
        while (dy > 0.1 && n < 40) {
            n++;
            dy = (dy - 0.08) * 0.98;
        }
        return n;
    }

    private boolean checkSpider(Player p, S s, Location cur, boolean ground, double dy) {
        if (ground || dy <= 0.1) {
            s.spiderStreak = 0;
            return false;
        }
        if (!wallContact(cur) || climbableNear(cur) || liquidNear(cur) || nearMovingBlocks(cur)) {
            s.spiderStreak = 0;
            return false;
        }
        PotionEffect jump = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
        int amp = jump != null ? jump.getAmplifier() : -1;
        int limit = maxAscentTicks(amp) + plugin.getConfig().getInt("movement.spider.extra-ticks", 3);
        if (++s.spiderStreak > limit) {
            report(p, "Spider", weight("spider", 3.0), String.format(Locale.ROOT, "klettert %d Ticks an der Wand (max %d, %.2f/Tick)", s.spiderStreak, limit, dy));
            setback(p, s, cur);
            return true;
        }
        return false;
    }

    private boolean wallContact(Location l) {
        World w = l.getWorld();
        double[][] d = {{0.4, 0}, {-0.4, 0}, {0, 0.4}, {0, -0.4}};
        for (double[] o : d) {
            for (double h : new double[]{0.5, 1.5}) {
                Block b = w.getBlockAt((int) Math.floor(l.getX() + o[0]), (int) Math.floor(l.getY() + h), (int) Math.floor(l.getZ() + o[1]));
                if (!b.isPassable()) return true;
            }
        }
        return false;
    }

    private boolean climbableNear(Location l) {
        World w = l.getWorld();
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -1; z <= 1; z++) {
                    Material m = w.getBlockAt(bx + x, by + y, bz + z).getType();
                    if (Tag.CLIMBABLE.isTagged(m) || m == Material.COBWEB || m == Material.POWDER_SNOW
                            || m == Material.SWEET_BERRY_BUSH || m == Material.BUBBLE_COLUMN) return true;
                }
            }
        }
        return false;
    }

    private boolean liquidNear(Location l) {
        World w = l.getWorld();
        return w.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ()).isLiquid()
                || w.getBlockAt(l.getBlockX(), l.getBlockY() + 1, l.getBlockZ()).isLiquid();
    }

    private boolean bounceNear(Location l) {
        World w = l.getWorld();
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        for (int y = -3; y <= 0; y++) {
            Material m = w.getBlockAt(bx, by + y, bz).getType();
            if (m == Material.SLIME_BLOCK || Tag.BEDS.isTagged(m) || m == Material.HONEY_BLOCK) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ Paket-Crits (LinoAC criticals-a/b)

    @EventHandler(priority = org.bukkit.event.EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p) || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!on("crit") || plugin.isBypassed(p) || plugin.isBedrockRelaxed(p)) return;
        S s = state(p);
        if (exempt(p, s)) return;
        if (p.isOnGround() || p.getFallDistance() <= 0) return;      // sonst gaebe es serverseitig gar keinen Crit
        if (s.groundStreak < 2) return;                              // lief die letzten Ticks nicht am Boden
        if (p.isInWater() || p.isSwimming() || climbableNear(p.getLocation())
                || p.hasPotionEffect(PotionEffectType.BLINDNESS)) return;
        Location l = p.getLocation();
        // Paket-Crit: steht exakt auf dem Block. Mini-Crit: winziger Huepfer knapp ueber dem Boden. Bei einem echten
        // Sprung ist man bei so kleiner Fallhoehe noch fast einen Block hoch; unter niedriger Decke zaehlt es nicht.
        boolean packet = standingOnBlock(l);
        boolean mini = !packet && p.getFallDistance() < 0.3f && collides(p, -0.45) && !collides(p, 0.6);
        if (!packet && !mini) return;                                // echter Crit: Spieler ist in der Luft
        e.setCancelled(true);                                        // Ghost Crit
        if (now - s.critResetAt > 200) s.critStrikes = 0;
        s.critResetAt = now;
        if (++s.critStrikes >= 2) {
            plugin.combatFlag(p, "Criticals");
            plugin.alert(p, String.format(Locale.ROOT, "%s (Fall %.3f), Ghost Crit",
                    packet ? "Criticals: Crit direkt auf dem Boden" : "Criticals: Mini-Crit", p.getFallDistance()));
        }
    }

    /** Schneidet die um dy verschobene Spieler-Box einen festen Block? */
    private boolean collides(Player p, double dy) {
        org.bukkit.util.BoundingBox box = p.getBoundingBox().shift(0, dy, 0);
        World w = p.getWorld();
        for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++)
            for (int y = (int) Math.floor(box.getMinY()) - 1; y <= (int) Math.floor(box.getMaxY()); y++)
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (!b.isPassable() && b.getBoundingBox().overlaps(box)) return true;
                }
        return false;
    }

    /** true, wenn die Fuesse exakt auf einem festen Block stehen (kein Abstand). */
    private boolean standingOnBlock(Location l) {
        Block under = l.getWorld().getBlockAt(l.getBlockX(), (int) Math.floor(l.getY() - 1e-4), l.getBlockZ());
        return l.getY() % 0.015625 == 0 && !under.isPassable();
    }

    // ------------------------------------------------------------------ Ereignisse

    @EventHandler
    public void onVelocity(PlayerVelocityEvent e) {
        state(e.getPlayer()).exemptUntil = now + 40;
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        S s = state(e.getPlayer());
        if (s.ownTeleport) return;
        s.teleportUntil = now + 40;
        s.last = null;
        s.safe = null;
        s.resetCounters();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        S s = state(e.getPlayer());
        s.teleportUntil = now + 60;
        s.last = null;
        s.safe = null;
        s.resetCounters();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        S s = state(e.getPlayer());
        s.teleportUntil = now + 100;
        s.last = null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }

}
