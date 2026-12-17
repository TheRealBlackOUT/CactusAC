package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyF heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyF", stableKey = "cactusac.fly.airtime", description = "Airborne longer than a jump and fall can take", decay = 0.02, setback = 4)
public class FlyF extends Check {
    public FlyF(GrimPlayer player) {
        super(player);
    }
}
