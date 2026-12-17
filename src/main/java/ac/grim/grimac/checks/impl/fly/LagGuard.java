package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.LastInstance;

/**
 * Ping and connection compensation for the heuristics.
 *
 * Two signals are combined:
 * <ul>
 *   <li>arrival times of the client's flying packets: a long gap followed by a burst means the connection stalled
 *       and queued packets arrive at once, which makes motion look compressed or frozen;</li>
 *   <li>Grim's transaction ping: a sudden jump away from its running average means the path changed.</li>
 * </ul>
 * While either signal was seen recently, {@link #isUnstable()} is true and the detectors skip the tick. In calm
 * conditions {@link #tolerance()} grows with the average ping so time based limits stay fair for high ping players.
 */
public final class LagGuard {
    private static final long MS = 1_000_000L;

    private final GrimPlayer player;
    private final LastInstance stall;
    private final LastInstance burst;
    private final LastInstance pingJump;

    private long lastArrival;
    private int quickPackets;
    private double pingAverage = -1;

    private long stallGapNanos = 120 * MS;
    private long quickGapNanos = 12 * MS;
    private int burstPackets = 3;
    private int stallTicks = 20;
    private int burstTicks = 10;
    private int pingJumpTicks = 40;
    private double pingJumpMin = 60;
    private double pingJumpRatio = 0.5;
    private double pingForMaxTolerance = 400;
    private double maxToleranceBonus = 1.5;

    public LagGuard(GrimPlayer player) {
        this.player = player;
        this.stall = new LastInstance(player);
        this.burst = new LastInstance(player);
        this.pingJump = new LastInstance(player);
    }

    public void reload(ConfigManager config, String prefix) {
        stallGapNanos = (long) (config.getDoubleElse(prefix + ".lag.stall-gap-ms", 120) * MS);
        quickGapNanos = (long) (config.getDoubleElse(prefix + ".lag.burst-gap-ms", 12) * MS);
        burstPackets = Math.max(2, config.getIntElse(prefix + ".lag.burst-packets", 3));
        stallTicks = config.getIntElse(prefix + ".lag.stall-ticks", 20);
        burstTicks = config.getIntElse(prefix + ".lag.burst-ticks", 10);
        pingJumpTicks = config.getIntElse(prefix + ".lag.ping-jump-ticks", 40);
        pingJumpMin = config.getDoubleElse(prefix + ".lag.ping-jump-min-ms", 60);
        pingJumpRatio = config.getDoubleElse(prefix + ".lag.ping-jump-ratio", 0.5);
        pingForMaxTolerance = Math.max(50, config.getDoubleElse(prefix + ".lag.ping-for-max-tolerance-ms", 400));
        maxToleranceBonus = Math.max(0, config.getDoubleElse(prefix + ".lag.max-tolerance-bonus", 1.5));
    }

    /** Call for every flying packet the client sends, with a monotonic timestamp. */
    public void onFlyingPacket(long nowNanos) {
        if (lastArrival != 0) {
            long gap = nowNanos - lastArrival;
            if (gap >= stallGapNanos) {
                stall.reset();
                quickPackets = 0;
            } else if (gap <= quickGapNanos && stall.hasOccurredSince(burstTicks)) {
                // Packets arriving back to back soon after a stall are the queued backlog being delivered
                if (++quickPackets >= burstPackets) {
                    burst.reset();
                    quickPackets = 0;
                }
            } else {
                quickPackets = 0;
            }
        }
        lastArrival = nowNanos;
    }

    /** Call once per movement tick. */
    public void tick() {
        double ping = player.getTransactionPing();
        if (ping < 0) return;
        if (pingAverage < 0) {
            pingAverage = ping;
            return;
        }
        if (Math.abs(ping - pingAverage) > Math.max(pingJumpMin, pingAverage * pingJumpRatio)) {
            pingJump.reset();
        }
        // Follow the new level slowly so one spike does not move the average
        pingAverage = pingAverage * 0.95 + ping * 0.05;
    }

    public boolean isUnstable() {
        return stall.hasOccurredSince(stallTicks)
                || burst.hasOccurredSince(burstTicks)
                || pingJump.hasOccurredSince(pingJumpTicks);
    }

    /** Smoothed transaction ping in milliseconds (0 until known). */
    public double averagePing() {
        return Math.max(0, pingAverage);
    }

    /** Factor of at least 1 that detectors apply to time based limits. */
    public double tolerance() {
        double ratio = Math.min(1.0, averagePing() / pingForMaxTolerance);
        return 1.0 + ratio * maxToleranceBonus;
    }

    public String describe() {
        return "ping=" + (int) averagePing() + (isUnstable() ? " unstable" : "");
    }
}
