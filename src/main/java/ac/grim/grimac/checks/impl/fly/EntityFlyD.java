package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the EntityFlyD heuristic, the detection runs in {@link EntityFlyEngine}. Alert only, vehicles get no setback. */
@CheckData(name = "EntityFlyD", stableKey = "cactusac.fly.entity.glide", description = "Vehicle falling slower than gravity allows", decay = 0.02)
public class EntityFlyD extends Check {
    public EntityFlyD(GrimPlayer player) {
        super(player);
    }
}
