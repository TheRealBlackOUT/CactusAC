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
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.nmsutil.BoundingBoxSize;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerExplosion;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Host of the entity fly heuristics (EntityFlyA to EntityFlyE): flying while riding a boat, horse, camel, pig or strider.
 *
 * Grim predicts vehicle movement itself, but a vehicle has no on-ground flag, so ground contact is derived here from the
 * latency compensated world: a vehicle is supported when a block (or liquid at its feet) is below any of nine sample
 * points under its box. The detectors then work on support instead of a ground flag, the same way FlyEngine works for
 * players. Alert only: Grim does not set vehicles back, vehicle netcode is not reliable enough for it.
 *
 * Compensation is the same as for {@link FlyEngine}: exemptions from Grim's compensated state (the "riding" bit itself is
 * ignored), velocity exempted at the client's acknowledgement, and {@link LagGuard} for unstable connections.
 * Minecarts, the happy ghast and water mounts are skipped. Not tested against a running server.
 */
@CheckData(name = "EntityFlyEngine", stableKey = "cactusac.fly.entity_engine", description = "Host of the entity fly heuristics", decay = 0.02)
public class EntityFlyEngine extends Check implements PostPredictionListener, PacketSendListener, PacketReceiveListener {

    private final FlyHistory history = new FlyHistory(80);
    private final FlyExemptions exemptions;
    private final LagGuard lag;
    private final List<EntityFlyDetector> detectors = new ArrayList<>();

    private int tickIndex;
    private int airTicks;
    private double groundY = Double.NaN;
    private double peakY = Double.NaN;
    private boolean lastSupported = true;
    private int cleanTicks;
    private EntityFlyKind lastKind;

    // Set by onReload, no initializer because onReload already runs from the Check constructor.
    private boolean enabled;

    public EntityFlyEngine(@NotNull GrimPlayer player) {
        super(player);
        this.exemptions = new FlyExemptions(player);
        this.lag = new LagGuard(player);
        detectors.add(new EntityHoverDetector());
        detectors.add(new EntityAscentDetector());
        detectors.add(new EntityHeightDetector());
        detectors.add(new EntityGlideDetector());
        detectors.add(new EntityAirTimeDetector());
        reload(); // apply the configuration now that every field exists
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        super.onReload(config);
        if (exemptions == null) return; // called from the superclass constructor, the constructor reloads again
        enabled = config.getBooleanElse("EntityFlyEngine.enabled", true);
        exemptions.reload(config, "EntityFlyEngine");
        lag.reload(config, "EntityFlyEngine");
        for (EntityFlyDetector d : detectors) d.reload(config);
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
            final Integer vehicle = player.compensatedEntities.serverPlayerVehicle;
            if (vehicle == null) return;
            WrapperPlayServerEntityVelocity velocity = new WrapperPlayServerEntityVelocity(event);
            if (velocity.getEntityId() != vehicle) return;
            Vector3d v = velocity.getVelocity();
            if (v.getX() != 0 || v.getY() != 0 || v.getZ() != 0) markVelocity(event);
        } else if (event.getPacketType() == PacketType.Play.Server.EXPLOSION) {
            WrapperPlayServerExplosion explosion = new WrapperPlayServerExplosion(event);
            Vector3d kb = explosion.getKnockback();
            if (kb != null && (kb.getX() != 0 || kb.getY() != 0 || kb.getZ() != 0)) markVelocity(event);
        }
    }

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
        // The rider being in a vehicle is the normal case here, so that exemption bit is ignored
        final int mask = exemptions.update(complete) & ~FlyExemptions.VEHICLE;
        lag.tick();
        if (update == null || update.getFrom() == null || update.getTo() == null) return;

        final Vector3d from = update.getFrom();
        final Vector3d to = update.getTo();

        final PacketEntity riding = player.inVehicle() ? player.compensatedEntities.self.getRiding() : null;
        final EntityFlyKind kind = riding == null ? null : EntityFlyKind.of(player.getVehicleType());
        if (!enabled || riding == null || kind == null) {
            rebase(to.getY());
            lastSupported = true;
            lastKind = null;
            return;
        }
        if (kind != lastKind) { // switched mount: nothing from the previous vehicle carries over
            history.clear();
            resetDetectors();
            lastKind = kind;
            rebase(to.getY());
        }

        final boolean supported = isSupported(riding, to.getX(), to.getY(), to.getZ());
        final boolean checkable = mask == 0 && !lag.isUnstable();

        if (supported || !checkable) {
            rebase(to.getY());
        } else {
            airTicks++;
            peakY = Math.max(peakY, to.getY());
        }

        final FlyTick tick = new FlyTick(++tickIndex,
                to.getX(), to.getY(), to.getZ(),
                to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ(),
                supported, lastSupported, airTicks, groundY, peakY, mask);
        lastSupported = supported;
        history.add(tick);

        if (!checkable) {
            resetDetectors();
            return;
        }

        double gravity = riding.getAttributeValue(Attributes.GRAVITY);
        if (gravity <= 0) gravity = FlyPhysics.DEFAULT_GRAVITY;
        double jump = 0;
        if (kind.canJump()) {
            double attribute = riding.getAttributeValue(Attributes.JUMP_STRENGTH);
            if (attribute <= 0) attribute = 1.0; // unknown: assume the strongest jump so nothing is flagged by mistake
            jump = Math.min(1.5, attribute) + 0.2; // margin for a jump boost effect on the mount
        }

        final EntityFlyContext ctx = new EntityFlyContext(player, history, tick, kind, gravity, FlyPhysics.DRAG, jump, lag.tolerance());
        boolean flagged = false;
        for (EntityFlyDetector detector : detectors) {
            FlyFinding finding = detector.check(ctx);
            if (finding != null) flagged |= report(finding, tick);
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
        for (EntityFlyDetector d : detectors) d.reset();
    }

    /**
     * Supported when any of nine sample points under the vehicle's box has a non-air block in the two cells below the feet,
     * or a liquid in the cell at the feet (boats float, striders walk on lava). Chunks that are not loaded read as air, but
     * those ticks are exempt through {@link FlyExemptions#UNLOADED}.
     */
    private boolean isSupported(PacketEntity riding, double x, double y, double z) {
        final double half = Math.max(0.3, BoundingBoxSize.getWidth(player, riding) / 2.0);
        final int feetCell = (int) Math.floor(y - 0.001);
        final int liquidCell = (int) Math.floor(y + 0.1);
        final double[] offsets = {-half, 0.0, half};

        for (double ox : offsets) {
            for (double oz : offsets) {
                final int bx = (int) Math.floor(x + ox);
                final int bz = (int) Math.floor(z + oz);
                if (!player.compensatedWorld.getBlock(bx, feetCell, bz).getType().isAir()
                        || !player.compensatedWorld.getBlock(bx, feetCell - 1, bz).getType().isAir()) {
                    return true;
                }
                final WrappedBlockState atFeet = player.compensatedWorld.getBlock(bx, liquidCell, bz);
                if (Materials.isWater(CompensatedWorld.blockVersion, atFeet) || atFeet.getType() == StateTypes.LAVA) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ reporting

    private boolean report(FlyFinding finding, FlyTick tick) {
        // Another boat or a shulker under the vehicle supports it without being a block
        if (exemptions.nearHardEntity()) {
            resetDetectors();
            return false;
        }

        final Check carrier = carrier(finding.id());
        if (carrier == null) return false;

        cleanTicks = 0;
        carrier.flag(finding.detail() + " | " + lag.describe() + " air=" + tick.airTicks());
        return true;
    }

    private Check carrier(char id) {
        return switch (id) {
            case 'A' -> player.checkManager.get(EntityFlyA.class);
            case 'B' -> player.checkManager.get(EntityFlyB.class);
            case 'C' -> player.checkManager.get(EntityFlyC.class);
            case 'D' -> player.checkManager.get(EntityFlyD.class);
            case 'E' -> player.checkManager.get(EntityFlyE.class);
            default -> null;
        };
    }

    private void rewardAll() {
        for (char id = 'A'; id <= 'E'; id++) {
            Check c = carrier(id);
            if (c != null) c.reward();
        }
    }
}
