package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/** Flag carrier for the EntityFlyB heuristic, the detection runs in {@link EntityFlyEngine}. Alert only, vehicles get no setback. */
@CheckData(name = "EntityFlyB", stableKey = "cactusac.fly.entity.ascent", description = "Vehicle rising faster than gravity allows", decay = 0.02)
public class EntityFlyB extends Check {
    public EntityFlyB(GrimPlayer player) {
        super(player);
    }
}
