package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the EntityFlyE heuristic, the detection runs in {@link EntityFlyEngine}. Alert only, vehicles get no setback. */
@CheckData(name = "EntityFlyE", stableKey = "cactusac.fly.entity.airtime", description = "Vehicle airborne longer than a jump and fall can take", decay = 0.02)
public class EntityFlyE extends Check {
    public EntityFlyE(GrimPlayer player) {
        super(player);
    }
}
