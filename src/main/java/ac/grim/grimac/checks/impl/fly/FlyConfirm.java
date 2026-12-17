package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/**
 * Raised by {@link FlyEngine} when the points of the three player fly checks reach the threshold of {@link FlyScoreBoard}:
 * Grim's physics prediction ("Fly") 4 points per flag, the pattern checks FlyA to FlyG 2 points, the hand written FlyH
 * 1 point. One layer alone may be wrong or bypassed, flags of several layers add up fast, so this check sets back with a
 * very low threshold.
 */
@CheckData(name = "FlyConfirm", stableKey = "cactusac.fly.confirm", description = "Several independent fly layers agree", decay = 0.02, setback = 1)
public class FlyConfirm extends Check {
    public FlyConfirm(GrimPlayer player) {
        super(player);
    }
}
