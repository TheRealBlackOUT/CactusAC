# Known Issues

Last updated: 2026-12-18. This is an alpha release; most changes have been built but not yet verified on a live server.

## Open

| Date | Issue | Notes |
|---|---|---|
| 2026-12-17 | Console error at startup: `grim-datastore failed to initialise storage - falling back to disabled` (`ClassNotFoundException: ac.grim.grimac.api.storage.model.VerboseFormat`) | Class names referenced by the engine's storage bindings are not updated by the package relocation. Persistent violation storage is disabled; checks are not affected. |
| 2026-12-18 | ProtocolLib is still required | Used by Room Culling and part of the movement checks. Migration to PacketEvents is planned. |

## Unverified

Implemented and compiled, but not yet tested on a server.

| Area | What to verify |
|---|---|
| FlyH | False positives while jumping, in water and with elytra; detection of hovering, ascending and slow falling |
| Fly score board (10-tick window) | Grim combined with a pattern check confirms reliably; FlyH alone does not |
| Setback without upward velocity | Full fall damage after a setback; knockback is preserved |
| Combat score and ghost hits | Normal PvP must not trigger; KillAura and Reach should |
| Criticals and mini-crit detection | False positives on stairs, slabs, carpets and after knockback |
| Reach statistics | A tightened limit (3.1) may affect players with precise spacing; under review |
| `/flags`, `/acdebug`, `/letsfindyourbypass` | Menu, teleport, recording and comment, output in `bypass-records/` |
| Anti-Xray (engine mode 1) | Apply the generated settings in the Paper config and verify |

## Fixed

| Date | Change | Status |
|---|---|---|
| 2026-12-18 | FlyH: inverted comparison in the fall acceleration check caused every normal fall to count as suspicious | Unverified |
| 2026-12-18 | FlyH: `gravityViolations` and `oscillationTicks` were never incremented | Unverified |
| 2026-12-18 | Combat: repeated flags of a single check could confirm on their own; now requires Grim or at least two different checks | Unverified |
| 2026-12-18 | Removed the legacy FlyCheck and its packet hook to avoid duplicate flags | Unverified |
| 2026-12-18 | Rotation, steer input and F3+N now use PacketEvents instead of ProtocolLib | Unverified |
| 2026-12-18 | `.gitignore` covers build output, `javac.*` files and runtime data | Verified |
