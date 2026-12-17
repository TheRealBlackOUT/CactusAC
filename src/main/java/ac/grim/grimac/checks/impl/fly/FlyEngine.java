package ac.grim.grimac.checks.impl.fly;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PositionUpdate;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerExplosion;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Host of the fly heuristics (FlyA to FlyH) and of the three layer confirmation.
 *
 * <h3>Layers</h3>
 * Fly is covered three times, independent of each other, so one bypass does not open the whole door:
 * <ol>
 *   <li><b>Physics</b>: Grim's movement prediction, reported as "Fly" (see FlyOffset).</li>
 *   <li><b>Pattern</b>: FlyA to FlyF look at how the player moves in the air (hover, ascent, glide, height, bobbing,
 *       air time) without a physics model.</li>
 *   <li><b>State</b>: FlyG compares the claimed ground with the compensated world.</li>
 * </ol>
 * Each layer alone only alerts and sets back. Every flag also pays points into {@link FlyScoreBoard} (Grim physics 4, pattern
 * checks 2, the owner's FlyH 1, all configurable); when the sum within the window reaches the threshold (default 6),
 * FlyConfirm is raised with a very low setback threshold.
 *
 * <h3>Compensation</h3>
 * Detectors see only ticks that are fully checkable: no exemption from {@link FlyExemptions} (velocity, effects,
 * liquids, flight ability, teleports and more, all from Grim's latency compensated state) and a stable connection
 * according to {@link LagGuard}. Server velocity is exempted from the moment the client acknowledged it.
 *
 * Vehicle ticks are handled by {@link EntityFlyEngine}. Not tested against a running server.
 */
@CheckData(name = "FlyEngine", stableKey = "cactusac.fly.engine", description = "Host of the fly heuristics", decay = 0.02)
public class FlyEngine extends Check implements PostPredictionListener, PacketSendListener, PacketReceiveListener {

    private final FlyHistory history = new FlyHistory(80);
    private final FlyExemptions exemptions;
    private final LagGuard lag;
    private final List<FlyDetector> detectors = new ArrayList<>();

    private int tickIndex;
    private int airTicks;
    private double groundY = Double.NaN;
    private double peakY = Double.NaN;
    private boolean lastClaimed = true;
    private int cleanTicks;

    // Set by onReload. They deliberately have no initializer: onReload already runs from the Check constructor.
    private boolean enabled;

    public FlyEngine(@NotNull GrimPlayer player) {
        super(player);
        this.exemptions = new FlyExemptions(player);
        this.lag = new LagGuard(player);
        detectors.add(new HoverDetector());
        detectors.add(new AscentDetector());
        detectors.add(new GlideDetector());
        detectors.add(new HeightBudgetDetector());
        detectors.add(new BobbingDetector());
        detectors.add(new AirTimeDetector());
        detectors.add(new GroundClaimDetector());
        detectors.add(new HeuristicDetector());
        reload(); // apply the configuration now that every field exists
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        super.onReload(config);
        if (exemptions == null) return; // called from the superclass constructor, the constructor reloads again
        enabled = config.getBooleanElse("FlyEngine.enabled", true);
        FlyScoreBoard.configure(config);
        exemptions.reload(config, "FlyEngine");
        lag.reload(config, "FlyEngine");
        for (FlyDetector d : detectors) d.reload(config);
    }

    // ------------------------------------------------------------------ packets

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())) {
            lag.onFlyingPacket(System.nanoTime());
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_VELOCITY) {
            WrapperPlayServerEntityVelocity velocity = new WrapperPlayServerEntityVelocity(event);
            final Integer vehicle = player.compensatedEntities.serverPlayerVehicle;
            final boolean forPlayer = vehicle == null ? velocity.getEntityId() == player.entityID : velocity.getEntityId() == vehicle;
            if (!forPlayer) return;
            Vector3d v = velocity.getVelocity();
            if (v.getX() != 0 || v.getY() != 0 || v.getZ() != 0) markVelocity(event);
        } else if (event.getPacketType() == PacketType.Play.Server.EXPLOSION) {
            WrapperPlayServerExplosion explosion = new WrapperPlayServerExplosion(event);
            Vector3d kb = explosion.getKnockback();
            if (kb != null && (kb.getX() != 0 || kb.getY() != 0 || kb.getZ() != 0)) markVelocity(event);
        }
    }

    /** Exempt from the moment the client acknowledges the packet, not from when the server sent it. */
    private void markVelocity(PacketSendEvent event) {
        player.sendTransaction();
        final int transaction = player.lastTransactionSent.get();
        player.latencyUtils.addRealTimeTask(transaction, exemptions.velocity::reset);
        event.getTasksAfterSend().add(player::sendTransaction);
    }

    // ------------------------------------------------------------------ movement

    @Override
    public void onPredictionComplete(PredictionComplete complete) {
        final PositionUpdate update = complete.getData();
        final int mask = exemptions.update(complete); // observe every tick, also the ones we do not check
        if (enabled) raiseConfirmation();
        lag.tick();
        if (update == null || update.getFrom() == null || update.getTo() == null) return;

        final Vector3d from = update.getFrom();
        final Vector3d to = update.getTo();

        if (!enabled || player.inVehicle()) { // vehicle ticks belong to EntityFlyEngine
            rebase(to.getY());
            lastClaimed = update.isOnGround();
            return;
        }

        final boolean claimed = update.isOnGround();
        final boolean checkable = mask == 0 && !lag.isUnstable();

        if (claimed || !checkable) {
            // Ground contact or an unusable tick: a new air period starts from here
            rebase(to.getY());
        } else {
            airTicks++;
            peakY = Math.max(peakY, to.getY());
        }

        final FlyTick tick = new FlyTick(++tickIndex,
                to.getX(), to.getY(), to.getZ(),
                to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ(),
                claimed, lastClaimed, airTicks, groundY, peakY, mask);
        lastClaimed = claimed;
        history.add(tick);

        if (!checkable) {
            resetDetectors();
            return;
        }

        final FlyContext ctx = new FlyContext(player, history, tick, exemptions.gravity(), lag.tolerance());
        boolean flagged = false;
        for (FlyDetector detector : detectors) {
            FlyFinding finding = detector.check(ctx);
            if (finding != null) {
                flagged |= report(finding, tick);
            }
        }

        if (!flagged && ++cleanTicks >= 20) {
            cleanTicks = 0;
            rewardAll();
        }
    }

    private void rebase(double y) {
        airTicks = 0;
        groundY = y;
        peakY = y;
    }

    private void resetDetectors() {
        for (FlyDetector d : detectors) d.reset();
    }

    // ------------------------------------------------------------------ reporting

    private boolean report(FlyFinding finding, FlyTick tick) {
        // Pistons, shulkers and boats can carry a player. Looked up only now because it scans every entity.
        if (exemptions.nearHardEntity()) {
            resetDetectors();
            return false;
        }

        final Check carrier = carrier(finding.id());
        if (carrier == null) return false;

        cleanTicks = 0;
        final String detail = finding.detail() + " | " + lag.describe() + " air=" + tick.airTicks();
        carrier.flagWithSetback(detail);

        // FlyH is the owner's own heuristic and keeps his lower weight
        FlyScoreBoard.add(player.uuid, finding.id() == 'H' ? FlyScoreBoard.Layer.USER : FlyScoreBoard.Layer.HEURISTIC);
        return true;
    }

    /** Raises FlyConfirm when the score board reached its threshold (points from all three fly layers). */
    private void raiseConfirmation() {
        final String detail = FlyScoreBoard.consumeConfirm(player.uuid);
        if (detail == null) return;
        final FlyConfirm confirm = player.checkManager.get(FlyConfirm.class);
        if (confirm != null) confirm.flagWithSetback(detail);
    }

    private Check carrier(char id) {
        return switch (id) {
            case 'A' -> player.checkManager.get(FlyA.class);
            case 'B' -> player.checkManager.get(FlyB.class);
            case 'C' -> player.checkManager.get(FlyC.class);
            case 'D' -> player.checkManager.get(FlyD.class);
            case 'E' -> player.checkManager.get(FlyE.class);
            case 'F' -> player.checkManager.get(FlyF.class);
            case 'G' -> player.checkManager.get(FlyG.class);
            case 'H' -> player.checkManager.get(FlyH.class);
            default -> null;
        };
    }

    private void rewardAll() {
        for (char id = 'A'; id <= 'H'; id++) {
            Check c = carrier(id);
            if (c != null) c.reward();
        }
        FlyConfirm confirm = player.checkManager.get(FlyConfirm.class);
        if (confirm != null) confirm.reward();
    }
}
