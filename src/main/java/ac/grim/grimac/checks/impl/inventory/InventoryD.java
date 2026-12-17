package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.InventoryCheck;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.data.VehicleData;

import java.util.StringJoiner;

@CheckData(name = "InventoryD", stableKey = "grim.inventory.move_open", setback = 1, decay = 0.25)
public class InventoryD extends InventoryCheck {
    private int horseJumpVerbose;

    public InventoryD(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPredictionComplete(final PredictionComplete predictionComplete) {
        if (!predictionComplete.isChecked() ||
                predictionComplete.getData().isTeleport() ||
                player.getSetbackTeleportUtil().blockOffsets ||
                player.packetStateData.lastPacketWasTeleport ||
                player.packetStateData.isSlowedByUsingItem() ||
                System.currentTimeMillis() - player.lastBlockPlaceUseItem < 50L) {
            return;
        }

        if (player.hasInventoryOpen) {
            boolean inVehicle = player.inVehicle();
            boolean isJumping, isMoving;

            if (inVehicle) {
                VehicleData vehicle = player.vehicleData;

                // Will flag once if player open anything with pressed space bar
                isJumping = !vehicle.pendingJumps.isEmpty() && horseJumpVerbose++ >= 1;
                isMoving = vehicle.nextVehicleForward != 0 || vehicle.nextVehicleHorizontal != 0;
            } else {
                Vector3dm input = findInput(player.predictedVelocity);

                isJumping = player.predictedVelocity.isJump();
                isMoving = input != null && (input.getX() != 0 || input.getZ() != 0);
            }

            if (!isMoving && !isJumping) {
                reward();
                return;
            }

            if (flag()) {
                if (!isNoSetbackPermission())
                    closeInventory();

                StringJoiner joiner = new StringJoiner(" ");

                if (isMoving) joiner.add("moving");
                if (isJumping) joiner.add("jumping");
                if (inVehicle) joiner.add("inVehicle");

                alert(joiner.toString());
            }
        } else {
            horseJumpVerbose = 0;
        }
    }

    /**
     * CactusAC change: the original used a MoveVectorData subclass that our prediction engine does not create. Our engine
     * stores the chosen movement input in VectorData#input (propagated along lastVector), so we read it from there.
     */
    private Vector3dm findInput(VectorData vectorData) {
        while (vectorData != null) {
            if (vectorData.input != null) {
                return vectorData.input;
            }
            vectorData = vectorData.lastVector;
        }

        return null;
    }
}
