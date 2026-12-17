package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/** Same contract as {@link FlyDetector}, for ticks in which the player rides a supported vehicle. */
public interface EntityFlyDetector {

    /** Letter of the check the finding is reported on, 'A' for EntityFlyA. */
    char id();

    FlyFinding check(EntityFlyContext ctx);

    void reset();

    default void reload(ConfigManager config) {
    }
}
