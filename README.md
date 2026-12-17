# CactusAC

Anti-cheat plugin for Paper 1.21.11, built on GrimAC.
**Status: alpha – expect bugs and false positives.**

## Features
- Combat: Reach, KillAura, Silent Aim, TriggerBot, MX Aim Constant, Criticals, AutoBlock (off by default)
- Movement: movement checks, Fly
- World: FastBreak, FarBreak, MultiBreak, Legit Scaffold, Room Culling (anti-freecam)
- Other: Packet Limiter, Inventory Dupe, StrongPearl
- Staff tools: `/flags`, `/acdebug`, `/letsfindyourbypass`

## Requirements
- Paper 1.21.11
- ProtocolLib (needed for Room Culling and some movement checks)

## Build

-  Build Requirements: JDK 21

```bash
# Linux / macOS
./gradlew build

# Windows
gradlew.bat build
```

Once the build finishes, you will find the compiled JAR file at:
`build/libs/CactusAC-1.0.0.jar`

# CactusAC

Anti-cheat plugin for Paper 1.21.11, built on GrimAC.
**Status: alpha – expect bugs and false positives.**

## Features
- Combat: Reach, KillAura, Silent Aim, TriggerBot, MX Aim Constant, Criticals, AutoBlock (off by default)
- Movement: movement checks, Fly
- World: FastBreak, FarBreak, MultiBreak, Legit Scaffold, Room Culling (anti-freecam)
- Other: Packet Limiter, Inventory Dupe, StrongPearl
- Staff tools: `/flags`, `/acdebug`, `/letsfindyourbypass`

## Requirements
- Paper 1.21.11
- ProtocolLib (needed for Room Culling and some movement checks)

## Build

** Build Requirements:** JDK 21

```bash
# Linux / macOS
./gradlew build

# Windows
gradlew.bat build
```

Once the build finishes, you will find the compiled JAR file at:
`build/libs/CactusAC-1.0.0.jar`

## License

GPL-3.0, see `LICENSE` and `NOTICE.md`.

## Note on the Use of AI

Claude Code by Anthropic was used to assist with the Grim implementation, as well as several custom checks and nerfs.
