package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyD heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyD", stableKey = "cactusac.fly.height", description = "Climbed higher than a jump can reach", decay = 0.02, setback = 3)
public class FlyD extends Check {
    public FlyD(GrimPlayer player) {
        super(player);
    }
}
