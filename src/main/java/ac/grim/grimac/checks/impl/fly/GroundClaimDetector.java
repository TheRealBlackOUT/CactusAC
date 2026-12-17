package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.player.GrimPlayer;

/**
 * FlyG, ground claim: the client says it stands on the ground while nothing solid is below it.
 *
 * This is the state layer of the three layer fly protection: it does not look at motion at all, only at whether the
 * ground the client claims exists in the latency compensated world. Samples are taken around the feet and one block
 * lower (fences and walls are taller than their block). Any non-air block counts as support, so the check can only
 * be triggered by a position with air all around and below it.
 */
public final class GroundClaimDetector implements FlyDetector {
    private double margin = 0.35;
    private int minTicks = 4;
    private int streak;

    @Override
    public char id() {
        return 'G';
    }

    @Override
    public void reload(ConfigManager c) {
        margin = c.getDoubleElse("FlyEngine.ground-claim.margin", 0.35);
        minTicks = Math.max(2, c.getIntElse("FlyEngine.ground-claim.min-ticks", 4));
    }

    @Override
    public FlyFinding check(FlyContext ctx) {
        FlyTick t = ctx.tick();
        if (!t.claimedGround()) {
            streak = 0;
            return null;
        }

        if (isUnsupported(ctx.player(), t.x(), t.y(), t.z())) {
            streak++;
        } else {
            streak = 0;
            return null;
        }

        if (streak >= minTicks) {
            streak = minTicks / 2;
            return new FlyFinding(id(), String.format(java.util.Locale.ROOT,
                    "ground claim without support at y=%.2f", t.y()));
        }
        return null;
    }

    private boolean isUnsupported(GrimPlayer player, double x, double y, double z) {
        int feetCell = (int) Math.floor(y - 0.001);
        double[] offsets = {-margin, 0.0, margin};
        for (double ox : offsets) {
            for (double oz : offsets) {
                int bx = (int) Math.floor(x + ox);
                int bz = (int) Math.floor(z + oz);
                if (!isAir(player, bx, feetCell, bz) || !isAir(player, bx, feetCell - 1, bz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isAir(GrimPlayer player, int x, int y, int z) {
        return player.compensatedWorld.getBlock(x, y, z).getType().isAir();
    }

    @Override
    public void reset() {
        streak = 0;
    }
}
