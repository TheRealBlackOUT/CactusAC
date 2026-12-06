# CactusAC

CactusAC is an anti-cheat plugin for modern Minecraft versions. It aims to ensure fair gameplay by implementing the following fixes and nerfs:

- StrongPearl
- FastBreak
- FarBreak
- MultiBreak
- Reach
- KillAura
- Packet Limiter
- Room Culling (Anti Freecam)
- Movement Checks
- Silent Aim
- MX Aim Constant
- TriggerBot
- Inventory Dupe
- Legit Scaffolld
- AutoBlock
- Multi mine

## Build

**Requirements:** JDK 21

```bash
# Linux / macOS
./gradlew build

# Windows
gradlew.bat build
```

Once the build finishes, you will find the compiled JAR file at:
`build/libs/CactusAC-1.0.0.jar`

## Note on the Use of AI

Claude Code by Anthropic was used to assist with the Grim implementation, as well as several custom checks and nerfs.
