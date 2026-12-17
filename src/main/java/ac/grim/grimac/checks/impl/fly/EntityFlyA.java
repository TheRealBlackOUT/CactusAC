package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the EntityFlyA heuristic, the detection runs in {@link EntityFlyEngine}. Alert only, vehicles get no setback. */
@CheckData(name = "EntityFlyA", stableKey = "cactusac.fly.entity.hover", description = "Vehicle hovering in the air", decay = 0.02)
public class EntityFlyA extends Check {
    public EntityFlyA(GrimPlayer player) {
        super(player);
    }
}
