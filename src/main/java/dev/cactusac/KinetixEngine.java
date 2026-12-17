package dev.cactusac;

/**
 * Vertikal-Prediction nach Vanilla-Physik (reines Java, kein Bukkit). Sagt vorher, welche Y-Geschwindigkeit ein
 * Spieler im naechsten Tick haben sollte, und daraus den Y-Wert. Ersetzt schrittweise die einzelnen Heuristiken
 * (Step, NoFall, HighJump, AirJump, LongJump) durch eine echte Simulation, wie sie Grim u. a. als
 * "PredictionEngine" nutzen (dort an PacketEvents gebunden und nicht uebernommen, siehe NOTICE.md). Diese Klasse
 * ist komplett eigenstaendig geschrieben, nur die zugrunde liegende Vanilla-Physik ist oeffentlich bekannt.
 *
 * Eine Instanz ist zustandslos bis auf das, was ihr explizit uebergeben wird: der Aufrufer haelt den
 * Bewegungszustand (siehe {@link State}) und ruft {@link #step(State, Input)} einmal pro Spieler-Tick auf.
 */
final class KinetixEngine {

    private KinetixEngine() { }

    static final double GRAVITY = 0.08;
    static final double AIR_DRAG = 0.98;
    static final double WATER_GRAVITY = 0.02;
    static final double WATER_DRAG = 0.8;
    static final double LAVA_GRAVITY = 0.02;
    static final double LAVA_DRAG = 0.5;
    static final double JUMP_BASE = 0.42;
    static final double JUMP_BOOST_PER_LEVEL = 0.1;
    static final double LEVITATION_PER_LEVEL = 0.05;
    static final double LEVITATION_CONVERGENCE = 0.2;
    static final double SLOW_FALLING_GRAVITY = 0.01;
    static final double MIN_VELOCITY = 0.003;

    enum Medium { AIR, WATER, LAVA }

    /** Vom Aufrufer gehaltener Bewegungszustand, Tick fuer Tick fortgeschrieben. */
    static final class State {
        double velocityY;
        boolean onGround;

        State(double velocityY, boolean onGround) {
            this.velocityY = velocityY;
            this.onGround = onGround;
        }
    }

    /** Was im naechsten Tick gilt (vom Aufrufer aus Bloecken/Effekten bestimmt). */
    static final class Input {
        Medium medium = Medium.AIR;
        boolean sprintJumping;        // springt in diesem Tick (onGround war true, jetzt nicht mehr)
        int jumpBoostLevel = -1;      // -1 = kein Effekt, sonst Amplifier (0 = Stufe I)
        int levitationLevel = -1;
        boolean slowFalling;
        boolean supported;            // Block/Boot/Shulker direkt darunter im naechsten Tick
        boolean collidedAbove;        // Kopf stoesst an (Decke)
        double knownVelocityY = Double.NaN; // gesetzt durch Server-Velocity/Explosion; ersetzt die Vorhersage fuer einen Tick
    }

    /** Fuehrt den Spieler einen Tick weiter. Gibt die erwartete neue Y-Geschwindigkeit zurueck (velocityY wird aktualisiert). */
    static double step(State s, Input in) {
        if (!Double.isNaN(in.knownVelocityY)) {
            s.velocityY = in.knownVelocityY;
            s.onGround = false;
            return s.velocityY;
        }
        if (in.sprintJumping) {
            double jump = JUMP_BASE;
            if (in.jumpBoostLevel >= 0) jump += JUMP_BOOST_PER_LEVEL * (in.jumpBoostLevel + 1);
            s.velocityY = jump;
            s.onGround = false;
            return s.velocityY;
        }
        if (in.levitationLevel >= 0) {
            double target = LEVITATION_PER_LEVEL * (in.levitationLevel + 1);
            s.velocityY += (target - s.velocityY) * LEVITATION_CONVERGENCE;
            s.onGround = in.supported;
            return s.velocityY;
        }
        double gravity = in.slowFalling ? SLOW_FALLING_GRAVITY : GRAVITY;
        double drag = AIR_DRAG;
        if (in.medium == Medium.WATER) {
            gravity = WATER_GRAVITY;
            drag = WATER_DRAG;
        } else if (in.medium == Medium.LAVA) {
            gravity = LAVA_GRAVITY;
            drag = LAVA_DRAG;
        }
        double v = s.velocityY;
        if (Math.abs(v) < MIN_VELOCITY && in.supported) v = 0;
        v = (v - gravity) * drag;
        if (in.collidedAbove && v > 0) v = 0;
        if (in.supported && v < 0) v = 0;
        s.velocityY = v;
        s.onGround = in.supported && v == 0;
        return v;
    }

    /** Hoehenaenderung, wenn aktuelle Geschwindigkeit v einen Tick lang wirkt (vor dem Abbremsen). */
    static double displacement(double v) {
        return v;
    }
}
