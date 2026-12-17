package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyH heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyH", stableKey = "cactusac.fly.heuristic", description = "Stays in the air against gravity", decay = 0.02, setback = 5)
public class FlyH extends Check {
    public FlyH(GrimPlayer player) {
        super(player);
    }
}
