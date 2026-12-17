package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyA heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyA", stableKey = "cactusac.fly.hover", description = "Hovering: no vertical movement while airborne", decay = 0.02, setback = 4)
public class FlyA extends Check {
    public FlyA(GrimPlayer player) {
        super(player);
    }
}
