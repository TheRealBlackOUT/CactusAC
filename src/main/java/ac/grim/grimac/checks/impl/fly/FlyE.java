package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyE heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyE", stableKey = "cactusac.fly.bobbing", description = "Bobbing up and down in the air", decay = 0.02, setback = 4)
public class FlyE extends Check {
    public FlyE(GrimPlayer player) {
        super(player);
    }
}
