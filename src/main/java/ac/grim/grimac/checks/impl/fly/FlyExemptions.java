package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.UncertaintyHandler;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.anticheat.update.PositionUpdate;
import ac.grim.grimac.utils.data.LastInstance;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;

/**
 * Collects every situation in which a player may legitimately move in ways the fly heuristics would misread, and
 * answers "is this tick checkable?". The state comes from Grim's latency compensated player model, so effects,
 * abilities, liquids and world contact are what the client saw at the time of the movement packet, not what the
 * server knows right now. That is the ping compensation for all exemptions.
 *
 * Every situation has a window: it stays active for a number of ticks after it was last seen, because the motion it
 * causes (a knockback arc, the bob after leaving water) outlasts the cause.
 */
public final class FlyExemptions {

    public static final int VELOCITY = 1;
    public static final int BOUNCE = 1 << 1;
    public static final int LIQUID = 1 << 2;
    public static final int CLIMB = 1 << 3;
    public static final int WEB = 1 << 4;
    public static final int ELYTRA = 1 << 5;
    public static final int VEHICLE = 1 << 6;
    public static final int ABILITY = 1 << 7;
    public static final int RIPTIDE = 1 << 8;
    public static final int EFFECT = 1 << 9;
    public static final int BUBBLE = 1 << 10;
    public static final int HONEY = 1 << 11;
    public static final int TELEPORT = 1 << 12;
    public static final int UNCHECKED = 1 << 13;
    public static final int BED = 1 << 14;
    public static final int UNLOADED = 1 << 15;
    public static final int LOW_GRAVITY = 1 << 16;
    public static final int JOIN = 1 << 17;
    public static final int DEAD = 1 << 18;
    public static final int VEHICLE_SWITCH = 1 << 19;

    private static final String[] NAMES = {
            "velocity", "bounce", "liquid", "climb", "web", "elytra", "vehicle", "ability", "riptide", "effect",
            "bubble", "honey", "teleport", "unchecked", "bed", "unloaded", "low-gravity", "join", "dead", "vehicle-switch"
    };

    private final GrimPlayer player;

    /** Reset when the server sent velocity or an explosion and the client acknowledged it. */
    public final LastInstance velocity;
    private final LastInstance bounce;
    private final LastInstance liquid;
    private final LastInstance climb;
    private final LastInstance web;
    private final LastInstance elytra;
    private final LastInstance vehicle;
    private final LastInstance ability;
    private final LastInstance riptide;
    private final LastInstance effect;
    private final LastInstance bubble;
    private final LastInstance honey;
    private final LastInstance unchecked;
    private final LastInstance join;

    private int velocityTicks = 70;
    private int bounceTicks = 25;
    private int liquidTicks = 8;
    private int climbTicks = 6;
    private int webTicks = 6;
    private int elytraTicks = 40;
    private int vehicleTicks = 20;
    private int abilityTicks = 40;
    private int riptideTicks = 60;
    private int effectTicks = 12;
    private int bubbleTicks = 20;
    private int honeyTicks = 10;
    private int teleportTicks = 12;
    private int uncheckedTicks = 3;
    private int joinTicks = 60;
    private int vehicleSwitchTicks = 20;
    private double minGravity = 0.02;

    public FlyExemptions(GrimPlayer player) {
        this.player = player;
        this.velocity = new LastInstance(player);
        this.bounce = new LastInstance(player);
        this.liquid = new LastInstance(player);
        this.climb = new LastInstance(player);
        this.web = new LastInstance(player);
        this.elytra = new LastInstance(player);
        this.vehicle = new LastInstance(player);
        this.ability = new LastInstance(player);
        this.riptide = new LastInstance(player);
        this.effect = new LastInstance(player);
        this.bubble = new LastInstance(player);
        this.honey = new LastInstance(player);
        this.unchecked = new LastInstance(player);
        this.join = new LastInstance(player);
        this.join.reset(); // a fresh player is exempt for a while (spawn in air, loading chunks)
    }

    public void reload(ConfigManager c, String p) {
        velocityTicks = c.getIntElse(p + ".exempt.velocity-ticks", 70);
        bounceTicks = c.getIntElse(p + ".exempt.bounce-ticks", 25);
        liquidTicks = c.getIntElse(p + ".exempt.liquid-ticks", 8);
        climbTicks = c.getIntElse(p + ".exempt.climb-ticks", 6);
        webTicks = c.getIntElse(p + ".exempt.web-ticks", 6);
        elytraTicks = c.getIntElse(p + ".exempt.elytra-ticks", 40);
        vehicleTicks = c.getIntElse(p + ".exempt.vehicle-ticks", 20);
        abilityTicks = c.getIntElse(p + ".exempt.ability-ticks", 40);
        riptideTicks = c.getIntElse(p + ".exempt.riptide-ticks", 60);
        effectTicks = c.getIntElse(p + ".exempt.effect-ticks", 12);
        bubbleTicks = c.getIntElse(p + ".exempt.bubble-ticks", 20);
        honeyTicks = c.getIntElse(p + ".exempt.honey-ticks", 10);
        teleportTicks = c.getIntElse(p + ".exempt.teleport-ticks", 12);
        uncheckedTicks = c.getIntElse(p + ".exempt.unchecked-ticks", 3);
        joinTicks = c.getIntElse(p + ".exempt.join-ticks", 60);
        vehicleSwitchTicks = c.getIntElse(p + ".exempt.vehicle-switch-ticks", 20);
        minGravity = c.getDoubleElse(p + ".exempt.min-gravity", 0.02);
    }

    /** Gravity as the client currently has it (attribute since 1.20.5, vanilla 0.08 otherwise). */
    public double gravity() {
        double g = player.compensatedEntities.self.getAttributeValue(Attributes.GRAVITY);
        return g > 0 ? g : FlyPhysics.DEFAULT_GRAVITY;
    }

    /**
     * Observes the compensated player state for this tick and returns the active exemptions as a bit mask.
     * Must be called exactly once per prediction, also for ticks the detectors do not run on.
     */
    public int update(PredictionComplete complete) {
        final PositionUpdate update = complete.getData();
        final UncertaintyHandler unc = player.uncertaintyHandler;

        if (player.wasTouchingWater || player.wasTouchingLava || player.isSwimming) liquid.reset();
        if (player.isClimbing) climb.reset();
        if (player.stuckSpeedMultiplier.getIndex() != StuckSpeed.NONE.getIndex()) web.reset();
        if (player.isGliding || player.wasGliding) elytra.reset();
        if (player.inVehicle()) vehicle.reset();
        if (hasFlightAbility()) ability.reset();
        if (player.isRiptidePose || player.riptideSpinAttackTicks > 0) riptide.reset();
        if (hasMotionEffect()) effect.reset();
        if (unc.isSteppingOnBouncyBlock || unc.isSteppingOnSlime) bounce.reset();
        if (unc.isSteppingNearBubbleColumn) bubble.reset();
        if (unc.isSteppingOnHoney) honey.reset();
        if (!complete.isChecked()) unchecked.reset();

        int mask = 0;
        if (velocity.hasOccurredSince(velocityTicks)) mask |= VELOCITY;
        if (bounce.hasOccurredSince(bounceTicks)) mask |= BOUNCE;
        if (liquid.hasOccurredSince(liquidTicks)) mask |= LIQUID;
        if (climb.hasOccurredSince(climbTicks)) mask |= CLIMB;
        if (web.hasOccurredSince(webTicks)) mask |= WEB;
        if (elytra.hasOccurredSince(elytraTicks)) mask |= ELYTRA;
        if (vehicle.hasOccurredSince(vehicleTicks)) mask |= VEHICLE;
        if (ability.hasOccurredSince(abilityTicks)) mask |= ABILITY;
        if (riptide.hasOccurredSince(riptideTicks)) mask |= RIPTIDE;
        if (effect.hasOccurredSince(effectTicks)) mask |= EFFECT;
        if (bubble.hasOccurredSince(bubbleTicks)) mask |= BUBBLE;
        if (honey.hasOccurredSince(honeyTicks)) mask |= HONEY;
        if (unchecked.hasOccurredSince(uncheckedTicks)) mask |= UNCHECKED;
        if (join.hasOccurredSince(joinTicks)) mask |= JOIN;

        if ((update != null && update.isTeleport()) || unc.lastTeleportTicks.hasOccurredSince(teleportTicks)) {
            mask |= TELEPORT;
        }
        if (unc.lastVehicleSwitch.hasOccurredSince(vehicleSwitchTicks)) mask |= VEHICLE_SWITCH;
        if (player.isInBed) mask |= BED;
        if (player.compensatedEntities.self.isDead) mask |= DEAD;
        if (gravity() < minGravity) mask |= LOW_GRAVITY;
        if (!player.compensatedWorld.isChunkLoaded(floorDiv16(player.x), floorDiv16(player.z))) mask |= UNLOADED;

        return mask;
    }

    /** Creative, spectator or any ability based flight, as the client knows it (abilities packet). */
    private boolean hasFlightAbility() {
        if (player.isFlying || player.canFly || player.wasFlying) return true;
        GameMode mode = player.gamemode;
        return mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;
    }

    private boolean hasMotionEffect() {
        var self = player.compensatedEntities.self;
        return self.hasPotionEffect(PotionTypes.LEVITATION)
                || self.hasPotionEffect(PotionTypes.SLOW_FALLING)
                || self.hasPotionEffect(PotionTypes.JUMP_BOOST);
    }

    /**
     * Pistons, shulkers and boats can carry the player. This looks at every tracked entity, so it is only called
     * once a detector actually wants to report, not on every tick.
     */
    public boolean nearHardEntity() {
        return player.compensatedWorld.isNearHardEntity(player.boundingBox.copy().expand(2.0));
    }

    public static String describe(int mask) {
        if (mask == 0) return "none";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < NAMES.length; i++) {
            if ((mask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(',');
                sb.append(NAMES[i]);
            }
        }
        return sb.toString();
    }

    private static int floorDiv16(double v) {
        return (int) Math.floor(v) >> 4;
    }
}
