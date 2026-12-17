package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/**
 * Hit through another entity. Flag carrier only: the detection runs inside {@link Reach} (the first thing the ray
 * hits is a different entity than the target). Source idea: LightningGrim (GPL-3.0).
 */
@CheckData(name = "EntityPierce", stableKey = "grim.combat.entity_pierce", configName = "EntityPierce", setback = 30)
public class EntityPierce extends Check {
    public EntityPierce(GrimPlayer player) {
        super(player);
    }
}
