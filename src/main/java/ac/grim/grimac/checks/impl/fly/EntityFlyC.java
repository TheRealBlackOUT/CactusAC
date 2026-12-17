package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the EntityFlyC heuristic, the detection runs in {@link EntityFlyEngine}. Alert only, vehicles get no setback. */
@CheckData(name = "EntityFlyC", stableKey = "cactusac.fly.entity.height", description = "Vehicle climbed higher than it can", decay = 0.02)
public class EntityFlyC extends Check {
    public EntityFlyC(GrimPlayer player) {
        super(player);
    }
}
