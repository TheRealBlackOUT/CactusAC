package ac.grim.grimac.checks.impl.prediction;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.LastInstance;

/**
 * CactusAC: Träger für Flug-artige Abweichungen der Prediction. Hat keinen eigenen Listener; {@link OffsetHandler}
 * ("Simulation") meldet hierüber, wenn die Abweichung überwiegend senkrecht und in der Luft ist. So lässt sich Fly in
 * punishments.yml getrennt von Speed behandeln (nur Alert und Rubberband, kein Kick).
 */
@CheckData(name = "Fly", stableKey = "cactusac.prediction.fly", description = "Airborne vertical movement differs from the predicted movement simulation", decay = 0.02)
public class FlyOffset extends Check {
    /** Reset whenever the physics layer flagged, read by FlyEngine to confirm the layers against each other. */
    public final LastInstance lastFlag;

    public FlyOffset(GrimPlayer player) {
        super(player);
        this.lastFlag = new LastInstance(player);
    }
}
