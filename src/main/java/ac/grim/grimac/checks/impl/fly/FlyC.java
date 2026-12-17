package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the FlyC heuristic, the detection runs in {@link FlyEngine}. Counts into the "Fly" punishment group. */
@CheckData(name = "FlyC", stableKey = "cactusac.fly.glide", description = "Falling slower than gravity allows", decay = 0.02, setback = 5)
public class FlyC extends Check {
    public FlyC(GrimPlayer player) {
        super(player);
    }
}
