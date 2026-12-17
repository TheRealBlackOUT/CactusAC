package ac.grim.grimac.checks.impl.fly;

/** One result of a fly detector. {@code id} selects the check (A to G) the finding is reported on. */
public record FlyFinding(char id, String detail) {
}
