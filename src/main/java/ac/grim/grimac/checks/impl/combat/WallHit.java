package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

/**
 * Hit through a block. Flag carrier only: the detection runs inside {@link Reach} (ray trace from the possible eye
 * positions to the target, first obstruction is a block). Source idea: LightningGrim (GPL-3.0).
 */
@CheckData(name = "WallHit", stableKey = "grim.combat.wall_hit", configName = "WallHit", setback = 20)
public class WallHit extends Check {
    public WallHit(GrimPlayer player) {
        super(player);
    }
}
