package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyG heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyG", stableKey = "cactusac.fly.ground_claim", description = "Claims to stand on ground that is not there", decay = 0.02, setback = 5)
public class FlyG extends Check {
    public FlyG(GrimPlayer player) {
        super(player);
    }
}
