package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;

/**
 * One heuristic. A detector is only called for fully checkable ticks (no exemption, stable connection) and gets
 * {@link #reset()} whenever that continuity is broken, so streak counters never bridge an exempt period.
 */
public interface FlyDetector {

    /** Letter of the check this detector reports on, for example 'A' for FlyA. */
    char id();

    FlyFinding check(FlyContext ctx);

    void reset();

    default void reload(ConfigManager config) {
    }
}
