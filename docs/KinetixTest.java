package dev.cactusac;

public class KinetixTest {
    static int fail = 0;
    static void check(boolean ok, String msg) { if (!ok) { fail++; System.out.println("FAIL: " + msg); } else System.out.println("ok:   " + msg); }
    static void close(double a, double b, double eps, String msg) { check(Math.abs(a - b) <= eps, msg + " (ist " + a + ", erwartet ~" + b + ")"); }

    public static void main(String[] args) {
        freeFallTerminalVelocity();
        jumpApex();
        jumpThenFallSymmetry();
        waterSinkSlower();
        slowFallingCaps();
        levitationConverges();
        groundSnapsToZero();
        ceilingStopsUpwardMotion();
        knownVelocityOverride();
        System.out.println(fail == 0 ? "ALLE TESTS OK" : fail + " FEHLER");
        System.exit(fail == 0 ? 0 : 1);
    }

    /** Bekannter Vanilla-Wert: die Grenzgeschwindigkeit im freien Fall ist -3.92 Blöcke/Tick (konvergiert aus 0). */
    static void freeFallTerminalVelocity() {
        KinetixEngine.State s = new KinetixEngine.State(0, false);
        KinetixEngine.Input in = new KinetixEngine.Input();
        double last = 0;
        for (int i = 0; i < 400; i++) last = KinetixEngine.step(s, in);
        close(last, -3.92, 0.005, "Freier Fall: Grenzgeschwindigkeit");
    }

    /** Sprung ohne Jump Boost: Standardsprunghoehe ist rund 1.2522 Bloecke (bekannter Vanilla-Wert). */
    static void jumpApex() {
        KinetixEngine.State s = new KinetixEngine.State(0, true);
        KinetixEngine.Input jump = new KinetixEngine.Input();
        jump.sprintJumping = true;
        jump.supported = false;
        double v = KinetixEngine.step(s, jump);
        check(Math.abs(v - 0.42) < 1e-9, "Sprung: Startgeschwindigkeit 0.42");
        double height = 0;
        KinetixEngine.Input air = new KinetixEngine.Input();
        air.supported = false;
        while (v > 0) {
            height += v;
            v = KinetixEngine.step(s, air);
        }
        close(height, 1.2522, 0.001, "Sprung: Scheitelhoehe ohne Jump Boost");
    }

    /** Ein Sprung ohne Boden darunter faellt immer weiter (keine automatische Landung ohne supported=true). */
    static void jumpThenFallSymmetry() {
        KinetixEngine.State s = new KinetixEngine.State(0, true);
        KinetixEngine.Input jump = new KinetixEngine.Input();
        jump.sprintJumping = true;
        double v = KinetixEngine.step(s, jump);
        int upTicks = 0;
        KinetixEngine.Input air = new KinetixEngine.Input();
        while (v > 0) {
            v = KinetixEngine.step(s, air);
            upTicks++;
        }
        check(upTicks > 0 && upTicks < 20, "Sprung: braucht eine plausible Tickzahl bis zum Scheitel (" + upTicks + ")");
        for (int i = 0; i < 20; i++) v = KinetixEngine.step(s, air);
        check(v < -1.0, "Sprung: faellt nach dem Scheitel ohne Boden weiter (" + v + ")");
    }

    /** Im Wasser ist die Sinkgeschwindigkeit deutlich geringer als im freien Fall. */
    static void waterSinkSlower() {
        KinetixEngine.State air = new KinetixEngine.State(0, false);
        KinetixEngine.Input inAir = new KinetixEngine.Input();
        for (int i = 0; i < 60; i++) KinetixEngine.step(air, inAir);

        KinetixEngine.State water = new KinetixEngine.State(0, false);
        KinetixEngine.Input inWater = new KinetixEngine.Input();
        inWater.medium = KinetixEngine.Medium.WATER;
        for (int i = 0; i < 60; i++) KinetixEngine.step(water, inWater);

        check(water.velocityY > air.velocityY, "Wasser: sinkt langsamer als freier Fall (Wasser " + water.velocityY + ", Luft " + air.velocityY + ")");
        close(water.velocityY, -0.08, 0.002, "Wasser: Grenzgeschwindigkeit rund -0.08/Tick");
    }

    /** Langsames Fallen (nur Schwerkraft 0.01 statt 0.08, gleicher Luftwiderstand) faellt deutlich langsamer als frei. */
    static void slowFallingCaps() {
        KinetixEngine.State s = new KinetixEngine.State(0, false);
        KinetixEngine.Input in = new KinetixEngine.Input();
        in.slowFalling = true;
        for (int i = 0; i < 600; i++) KinetixEngine.step(s, in);
        close(s.velocityY, -0.49, 0.005, "Langsames Fallen: Grenzgeschwindigkeit rund -0.49/Tick");
    }

    /** Levitation Stufe I zieht die Geschwindigkeit auf konstant +0.05 hoch. */
    static void levitationConverges() {
        KinetixEngine.State s = new KinetixEngine.State(-1.0, false);
        KinetixEngine.Input in = new KinetixEngine.Input();
        in.levitationLevel = 0;
        for (int i = 0; i < 100; i++) KinetixEngine.step(s, in);
        close(s.velocityY, 0.05, 0.001, "Levitation I: konvergiert auf 0.05/Tick");
    }

    /** supported=true bei abwaerts gerichteter Geschwindigkeit setzt sie auf 0 (Landung). */
    static void groundSnapsToZero() {
        KinetixEngine.State s = new KinetixEngine.State(-3.0, false);
        KinetixEngine.Input in = new KinetixEngine.Input();
        in.supported = true;
        double v = KinetixEngine.step(s, in);
        check(v == 0 && s.onGround, "Landung: Geschwindigkeit wird 0, onGround true");
    }

    /** collidedAbove stoppt eine Aufwaertsbewegung (Kopf stoesst an die Decke). */
    static void ceilingStopsUpwardMotion() {
        KinetixEngine.State s = new KinetixEngine.State(0.3, false);
        KinetixEngine.Input in = new KinetixEngine.Input();
        in.collidedAbove = true;
        double v = KinetixEngine.step(s, in);
        check(v == 0, "Decke: Aufwaertsgeschwindigkeit wird 0 (ist " + v + ")");
    }

    /** Eine vom Server gesetzte Geschwindigkeit (Explosion, Velocity-Paket) wird fuer genau einen Tick uebernommen. */
    static void knownVelocityOverride() {
        KinetixEngine.State s = new KinetixEngine.State(0, true);
        KinetixEngine.Input in = new KinetixEngine.Input();
        in.knownVelocityY = 1.2;
        double v = KinetixEngine.step(s, in);
        check(v == 1.2 && !s.onGround, "Server-Velocity: wird uebernommen, onGround false");
        KinetixEngine.Input next = new KinetixEngine.Input();
        double v2 = KinetixEngine.step(s, next);
        close(v2, (1.2 - KinetixEngine.GRAVITY) * KinetixEngine.AIR_DRAG, 1e-9, "Server-Velocity: danach wieder normale Physik");
    }
}
