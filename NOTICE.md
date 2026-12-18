# NOTICE: Attribution and Licenses

CactusAC incorporates ideas or code derived from the following projects.

## Project License

CactusAC is distributed under **GPL-3.0**. The GPL-3.0 license text is available in `LICENSE`.

If CactusAC is distributed, whether as source code or a JAR, the complete corresponding source code must be provided under GPL-3.0, subject to the compatible licenses listed below.

## Source Attribution

| Component in CactusAC | Source | License | Notes |
|---|---|---|---|
| `BreakCheck` (FarBreak, MultiBreak, FastBreak) | [GrimAC](https://github.com/GrimAnticheat/Grim) | GPL-3.0 | The concepts are implemented using newly written Bukkit event code. |
| Gradle Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/*`) | GrimAC project | Apache-2.0 (Gradle) | Used from the GrimAC project. |
| `MXAimConstantCheck` | [MX Project](https://github.com/kireiko-dev/MX-Project) | Unlicense | Idea and mathematics adapted for CactusAC. |
| `ChatSpamCheck`, `InventoryDupeCheck` | [AvAAntiCheat](https://github.com/nsharp-collab/AvAAntiCheat) | Apache-2.0 | Concepts were reimplemented. Attribution is also included in source-file comments. |
| `SilentAimCheck`, `AutoBlockCheck`, `LegitScaffoldCheck` | Rain Anticheat Forge client mod; original metadata lists Meowtils and MXproject | GPL-3.0 | Reimplemented modules; original attribution must remain in place. |

## GrimAC

CactusAC uses source code from [GrimAC](https://github.com/GrimAnticheat/Grim), including its prediction engine, checks, managers, and Bukkit integration.

- The `common` and Bukkit source trees are included under their original package structure.
- Attribution comments and copyright notices in the original files are preserved.
- In the Bukkit integration, loader plugin references are routed through `dev.cactusac.host.EngineHost` and `dev.cactusac.host.EngineLoader` so CactusAC can serve as the host JavaPlugin.
- Build-time Shadow relocation maps `ac.grim.grimac` to `dev.cactusac.engine` and relocates third-party libraries to `dev.cactusac.libs.*` to avoid conflicts with separate GrimAC or PacketEvents installations.

The corresponding GrimAC license is provided in `docs/LICENSE-GrimAC.txt`.

## Rain Anticheat

Rain Anticheat is GPL-3.0 licensed according to the original project. CactusAC includes the newly written modules `SilentAimCheck`, `AutoBlockCheck`, and `LegitScaffoldCheck`, based on concepts from Rain Anticheat. The original authors identified by the project metadata, Meowtils and MXproject, are attributed above.

## Room Culling

The `RoomCull*.java` components are based on the general architecture of Orebfuscator ([Imprex-Development/orebfuscator](https://github.com/Imprex-Development/Orebfuscator), GPL-3.0).

CactusAC uses newly written code for the chunk codec, ProtocolLib packet integration, and asynchronous packet rewriting. The visibility calculation, including flood fill, window, and cliff handling, is original CactusAC work.

## Movement Checks

Several movement thresholds and concepts originate from **LinoAC**, distributed under the MIT License. CactusAC contains independent implementations adapted to its own packet and event system.

```text
MIT License

Copyright (c) 2026 Lino

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## Packet Movement Checks

The packet-based movement checks for NoFall, Blink, Timer, HighJump, AirJump, LongJump, Strafe, NoWeb, NoClip, and Velocity are based on concepts and thresholds from [GuardianSRC](https://github.com/mrqendyxz/GuardianSRC), version 1.1.9, GPL-3.0.

CactusAC provides independent implementations for ProtocolLib and Bukkit, including packet queues, main-thread evaluation, evidence buffers, and collision-box support checks.

## Aura Checks

`ChestAuraCheck` and `BedAuraCheck` are original CactusAC implementations based on the general public description of container and bed reach behavior. They were not derived from source code in FoxAddition.

## Kinetix Engine

`KinetixEngine` is an original CactusAC implementation of vanilla movement behavior, including gravity, drag, water and lava movement, jumping, Levitation, and Slow Falling.

No source code was copied from GrimAC or other projects.

## LightningGrim

The WallHit and EntityPierce checks, and Inventory checks A-E and G, are derived from the LightningGrim fork of GrimAC, which is GPL-3.0 licensed. The implementations were adapted to CactusAC and modified where required. Original source attribution remains in the relevant classes.

## Build Dependencies

The build includes the following dependencies: GrimAPI, grim-internal, grim-bukkit-internal 1.6.0.13, PacketEvents, Cloud, Adventure, Configuralize, HikariCP, fastutil, and SnakeYAML.

- GrimAPI, grim-internal, and grim-bukkit-internal are distributed under MIT; the license text is provided in `docs/LICENSE-GrimAPI-MIT.txt`.
- Third-party dependency license texts are supplied in the corresponding dependency JARs.
