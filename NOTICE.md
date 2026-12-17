# NOTICE: Herkunft und Lizenzen

CactusAC enthält Ideen und teils neu geschriebenen Code aus mehreren Fremdprojekten. Ich bin kein Anwalt, das hier
ist eine Bestandsaufnahme, keine Rechtsberatung.

## Lizenz dieses Projekts

Weil CactusAC nach dem Lesen von GrimAC-Code (GPL-3.0) entstandene Teile enthält, wird das Projekt vorsorglich als
**GPL-3.0-Werk** behandelt. Der Lizenztext liegt in `LICENSE` (unverändert aus dem GrimAC-Projekt übernommen).

**Was das praktisch heißt:**
- Betreibst du CactusAC nur selbst auf deinem eigenen Server, ohne es an andere weiterzugeben, entstehen keine
  Pflichten aus der GPL.
- Gibst du CactusAC (Quellcode oder Jar) an andere weiter, auch an einen Mitadmin, muss der vollständige
  Quellcode unter GPL-3.0 mitgeliefert werden, und es dürfen nur Teile enthalten sein, deren Lizenz das erlaubt
  (alle Quellen in der Tabelle unten sind mit GPL-3.0 vereinbar).

## Herkunft der Teile

| Teil in CactusAC | Quelle | Lizenz | Bemerkung |
|---|---|---|---|
| `BreakCheck` (FarBreak, MultiBreak, FastBreak) | GrimAC, https://github.com/GrimAnticheat/Grim | GPL-3.0 | Idee, mit Bukkit-Events neu geschrieben |
| Gradle-Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/*`) | aus dem GrimAC-Projekt | Apache-2.0 (Gradle) | unverändert übernommen |
| `MXAimConstantCheck` | MX, https://github.com/kireiko-dev/MX-Project | Unlicense (gemeinfrei) | Idee/Mathematik, mit Anpassungen |
| `ChatSpamCheck`, `InventoryDupeCheck` | AvAAntiCheat, https://github.com/nsharp-collab/AvAAntiCheat | Apache-2.0 | Idee, neu geschrieben, Hinweis in den Dateikommentaren |
| `SilentAimCheck`, `AutoBlockCheck`, `LegitScaffoldCheck` | Rain Anticheat (Forge-Client-Mod, laut `mcmod.info` von Meowtils & MXproject) | GPL-3.0 (laut Originalprojekt) | siehe unten |
| Paketablauf der Schild-Probe in `SignProbe` | Paragon Anticheat (laut CactusAC-Autor Apache-2.0; hier nicht selbst geprüft), über den eigenen "Blackouts Mini Mod Blocker" | Apache-2.0 | Ablauf übernommen und neu geschrieben, Rest des Blockers vom CactusAC-Autor selbst; Apache-2.0 ist mit GPL-3.0 vereinbar |

## Rain Anticheat

Dem hochgeladenen Rain-Anticheat-Projekt lag nur eine leere Lizenzdatei bei. Laut Originalprojekt steht es unter
**GPL-3.0**; der CactusAC-Autor hat das im Originalprojekt nachgesehen, ich konnte es hier nicht selbst prüfen. GPL-3.0 ist mit der
Lizenz von CactusAC identisch, die drei abgeleiteten Module (`SilentAimCheck`, `AutoBlockCheck`,
`LegitScaffoldCheck`) dürfen deshalb mit dem Projekt weitergegeben werden. Die Urheber (laut `mcmod.info`
Meowtils & MXproject) bleiben genannt; Urheberhinweise des Originals nicht entfernen.

## Raum-Culling (RoomCull*.java)

Der Chunk-Codec (`RoomCullCodec`), die Paketanbindung (`RoomCullPacket`) und die Idee, Chunk-Pakete per ProtocolLib
asynchron umzuschreiben, folgen dem Aufbau von **Orebfuscator** (Imprex-Development/orebfuscator, GPL-3.0). Der
Code ist neu geschrieben (ohne Netty, mit eigener Sichtberechnung), die Vorgehensweise stammt von dort.
Die Sichtberechnung (Flood-Fill, Fenster, Klippen) ist eigene Arbeit.

## Einfache Movement-Checks (MovementChecks, TimerBlinkCheck)

Schwellenwerte und Ideen fuer Step (step-a), NoFall (groundspoof-a/b), Jesus (jesus-a/c/e), Spider (wallclimb-a),
Paket-Crits (criticals-a/b) und Blink/Timer (timer-d) stammen aus **LinoAC** (MIT-Lizenz). Der Code ist neu
geschrieben, weil die Originale an einem eigenen Messwert-Sammler haengen und nicht einzeln uebernommen werden koennen.

    MIT License

    Copyright (c) 2026 Lino

    Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
    documentation files (the "Software"), to deal in the Software without restriction, including without limitation
    the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software,
    and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all copies or substantial portions
    of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
    THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
    CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
    IN THE SOFTWARE.

## Paketbasierte Movement-Checks (PacketMovementChecks)

NoFall, Blink, Timer, HighJump, AirJump, LongJump, Strafe, NoWeb, NoClip und Velocity (keine Reaktion auf Rueckstoss)
folgen den Checks von **GuardianSRC** (MrQendyxz, GPL-3.0, https://github.com/mrqendyxz/GuardianSRC, Version 1.1.9
aus der uebergebenen ZIP). Ideen, Schwellenwerte und der Aufbau (Pakete in eine Warteschlange, Pruefung auf dem
Hauptthread, Evidenz-Puffer, Unterstuetzungs-Test ueber Kollisionsboxen) sind uebernommen, der Code ist neu auf
ProtocolLib und Bukkit geschrieben (das Original haengt an PacketEvents und eigenen Hilfsklassen). GuardianSRC steht
wie CactusAC unter GPL-3.0.

## ChestAura und BedAura (AuraChecks)

Eigene Umsetzung nach der allgemeinen Funktionsbeschreibung (Behaelter und Betten durch Bloecke oder ausser
Reichweite). Angeregt durch die Config-Beschreibung von FoxAddition (Lizenz ungeklaert); es wurde kein Code von
FoxAddition gelesen oder uebernommen.

## Vertikal-Prediction "Kinetix" (KinetixEngine)

Eigene, von Grund auf neu geschriebene Umsetzung der oeffentlich bekannten Vanilla-Bewegungsphysik (Schwerkraft,
Luftwiderstand, Wasser/Lava, Sprung, Levitation, langsames Fallen). Kein Code aus GrimAC oder einem anderen Projekt
uebernommen; die Formeln selbst sind Spielmechanik und nicht urheberrechtlich geschuetzt. Bewusst unter einem
eigenen Namen ("Kinetix*"), um die Abgrenzung zu den LinoAC- und GuardianSRC-Ableitungen (siehe oben) klar zu halten.
Geplant: schrittweise Ablösung der Einzel-Heuristiken in PacketMovementChecks (Step, NoFall, HighJump, AirJump,
LongJump) durch den Abgleich gegen diese Engine.

## Grim-Engine (src/main/java/ac/grim/grimac/**, dev/cactusac/host/**)

Die Prediction-Engine, die Checks, die Manager und die Bukkit-Anbindung von **GrimAC** (GrimAnticheat/Grim, GPL-3.0,
Lizenztext: `docs/LICENSE-GrimAC.txt`) sind als Quellcode in dieses Projekt uebernommen: `common` (583 Dateien) und der
Bukkit-Teil (38 Dateien). Die Dateien sind bis auf folgende Aenderungen unveraendert:
- Im Bukkit-Teil wurden alle Zugriffe auf `GrimACBukkitLoaderPlugin.LOADER` durch `dev.cactusac.host.EngineHost`
  ersetzt (47 Plugin-Zugriffe, 5 Methodenaufrufe), weil CactusAC das JavaPlugin ist.
- `GrimACBukkitLoaderPlugin` wurde nicht uebernommen, sondern als `dev.cactusac.host.EngineLoader` nachgebaut
  (gleicher Ablauf, Host-Plugin statt eigener Plugin-Klasse, Daten unter `plugins/CactusAC/grim/`).
- Beim Bauen werden alle eingepackten Pakete umbenannt (Shadow-Relocation): `ac.grim.grimac` wird zu
  `dev.cactusac.engine`, PacketEvents, Adventure, Cloud, Configuralize, HikariCP, fastutil und SnakeYAML liegen unter
  `dev.cactusac.libs.*`. Das verhindert Konflikte mit einem separat installierten GrimAC oder PacketEvents.

Die Quellen tragen die Urheberschaft der GrimAC-Autoren; Urheberhinweise in den Dateien duerfen nicht entfernt werden.
Die Pakete sind im Quellbaum bewusst nicht umbenannt, damit sich Aenderungen von Grim weiter vergleichen lassen.

**Als Maven-Abhaengigkeit** (werden mitgebaut): GrimAPI, grim-internal und grim-bukkit-internal Version 1.6.0.13
(GrimAnticheat/GrimAPI, MIT-Lizenz, Text: `docs/LICENSE-GrimAPI-MIT.txt`), PacketEvents, Cloud, Adventure, Configuralize,
HikariCP, fastutil, SnakeYAML. Deren Lizenzen habe ich nicht einzeln geprueft; sie liegen in den jeweiligen Jars.


## Paragon Anticheat (SignProbe)

Der Paketablauf der Schild-Probe (Schild per Paket, Marker-Zeile, Antwort über `UPDATE_SIGN`) stammt ursprünglich aus
Paragon Anticheat, laut CactusAC-Autor unter **Apache-2.0**. `SignProbe` ist neu geschrieben und verändert (Kontroll-Schild,
Keybind-Probe, zufällige Marker, andere Paket-Schicht). Apache-2.0 verlangt bei übernommenen Teilen: Lizenztext
beilegen, vorhandene Urheber- und NOTICE-Hinweise des Originals behalten, Änderungen kenntlich machen. Der Kopfkommentar
von `SignProbe.java` nennt Herkunft und Änderungen. **Noch zu tun:** Apache-2.0-Lizenztext als
`docs/LICENSE-ParagonAC-Apache-2.0.txt` ablegen und einen eventuellen Urheberhinweis aus dem Original in die Datei übernehmen.

## LightningGrim (WallHit, EntityPierce, Inventory-Checks)

WallHit, EntityPierce und die Inventory-Checks A–E und G stammen aus dem Fork **LightningGrim** (GPL-3.0, Grim-Fork). CactusAC steht ebenfalls unter GPL-3.0,
die Übernahme ist damit lizenzkompatibel. Der Code wurde an unseren Grim-Stand angepasst und an mehreren Stellen geändert (InventoryB, InventoryD, InventoryE,
InventoryCheck, Reach, siehe DOKUMENTATION.md). Urheberhinweise der Originaldateien bleiben bei den Klassen. **Noch zu tun:** Name und Repository des Fork-Autors hier
eintragen, falls du sie hast (in der Zip steht kein eigener Autor, die README ist die von GrimAC).
