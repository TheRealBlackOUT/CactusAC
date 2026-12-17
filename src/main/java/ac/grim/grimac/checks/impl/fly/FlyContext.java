package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.player.GrimPlayer;

/**
 * Everything a detector may look at for the current tick.
 *
 * @param tolerance >= 1, grows with ping and jitter; detectors multiply time based limits with it
 */
public record FlyContext(GrimPlayer player, FlyHistory history, FlyTick tick, double gravity, double tolerance) {
}
