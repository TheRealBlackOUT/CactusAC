package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * FlyE, bobbing: small up-and-down oscillation while airborne.
 *
 * A normal fall or jump changes direction once at its apex. Hover and "float" hacks that try to look natural bob
 * around one height instead. The window counts direction changes of the vertical movement over the newest ticks of a
 * continuous airborne period; many changes inside a small amplitude is the pattern.
 */
public final class BobbingDetector implements FlyDetector {
    private int window = 20;
    private int minAirTicks = 16;
    private int minFlips = 5;
    private double minStep = 0.002;
    private double maxAmplitude = 0.12;
    private int cooldown;

    @Override
    public char id() {
        return 'E';
    }

    @Override
    public void reload(ConfigManager c) {
        window = Math.max(10, c.getIntElse("FlyEngine.bobbing.window", 20));
        minAirTicks = Math.max(8, c.getIntElse("FlyEngine.bobbing.min-air-ticks", 16));
        minFlips = Math.max(3, c.getIntElse("FlyEngine.bobbing.min-flips", 5));
        minStep = c.getDoubleElse("FlyEngine.bobbing.min-step", 0.002);
        maxAmplitude = c.getDoubleElse("FlyEngine.bobbing.max-amplitude", 0.12);
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        if (cooldown > 0) cooldown--;
        FlyTick t = ctx.tick();
        if (t.claimedGround() || t.airTicks() < Math.max(minAirTicks, window) || cooldown > 0) {
            return null;
        }

        int flips = 0;
        int lastSign = 0;
        double amplitude = 0;
        for (int i = 0; i < window; i++) {
            FlyTick x = ctx.history().get(i);
            if (x == null) return null;
            if (x.claimedGround()) return null; // the airborne period must cover the whole window
            amplitude = Math.max(amplitude, Math.abs(x.dy()));
            if (Math.abs(x.dy()) < minStep) continue;
            int sign = x.dy() > 0 ? 1 : -1;
            if (lastSign != 0 && sign != lastSign) flips++;
            lastSign = sign;
        }

        if (flips >= minFlips && amplitude <= maxAmplitude) {
            cooldown = window / 2;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "bobbing %d direction changes in %d ticks, amplitude %.3f", flips, window, amplitude));
        }
        return null;
    }

    @Override
    public void reset() {
        cooldown = 0;
    }
}
