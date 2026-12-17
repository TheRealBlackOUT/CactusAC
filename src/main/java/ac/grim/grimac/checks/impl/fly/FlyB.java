package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyB heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyB", stableKey = "cactusac.fly.ascent", description = "Ascending faster than gravity allows", decay = 0.02, setback = 3)
public class FlyB extends Check {
    public FlyB(GrimPlayer player) {
        super(player);
    }
}
