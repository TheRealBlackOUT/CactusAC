package ac.grim.grimac.checks.impl.fly;

/**
 * Snapshot of one movement tick as seen by the fly heuristics (CactusAC).
 *
 * @param index           running tick number of this player
 * @param x               position after the tick (for vehicle ticks: the vehicle position)
 * @param dx              movement during the tick
 * @param claimedGround   on-ground flag the client sent with this tick
 * @param lastClaimed     on-ground flag of the previous tick
 * @param airTicks        consecutive non-exempt ticks without a ground claim (restarts after an exemption)
 * @param groundY         Y of the last ground claim (re-based after exemptions)
 * @param peakY           highest Y reached since the last ground claim (re-based after exemptions)
 * @param exemptMask      bits from {@link FlyExemptions}, 0 means the tick is fully checkable
 */
public record FlyTick(int index,
                      double x, double y, double z,
                      double dx, double dy, double dz,
                      boolean claimedGround, boolean lastClaimed,
                      int airTicks, double groundY, double peakY,
                      int exemptMask) {

    public double horizontal() {
        return Math.sqrt(dx * dx + dz * dz);
    }

    public boolean airborne() {
        return !claimedGround;
    }

    public double heightAboveGround() {
        return y - groundY;
    }

    public double dropFromPeak() {
        return peakY - y;
    }
}
