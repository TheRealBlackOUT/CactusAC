# CactusAC: ausführliche Dokumentation (Entwicklungsnotizen)

Paper-Plugin für Minecraft 1.21.11 (Java 21).

## Was es macht

- Kickt Spieler mit Meteor Client oder LiquidBounce beim Join (Client-Brand und Plugin-Kanäle).
- Bypass-Liste in `plugins/CactusAC/bypass.txt`, verwaltet per `/ac bypass add|delete|list`.
  Bypass-Spieler werden nie gescannt und nie gekickt.
- Zusätzlich bekommt jeder mit der Permission `cactusac.staff` automatisch Bypass (z. B. über eine
  LuckPerms-Gruppe), in CactusAC und über die Exempt-Permissions auch in Grim, MX und Anti-Xray.
- Das gilt auch für jeden mit `cactusac.admin` (abschaltbar mit `bypass.admins: false` in der config.yml).
  `cactusac.admin` hat Standard `op`, Ops sind damit ebenfalls ausgenommen.
- Gibt Bypass-Spielern beim Join die Exempt-Permissions von Grim, MX und Paper-Anti-Xray
  (Liste unter `bypass.permissions` in der config.yml).
- Staff-Alerts in Grün (`[CactusAC]`, Permission `cactusac.alerts`).
- Kick-Screen: `Kicked by CactusAC` + Meldung.
- `/ac kick <spieler>` für Grim und MX, damit alle Kicks gleich aussehen.
- Alert, wenn jemand ohne `cactusac.spectate` in den Spectator-Modus wechselt.
- **Speed-Check** (`SpeedCheck`): Horizontaltempo über ein gleitendes 20-Tick-Fenster gegen den echten MOVEMENT_SPEED-Wert,
  mit Setback auf die letzte saubere Position. Auf Eis gilt ein höheres Limit statt einer Ausnahme.
- **KillAura-Checks** (`CombatCheck`): Reach, Blickwinkel, Treffer durch Wände, mehrere Ziele im selben Tick,
  Angriff während Item-Nutzung, Trefferrate.
- **Silent-Aim-Alert (`SilentAimCheck`)**: portiert aus der Client-Mod *Rain Anticheat*
  (`KillauraCheck`, nur die "silent(snap)"-Komponente). Nur Alert, nie ein Kick.
- **AutoBlock-Alert (`AutoBlockCheck`)**: portiert aus *Rain Anticheat* (`AutoBlockCheck.java`). Nur Alert.
- **Legit-Scaffold-Alert (`LegitScaffoldCheck`)**: portiert aus *Rain Anticheat* (`LegitScaffoldCheck.java`). Nur Alert.
- **Scaffold, nicht legit (`ScaffoldCheck`)**: Block unter den eigenen Füßen ohne gültiges Ziel und ohne Sneak
  in den letzten Sekunden. Eigene VL mit Auto-Kick bei 100, Ausnahmen über `/ac kickexempt`.
- **Chat-Spam-Alert (`ChatSpamCheck`)**: portiert aus *AvAAntiCheat* (`ChatCheck.java`, Apache-2.0). Nur Alert.
- **Inventory-Dupe-Alert (`InventoryDupeCheck`)**: portiert aus *AvAAntiCheat* (`DupeCheck.java`, Apache-2.0). Nur Alert.
- **MX Aim-Constant-Alert (`MXAimConstantCheck`)**: portiert aus *MX* (`AimConstantCheck.java`, Unlicense). Nur Alert.
- **Mod-Erkennung beim Join** (`SignProbe`, Rückfall `ModProbe`): erkennt clientseitige Mods (Freecam in Cheat Utils)
  über Translation-Keys und optional Keybinds. Kick mit `No hacked clients are allowed`.

## Bauen

Mit dem mitgelieferten Gradle-Wrapper, ohne eigene Gradle-Installation:

```
./gradlew build          # Linux/macOS
gradlew.bat build        # Windows
```

Die Jar liegt danach in `build/libs/CactusAC-1.0.0.jar` und kommt in `plugins/`. Voraussetzung ist nur JDK 21,
der Wrapper lädt beim ersten Lauf automatisch Gradle 9.8.2 herunter (braucht dafür einmalig Internetzugang zu
`services.gradle.org`). Der Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`) stammt
unverändert aus dem GrimAC-Projekt (Apache-2.0-Lizenz des Gradle-Wrapper-Skripts selbst), das dieselbe
Gradle-Version nutzt; ich konnte ihn hier nicht selbst ausführen, weil meine Umgebung nicht an
`services.gradle.org` herankommt.

Mit eigener Gradle-Installation geht alternativ weiterhin `gradle build` (Gradle 8.x oder neuer, JDK 21).

## Ein Befehl: /cactusac (Aliase /ac, /cac)

| Unterbefehl | Zweck | Permission |
|---|---|---|
| `/ac help` | Übersicht | keine |
| `/ac status` | Module, Bypass-Anzahl, Zustand von Grim, MX, ProtocolLib | `cactusac.admin` |
| `/ac info <spieler>` | Ping, Modus, Client-Brand, Bypass, VL | `cactusac.admin` |
| `/ac vl <spieler> [reset]` | VL anzeigen oder zurücksetzen | `cactusac.admin` |
| `/ac alerts` | eigene CactusAC-Alerts an/aus | `cactusac.alerts` |
| `/ac bypass add\|delete <name\|uuid>` / `bypass list` | Bypass-Liste | `cactusac.bypass` (Standard: niemand, Konsole darf immer) |
| `/ac kickexempt add\|remove <name\|uuid>` / `kickexempt list` | Spieler von VL-Auto-Kicks ausnehmen (z. B. hoher Ping); Checks/Alerts laufen weiter | `cactusac.admin` |
| `/ac kick <spieler>` | Kick mit CactusAC-Screen (für Grim/MX-Punishments) | `cactusac.admin` |
| `/ac probe <spieler>` | Test der Mod-Erkennung, kein Kick | `cactusac.admin` |
| `/ac godmode` / `godmode spectator` | Staff-Geist (Creative, Hotbar) bzw. Spectator; unsichtbar für Nicht-Godmode-Spieler, leicht durchsichtig für andere im Godmode | `cactusac.godmode` (Standard: OP) |
| `/ac godmode noclip` | Wechsel Creative <-> Spectator im Geist-Modus (durch Wände fliegen) | `cactusac.godmode` |
| F3+N (Client) | wie `/ac godmode` bzw. `noclip`: leitet `/gamemode spectator\|creative` auf den Godmode um, ohne Op. Schalter `godmode.f3-spectator`, braucht ProtocolLib (meldet dem Client Op-Level 2, experimentell) | `cactusac.godmode` |
| `/ac godmode vein <erz> [größe]` | versteckten Erz-Honeypot an dem Block platzieren, auf den du schaust | `cactusac.godmode` |
| `/ac godmode clear` | alle Honeypots zurücksetzen | `cactusac.godmode` |
| `/ac antixray` | schreibt antixray-ores.yml mit allen Erzen | `cactusac.admin` |
| `/ac reload` | Config und bypass.txt neu laden | `cactusac.admin` |
| `/ac grim <befehl>` | leitet an `/grim` weiter (alerts, profile, log, history, spectate, verbose, version, reload ...) | `cactusac.admin` + Grim-Rechte |
| `/ac mx <befehl>` | leitet an `/mx` weiter (alert, info, log, stats, punish, reload ...) | `cactusac.admin` + MX-Rechte |

Weiterleitung: Der Befehl läuft mit den Rechten des Absenders. Tab-Completion von Grim und MX funktioniert auch über `/ac`.

## Grim und MX anbinden

In den Punishment-Einstellungen von Grim und MX bei hoher Schwelle den Konsolenbefehl
`cactusac kick %player%` eintragen, bei niedriger Schwelle nur Alert.
Das genaue Format der Befehlszeilen steht in der Doku der beiden Plugins.

## Anti-Xray für jedes Erz (Paper, Engine-Mode 2)

Die Erzliste hängt von der Server-Version ab. Deshalb erzeugt `/ac antixray` die Liste aus den Blöcken,
die dein Server tatsächlich kennt (alle Blöcke mit `_ore` im Namen, plus `ancient_debris`) und schreibt sie nach
`plugins/CactusAC/antixray-ores.yml`, getrennt nach Overworld und Nether.

**Overworld** (`config/paper-world-defaults.yml`):

```yaml
anticheat:
  anti-xray:
    enabled: true
    engine-mode: 2
    max-block-height: 320
    update-radius: 2
    lava-obscures: true
    use-permission: true
    hidden-blocks: <overworld.hidden-blocks aus antixray-ores.yml>
    replacement-blocks: <overworld.replacement-blocks aus antixray-ores.yml>
```

**Nether**: eigene Werte in der `paper-world.yml` im Ordner der Nether-Welt (der genaue Pfad hängt von deiner
Paper-Version ab, im Zweifel in der Paper-Doku nachsehen):

```yaml
anticheat:
  anti-xray:
    enabled: true
    engine-mode: 2
    hidden-blocks: <nether.hidden-blocks aus antixray-ores.yml>
    replacement-blocks: <nether.replacement-blocks aus antixray-ores.yml>
```

Fallback-Liste Overworld, falls du die Datei nicht erzeugen willst: `coal_ore`, `deepslate_coal_ore`, `iron_ore`,
`deepslate_iron_ore`, `copper_ore`, `deepslate_copper_ore`, `gold_ore`, `deepslate_gold_ore`, `redstone_ore`,
`deepslate_redstone_ore`, `lapis_ore`, `deepslate_lapis_ore`, `diamond_ore`, `deepslate_diamond_ore`,
`emerald_ore`, `deepslate_emerald_ore`. Nether: `nether_gold_ore`, `nether_quartz_ore`, `ancient_debris`.

## Wichtig

- `online-mode=true` muss gesetzt sein, sonst kann sich jeder als ein Name aus der Bypass-Liste einloggen.
- Die Brand-Erkennung ist leicht zu umgehen (Meteor kann die Brand fälschen). Grim und MX müssen den Rest abfangen.
- Die Permission-Namen `grim.exempt` und `mx.bypass` bitte gegen die installierten Versionen prüfen.
- `bypass.txt` liegt im Klartext. Dateirechte so setzen, dass nur der Server-User schreiben darf.
- **Mod-Erkennung zuerst testen:** `/cactusac probe <spieler>` mit einem Client mit und ohne Cheat Utils.
  Der Schild-Editor blitzt dabei kurz auf. Falls das Ergebnis nicht stimmt, `probe.enabled: false` setzen.
- Speed und KillAura sind Heuristiken. Erst beobachten (Alerts), dann `kick-vl` einstellen.
- Der Code wurde nicht kompiliert (keine Verbindung zum Paper-Repository in der Entstehungsumgebung).
  Beim ersten Build können kleine Anpassungen nötig sein.

## Was aus Cheat Utils 3.19.3 (MC 26.3) bekannt ist

- Die Mod ist rein clientseitig (`environment: client`), sendet keine eigenen Plugin-Kanäle und
  ändert die Client-Brand nicht. Der Server sieht sie nur über Verhalten oder über die Translation-Probe.
- Die Sprachdatei enthält nur `key.zergatul.cheatutils.reserved0` bis `reserved29` und die Kategorie
  `key.category.cheatutils.common`. Es gibt keine Keys pro Modul, deshalb lässt sich nur die Installation
  erkennen, nicht das einzelne Modul.
- Freecam ändert nur die Kamera und friert die Spielerbewegung ein. Im Netzwerkverkehr ist es unsichtbar.
- Speed ist `MovementHack` (Faktor auf den Eingabevektor und die Sprunghöhe, Anti-Knockback, Anti-Push).
- KillAura hat: Reichweiten-Override, Angriff auf alle Ziele (`attackAll`), automatische Rotation,
  maximale Winkel, Option, nicht während Item-Nutzung anzugreifen.

## Alles in einer Jar

CactusAC kann Grim und MX nicht als Code in sich aufnehmen, jedes Plugin braucht seine eigene `plugin.yml`.
Stattdessen lassen sich beide Jars **einbetten**: Lege sie vor dem Build in `src/main/resources/bundled/`.
Beim ersten Start kopiert CactusAC sie nach `plugins/` (nur wenn sie dort noch nicht vorhanden sind) und
schreibt eine Warnung ins Log. Danach den Server einmal neu starten. Zum Abschalten: `bundled.install: false`.

Hinweise: Vorhandene Jars werden nie überschrieben, ein Update braucht daher erst das Löschen der alten Datei.
Grim steht unter GPL-3.0; das Einbetten ist nur für den privaten Gebrauch gedacht. MX steht unter Unlicense.

## Einheitlicher Auftritt: Konfiguration von Grim und MX

Damit Alerts, Kicks und Bypass überall gleich aussehen:

**Grim** (`plugins/GrimAC/messages/en.yml`, bzw. die Sprachdatei, die du nutzt):

```yaml
prefix: "&a[CactusAC] &8»"
```

**Grim** (`punishments.yml`): Kick-Befehl statt eigener Strafe. Format je Zeile: `<Schwelle>:<Intervall> <Befehl>`.
Beispiel für die Gruppe `Simulation` (Schwellen selbst anpassen, erst beobachten):

```yaml
    commands:
      - "100:40 [alert]"
      - "1:1 [log]"
      - "300:300 cactusac kick %player%"
```

**MX** (`plugins/MX/config.yml`):

```yaml
banCommand: "cactusac kick %player%"
alertMsg: "&a[CactusAC] &e%player% &8>>&c %check% &7(&c%component%&7) &8%info% &f[%vl%/%vlLimit%]"
bypass: "mx.bypass"
interactSpell: false
```

Hinweise aus der Prüfung des MX-Codes: `/mx log` und `/mx activity` laden Daten zu `paste.mineland.net` hoch,
nur wenn ein Admin sie ausführt. MX braucht ProtocolLib und ist gegen Paper 1.16.5 gebaut; die Funktion unter 1.21.11 ist ungeprüft.
Grim steht unter GPL-3.0, MX unter Unlicense.

## Xray-Muster und Godmode

- `XrayCheck` meldet (nur Alert, kein Kick), wenn jemand versteckte Erze abbaut, besonders wenn er zwischen zwei Erzen
  auffällig direkt gräbt. Erze neben Luft, Glas oder Wasser zählen nicht. Bypass-Spieler werden nicht geprüft.
- `GodMode` hat zwei Varianten. **Geist** (`/ac godmode`, Standard): Creative mit Flug und Hotbar. Unsichtbarkeit plus ein
  gemeinsames Team ("sieht befreundete Unsichtbare") lassen Godmode-Spieler sich leicht durchsichtig sehen; alle anderen
  Spieler bekommen dich per `hidePlayer` gar nicht gesendet (auch nicht in der Tab-Liste). Dein Inventar wird vorher in
  `plugins/CactusAC/godmode/` gesichert und beim Beenden (oder nach einem Absturz beim nächsten Join) zurückgegeben.
  Hotbar: acht Erz-Items (Rechtsklick auf einen Block platziert dahinter einen versteckten Honeypot-Vein, Sneaken = größer)
  und auf Slot 9 ein Noclip-Schalter (Ender-Auge). Creative kann in Vanilla nicht durch Blöcke fliegen, das kann nur der
  Spectator-Modus. Der Schalter (oder `/ac godmode noclip`) wechselt deshalb zwischen Creative und Spectator, mit
  demselben Inventar und derselben Unsichtbarkeit. Im Spectator ist die Hotbar nicht nutzbar, zurück geht es per
  `/ac godmode noclip`.
  Im Geist-Modus: keine Drops, keine Kisten, kein PvP. **Spectator** (`/ac godmode spectator`): Vanilla-Spectator,
  fliegt durch Blöcke, ohne nutzbare Hotbar; Veins per `/ac godmode vein <erz> [größe]`.
- Veins sind Honeypots: Wer sie abbaut, löst einen Alert aus und bekommt keine Drops. Die Liste der Honeypots liegt
  nur im Speicher; `/ac godmode clear` setzt sie zurück.

## Rechte ohne OP

Alle Befehle funktionieren auch ohne OP, wenn die Permissions vergeben sind (zum Beispiel mit LuckPerms):

| Permission | Wofür |
|---|---|
| `cactusac.godmode` | `/ac godmode` (Geist, Noclip, Spectator, Veins) |
| `cactusac.alerts` | Alerts sehen, `/ac alerts` |
| `cactusac.admin` | `status`, `info`, `vl`, `kick`, `probe`, `antixray`, `reload`, `grim`, `mx` |
| `cactusac.bypass` | Bypass-Liste verwalten (sehr mächtig, sparsam vergeben) |
| `cactusac.staff` | Automatischer Bypass in allen Checks (für eine LuckPerms-Staff-Gruppe, Standard: niemand) |
| `cactusac.spectate` | Spectator-Wechsel ohne Alert |
| `cactusac.*` | alle oben |

Wer keins davon hat, bekommt bei `/cactusac` nur "Keine Berechtigung". Der Godmode braucht kein OP und keine
Gamemode-Rechte, weil das Plugin den Spielmodus selbst setzt. `/ac grim ...` und `/ac mx ...` brauchen zusätzlich
die Rechte von Grim bzw. MX, weil der Befehl mit den Rechten des Absenders läuft.

## Silent-Aim-Check (portiert aus Rain Anticheat)

Du hast den Quellcode von **Rain Anticheat** hochgeladen, einer Forge-1.8.9-Client-Mod, die andere Spieler
auf Cheats beobachtet (`first.rain.anticheat`, Autoren laut `mcmod.info`: Meowtils & MXproject). Es ist kein
Server-Plugin, sondern ein Client-Mod mit eigener GUI und Nametag-Overlay, deshalb konnte ich sie nicht einbetten
wie Grim oder MX. Portiert ist nur die Erkennungslogik aus `KillauraCheck.java`, als eigenes, serverseitiges Modul.

**Was übernommen wurde:** die "silent(snap)"-Komponente — im Original als die genaueste beschrieben, mit Alert
schon beim 3. Treffer. Sie erkennt einen plötzlichen Blickwinkel-Sprung, der ohne vorheriges Zielen exakt in die
Hitbox eines nahen Spielers einrastet. Das ist das Muster von Silent Aim: Die eigene Kamera des Cheaters bewegt
sich nicht, nur die gesendete Rotation springt. Der Server hat dafür genauere Daten als der Original-Client (der
nur quantisierte, interpolierte Pakete sieht), die Logik wurde entsprechend auf `PlayerMoveEvent` umgesetzt, nicht
wörtlich übernommen.

**Was NICHT übernommen wurde:** die Komponenten `silent(track)`, `movement(fix)`, `movement(lock)` und
`movement(sprint)` aus `KillauraCheck.java`. Die brauchen im Original enge Kalibrierung gegen echtes
Spielerverhalten (z. B. Mittelwert-Fenster über 12 Ticks mit mehreren Geschwindigkeits- und Bodenbedingungen).
Das ohne Testserver zu portieren, hätte ein hohes Risiko für Fehlalarme, deshalb habe ich nur den am klarsten
dokumentierten und in sich geschlossenen Teil übernommen. Auch `AutoBlockCheck.java` und `LegitScaffoldCheck.java`
aus dem Upload wurden nicht einbezogen (Autoblock/Scaffold-Erkennung, eigenständige Module, bei Bedarf separat portierbar).

**Lizenz:** Dem Upload lag nur eine leere Lizenzdatei bei; laut Originalprojekt ist Rain Anticheat GPL-3.0
(Details in `NOTICE.md`). Das passt zur Lizenz von CactusAC.

## AutoBlock- und Legit-Scaffold-Check (ebenfalls aus Rain Anticheat portiert)

Beide ebenfalls reine Alerts, kein Kick.

**AutoBlock** (`AutoBlockCheck.java` im Original): zählt, wie lange ein Spieler ohne Unterbrechung blockt
UND dabei exakt auf einen anderen Spieler ausgerichtet bleibt. Legitimes Blocken wechselt Dauer und Ziel,
AutoBlock-Module halten das künstlich lange und exakt. Umsetzung: Da Paper kein direktes "blockt gerade"-Event
hat, wird `Player#isBlocking()` jeden Tick abgefragt (`autoblock.fail-ticks`, Standard 10).

**Legit Scaffold** (`LegitScaffoldCheck.java` im Original): erkennt Scaffold-Bridging mit nachgemachtem
Sneak-Place-Muster, bei dem die Sneak-Dauer vor jedem Platzieren künstlich kurz und über mehrere Platzierungen
hinweg immer gleich ist, kombiniert mit einem Schwert-Schwung direkt am Übergang. Umsetzung: Sneak-Start/-Ende
über `PlayerToggleSneakEvent`, der letzte Schwung über `EntityDamageByEntityEvent` (erfasst damit den praxisrelevanten
Fall "schlägt während des Bridgens", nicht jeden reinen Arm-Schwung ohne Treffer wie im Original). Schwellen unter
`legitscaffold.*`.

Beide sind wie der Silent-Aim-Check 1:1 vom Prinzip her übernommen, aber für Paper/Bukkit-Events neu geschrieben,
nicht Zeile für Zeile aus dem Forge-Original übersetzt (das Original arbeitet mit internen Minecraft-Feldern wie
`field_70173_aa`, die es als Bukkit-Plugin nicht gibt).

## Nicht-legit-Scaffold und Auto-Kick bei VL 100

`ScaffoldCheck` ist die Abgrenzung zu `LegitScaffoldCheck`: Dort geht es um nachgemachtes, aber vorhandenes
Sneak-Timing. Hier geht es um Platzierungen, die ein Vanilla-Client so gar nicht senden könnte. Ein Flag
braucht alle drei Bedingungen:

1. Der platzierte Block landet direkt unter den eigenen Füßen (klassisches Bridging).
2. Der Spieler hat in den letzten `scaffold.sneak-grace-seconds` (Standard 3) nicht gesneakt.
3. Ein Raycast aus den Augen (`scaffold.reach`, Standard 5 Blöcke) trifft keine Blockfläche in der Nähe der
   Platzierung. Legitim kann nur dort platziert werden, wo der Blick tatsächlich eine Fläche trifft.

Jeder Treffer gibt `scaffold.weight` (Standard 25) VL, mit eigenem Decay (`scaffold.vl-decay`, 2/s) und einer
eigenen Schwelle `scaffold.kick-vl` (Standard 100) — unabhängig vom allgemeinen `kick-vl` oben, das für Speed
und KillAura gilt.

**Auto-Kick-Ausnahmen:** `/ac kickexempt add <name|uuid>` nimmt einen Spieler von allen VL-basierten Auto-Kicks
aus (aktuell: `ScaffoldCheck`). Die Alerts laufen für ihn weiter, nur der automatische Kick nicht — gedacht für
Spieler mit hohem Ping, bei denen das Raycast-Ziel durch die Latenz öfter danebenliegt. Die Liste liegt in
`plugins/CactusAC/kickexempt.txt`, genauso aufgebaut wie `bypass.txt`, aber mit anderer Bedeutung: Bypass nimmt
von JEDEM Check aus, Kick-Exempt nur vom automatischen Kick.

## Aus AvAAntiCheat portiert (Apache-2.0, github.com/nsharp-collab/AvAAntiCheat)

Geprüft und zwei Module übernommen, zwei bewusst nicht:

**Übernommen — Chat-Spam** (`ChatSpamCheck`, aus `ChatCheck.java`): zu schnelles Chat-Tempo und mehrfache exakte
Wiederholung derselben Nachricht. Die Nachricht wird abgebrochen, ab der konfigurierten Schwelle kommt ein Alert.

**Übernommen — Inventory-Dupe-Verdacht** (`InventoryDupeCheck`, aus `DupeCheck.java`): Inventar wird geschlossen,
während noch ein Item am Mauszeiger hängt — ein bekanntes Muster einiger Dupe-Exploits. Reiner Alert, kein
automatischer Entzug des Items oder Kick, weil das Muster auch durch Lag entstehen kann; das ohne Testserver
automatisch zu bestrafen wäre mir zu riskant für Fehlalarme.

**NICHT übernommen — Movement- und Combat-Checks** (`MovementChecks.java`, `CombatChecks.java`): überschneiden
sich mit dem, was CactusAC, Grim und MX bereits abdecken. Zwei weitere Movement-Anticheats übereinander bringen
mehr Fehlalarme als Nutzen, nicht mehr Sicherheit.

**NICHT übernommen — `/secretdisable`**: Im Original kann jeder OP den gesamten Anticheat damit unbemerkt
abschalten (Kommentar im Originalcode: "secretly DISABLED"). Das steht offen im Quelltext, ist also kein
verstecktes Einschleusen, passt aber nicht zum Rest von CactusAC, wo jede Abschaltung über dokumentierte
`config.yml`-Schalter läuft.

**NICHT übernommen — Auto-Update**: Das Original lädt bei jedem Start automatisch die neueste Jar von GitHub
herunter und tauscht sich beim nächsten Neustart selbst aus. CactusAC lädt nie Code aus dem Netz nach.

## Aus MX portiert (Unlicense/gemeinfrei, github.com/kireiko-dev/MX-Project)

MX als Ganzes (ML-Module, Protokoll-Checks, eigenes Event-System) ist genauso wenig vollständig portierbar
wie Grim — 13 Dateien hängen direkt an ProtocolLib für die rohe, nicht interpolierte Paket-Rotation, dazu
kommen trainierte ML-Modelle. Dafür bleibt der bereits eingerichtete Weg: Jar einbetten (`bundled/`).

**Übernommen — Aim Constant** (`MXAimConstantCheck`, aus `checks/aim/heuristic/AimConstantCheck.java`): das
einzige Modul in MX' Aim-Heuristiken, das ohne ProtocolLib auskommt — reine Mathematik auf Rotationsdeltas,
152 Zeilen im Original. Erkennt unnatürlich "glatte" Mausbewegung: Rotationsschritte, die immer exakte
Vielfache eines festen Grundwerts sind (GCD-Methode, "type 1"), oder ein sich wiederholendes Verhältnis zum
jeweils vorherigen Schritt haben (Modulo-Methode, "type 2"). Beim Portieren wurde ein Fehler in einer ersten
Fassung des Modulo-Teils gefunden und korrigiert (ein Verhältnis, das immer 1,0 ergeben hätte); die jetzige
Fassung bildet die Original-Logik mit dem gemeinsamen GCD-Skalierungsfaktor pro Achse nach.

**Nicht übernommen aus demselben Check:** "type 3" (fast identisch zu "type 2", nur andere Pufferkurve, hätte
nur Code dupliziert), die "sensitivity"-Sperre des Originals (braucht MX' eigene ProtocolLib-basierte
Mausempfindlichkeits-Kalibrierung, die es hier nicht gibt) und der "AttackBlockToTime"-Mechanismus (blockiert
im Original kurz den Angriff bei Verdacht — hier nur Alert, kein Eingriff ins Spielgeschehen).

## ProtocolLib (optional)

CactusAC kann ProtocolLib als Softdependency nutzen (`build.gradle.kts`: `com.comphenix.protocol:ProtocolLib`,
Repository `repo.dmulloy2.net`; Versionsnummer vor dem Bauen gegen die aktuelle Release prüfen, hier ungetestet
eingetragen). Läuft ProtocolLib auf dem Server, liest `ProtocolLibRotationSource` die rohen Client-Rotationspakete
(`PacketType.Play.Client.LOOK`/`POSITION_LOOK`) aus und füttert `MXAimConstantCheck` damit paketgenau statt nur
einmal pro Tick über `PlayerMoveEvent` — näher an dem, was das MX-Original tatsächlich auswertet. Ohne ProtocolLib
läuft derselbe Check unverändert über `PlayerMoveEvent` weiter (`mxaim.use-protocollib: false` schaltet das auch
bei installiertem ProtocolLib ab). Für MX selbst (eingebettet über `bundled/`) ist ProtocolLib ohnehin Pflicht,
siehe `bundled/README.txt`.

Ungetestet: Das Paketformat von LOOK/POSITION_LOOK (Feldreihenfolge über `getFloat().read(0/1)`) stammt aus
meinem Wissen über ProtocolLib und wurde nicht gegen eine laufende Instanz geprüft. Falls sich beim ersten
Start eine Warnung "ProtocolLib gefunden, aber Anbindung fehlgeschlagen" zeigt, schick mir die Meldung,
dann korrigiere ich die Feldzuordnung.

## Break-Checks (aus GrimAC übernommene Ideen) und Lizenz

`BreakCheck` schließt eine Lücke, die CactusAC bis dahin hatte (kein einziger Check für Nuker oder Abbau aus der
Ferne). Beide Checks sind der Idee nach von GrimAC (https://github.com/GrimAnticheat/Grim, GPL-3.0): **FarBreak**
(`checks/impl/breaking/FarBreak.java`) flaggt und storniert Abbau, wenn das Auge weiter als die
Block-Interaktionsreichweite plus `breaking.far.margin` (0,5) vom Block entfernt ist, und **MultiBreak**
(`.../MultiBreak.java`) flaggt und storniert ab dem dritten verschiedenen Block im selben Server-Tick.
Grims Fassungen lassen sich nicht kopieren, sie hängen an GrimPlayer, PacketEvents-Listenern, der
Prediction-Engine und `canSkipTicks()`; hier sind sie mit Bukkit-Events neu geschrieben.

Grenzen: MultiBreak fehlalarmiert bei **Mehr-Abbau-Plugins** (VeinMiner, TreeCapitator, mcMMO Super Breaker,
Hammer-Enchants), dann `breaking.multi.enabled: false` setzen. Beide Werte sind Schätzungen. Ein Server-Tick fasst
nach Lagspitzen mehrere Client-Ticks zusammen, Grim erkennt Tick-Grenzen über Bewegungspakete, das kann ich mit
Bukkit-Events nicht.

**FastBreak** (`.../FastBreak.java`, ebenfalls nur der Idee nach): Grim arbeitet dort nicht mit einer einzelnen
Schwelle pro Block, sondern mit zwei **Guthaben in Millisekunden**, die sich über mehrere Abbauvorgänge ansammeln und
erst über 1000 ms (mindestens Ping) flaggen: (1) die Abbauzeit war kürzer, als der höchste Abbaufortschritt während des
Abbaus zulässt (`ceil(1 / Fortschritt pro Tick) * 50 ms`), (2) ein neuer Abbau begann weniger als 275 ms nach dem
letzten fertigen Block (Soll etwa 300 ms). Nahe an der Vorhersage (Abweichung unter 25 ms) wird das Guthaben um 10 %
abgebaut. Sofortabbau-Blöcke und unzerstörbare Blöcke zählen nicht. Hier: Abbaufortschritt aus Papers
`Block#getBreakSpeed(Player)` (Fortschritt pro Tick, 1,0 = fertig, API in der Paper-Doku bestätigt), der höchste Wert
wird jeden Tick per Timer nachgeführt (Grim macht das per Paket). Bei Java-Spielern: Flag plus abgebrochener Abbau.
**Bei Bedrock-Spielern nur ein Hinweis** (`breaking.fast.bedrock-enforce: false`), weil ich nicht weiß, wie Geyser
Abbauzeiten von Bedrock an den Java-Server weitergibt; die Werte sind nicht an echten Spielern kalibriert.

**Lizenz:** Weil Teile nach dem Lesen von GPL-3.0-Code entstanden sind, behandelt das Projekt sich vorsorglich als
GPL-3.0-Werk (`LICENSE`), Details und Herkunftstabelle in `NOTICE.md`. Beim rein privaten Betrieb gibt es keine
Pflichten. Rain Anticheat (Basis von `SilentAimCheck`, `AutoBlockCheck`, `LegitScaffoldCheck`) ist laut Originalprojekt
ebenfalls GPL-3.0, die Weitergabe des Gesamtprojekts unter GPL-3.0 ist damit abgedeckt.

## Reach-Statistik gegen "sneaky" Reichweite, und Relog-Festigkeit

Anlass: Ein Gratis-Trainer (WeMod, ehemals "Wand") erlaubt zeitlich begrenzte Nutzung eines Clients mit
leicht verlängerter Reichweite ("sneaky Range"). Einzelne Treffer knapp über 3,0 Blöcke sind wegen Ping normal
und lassen sich nie einzeln belegen, die Statistik über viele Treffer schon eher.

`CombatCheck` merkt sich pro Spieler die letzten `combat.reach-stats.window` (30) Trefferdistanzen. Liegt der
Anteil der Treffer im Band zwischen (Vanilla-Reichweite + 0,05) und dem normalen Limit bei mindestens 30 %,
gibt es einen Alert, und für 120 Sekunden gilt ein engeres Limit (Vanilla-Reichweite + 0,1): Treffer darüber
werden storniert. Kein Kick. Alle Zahlen sind Schätzungen, nicht gegen echte Spieler kalibriert. Für Bedrock
ist die Statistik abgeschaltet. **Grenze:** Eine nur minimal verlängerte Reichweite (z. B. 3,1) liegt im Rauschen
von Ping und Positionsversatz und ist so nicht sauber von Lag zu trennen. Dafür ist Grims lagkompensierte
Reach-Prüfung deutlich besser geeignet, stell sicher, dass sie dort aktiv ist.

**Relog-Festigkeit:** Vorher wurden alle Verhaltens-Zustände beim Verlassen des Servers gelöscht, ein
Neuverbinden war damit ein sauberes Konto. Jetzt behalten `CombatCheck` (engeres Reach-Limit) und
`TriggerBotCheck` (gesammelte Instant-Treffer) ihren Zustand über ein Neuverbinden, bis das jeweilige
Zeitfenster von selbst abläuft. Nicht gespeichert wird weiterhin über einen Server-Neustart hinweg.

**Nicht gelöst:** Dupe-Module. Welche Dupes das sind und wie sie auf dem Server aussehen, ist mir noch unbekannt;
ohne das baue ich keinen Check auf Verdacht. Viele klassische Dupes sind in aktuellen Paper-Versionen
über Einstellungen unter `unsupported-settings` (Paper-Config) standardmäßig abgeschaltet, prüf dort, dass nichts
davon eingeschaltet ist (genaue Namen bitte in der Paper-Doku nachsehen, ich habe sie nicht verifiziert).

## Bedrock-Spieler über Geyser/Floodgate

**Wichtig vorab:** Die Cheat-Clients, um die es geht (DLL-Injektoren für Bedrock wie Horizon, Wand und ähnliche),
laufen auf **Bedrock am PC mit Tastatur und Maus** und verbinden sich über Geyser. Für sie sind Java-Mod-
Erkennung (Brand, Kanäle, Übersetzungs-Keys, ModProbe) wirkungslos, es bleibt nur Verhalten.

**Erkennung als Bedrock:** Floodgate vergibt UUIDs, deren obere 64 Bit 0 sind (`CactusAC#isBedrock`). Das lässt
sich von einem Mojang-authentifizierten Java-Spieler (`online-mode=true`) nicht fälschen, deshalb wird bewusst
nicht der Namenspräfix benutzt. Ohne Floodgate (Geyser allein) wird niemand als Bedrock erkannt.

**Gerät und Eingabeart:** Über die Floodgate-API (`FloodgateApi.getPlayer(uuid).getDeviceOs()` und
`.getInputMode()`, Methoden im Floodgate-Quellcode bestätigt, Aufruf per Reflection, Floodgate ist Softdepend)
liest CactusAC Betriebssystem und Eingabeart. Die Namen der Enum-Konstanten stehen nicht in dem Floodgate-Repo,
das ich geprüft habe; die Erkennung arbeitet deshalb mit Namensteilen (`TOUCH`, `CONTROLLER`, `KEYBOARD`, `MOUSE`),
nicht mit exakten Werten. `/ac info <spieler>` und jeder Alert zeigen Gerät und Eingabeart an, so siehst du,
ob die Erkennung bei dir funktioniert.

**Gelockerte Regeln gibt es nur noch für Touch und Controller** (und Mobil-/Konsolen-Geräte, falls die
Eingabeart unlesbar ist). Bedrock-Spieler am PC mit Tastatur und Maus bekommen die strengen Java-Regeln, weil
ihre Eingabe dieselbe ist wie bei Java-Spielern und sie das Profil der DLL-Cheater haben. Für gelockerte Spieler
gelten: Sichtfeld-Rechteck statt Winkelkegel beim KillAura-Check (±`bedrock.pov-half-yaw` / ±`bedrock.pov-half-pitch`),
größere Reach-Toleranz, höhere CPS-Grenze, lockereres Speed-Limit, und folgende Checks sind abgeschaltet, weil sie
Maus oder Java-Oberfläche voraussetzen: `SilentAimCheck`, `MXAimConstantCheck`, beide Scaffold-Checks, `TriggerBotCheck`,
`AutoBlockCheck`, `InventoryDupeCheck`, Reach-Statistik. Der Check "Angriff während Item-Nutzung" entfällt für
alle Bedrock-Spieler (Regeln dort unklar). `ModProbe` überspringt alle Bedrock-Spieler.
`bedrock.relaxed-checks: false` behandelt jeden Bedrock-Spieler wie einen Java-Spieler.

**Grenze, die ich nicht verschweige:** Geräteart und Eingabeart meldet der Client selbst. Ein Cheat-Client könnte
"Touch" vortäuschen und sich so die lockeren Regeln erschleichen, das kann ich nicht ausschließen. Und: In dem
Grim-Stand, den du hochgeladen hast, gibt es keine Bedrock-Sonderbehandlung (keine Floodgate-Anbindung), Grim
behandelt Bedrock-Spieler also wie Java-Spieler, außer du hast sie bei dir per Permission ausgenommen. Ob Grim die
Bedrock-Cheater bei dir überhaupt prüft, hängt von deinem Setup ab.

## TriggerBot-Check (kein Kick, kein VL — Treffer werden nur wirkungslos)

Lücke, die mit reiner Mod-Erkennung nicht zu schließen war (z. B. bei Clients ohne eigene Lang-Datei
oder Kanäle, wie Aoba, oder bei einzelnen Modulen in größeren Clients wie Rusherhack): Ein TriggerBot
lässt sich nicht am Netzwerk-Fingerprint des Clients erkennen, nur am **Verhalten beim Treffen**.

`TriggerBotCheck` prüft jeden Tick per Raycast, ob der Blick eines Spielers gerade eine gegnerische
Hitbox trifft. Kam das Ziel **in genau diesem Tick neu** ins Fadenkreuz (im Tick davor noch nicht)
und trifft im selben Tick ein Angriffspaket ein, zählt das als "Instant-Hit". Ab der konfigurierten
Schwelle (Standard: 5 Instant-Hits in 180 Sekunden) wird **kein Kick** ausgelöst, sondern weitere
Treffer mit demselben Muster werden einfach auf 0 Schaden gesetzt — der Cheat verliert seinen Zweck,
ohne das Risiko, einen legitimen Spieler rauszuwerfen, der zufällig mal genau in diesem Tick trifft.

**Grenze, die ich nicht verschweige:** Ein TriggerBot mit eingebauter Zufalls-Verzögerung erzeugt
dieses Muster nicht und bleibt unentdeckt. Das trifft nur die "einfache" Variante ohne Delay.

## Handgeschriebene Heuristik-Checks (von Leonard, in `dev.cactusac`)

Eingebaut: `VClipCheck`, `FastClimbCheck`, `GhostHandCheck`, `EntitySpeedCheck`, `NoSaddleCheck`, `FlyCheck` und `EntityFlyCheck`. Die Config steht oben unter
„Handgeschriebene Heuristik-Checks“. **Fly und Entity-Fly sind als zusätzliche Schicht standardmäßig aus** (`fly.enabled`, `entity-fly.enabled`), weil der Hauptschutz
die Grim-basierten Module (`FlyEngine`) sind. Sie melden nur per Alert, solange `weight` auf 0 steht.

Beim Einbauen habe ich jede Datei gelesen und an diesen Stellen etwas geändert, weil sie sonst falsch gemeldet oder nie etwas gesehen hätten:

| Datei | Problem im Original | Änderung |
|---|---|---|
| NoSaddle + Hook | Der Hook las zwei Float-Werte aus dem Steuerpaket. Seit 1.21.2 gibt es dort keine Floats mehr, der `catch` schluckte den Fehler: auf aktuellen Clients kam **nie** ein Paket an. Außerdem sendet der Client die Eingabe nur bei Änderung, „3 Pakete in 450 ms“ trifft bei gehaltener Taste kaum, und ein Reittier ohne Sattel bekommt trotzdem Eingabepakete (Fehlalarm für normale Spieler). | Neuer `SteerInputHook` über PacketEvents (beide Paketformen, wie Grim), ProtocolLib nur als Rückfall. Der Check prüft jetzt, ob das Reittier **eine Sekunde lang in Eingaberichtung fährt**, zweimal hintereinander (`no-saddle.min-move`). |
| FastClimb | Ein normaler Sprung neben einer Leiter, Ranke oder einem Gerüst zählte als drei schnelle Züge und flaggte. | Abbremsende Aufwärtsbewegung (Sprungbogen) zählt nicht, eine konstante Klettergeschwindigkeit schon. |
| GhostHand | Es wurde nur die Oberseite des Bettes abgetastet. Ein Bett mit einem Block darüber lässt sich von der Seite abbauen und wurde trotzdem geflaggt (und der Abbau abgebrochen). | Abgetastet werden alle Flächen, die der Spieler sieht (oben und zugewandte Seiten). Geflaggt wird nur, wenn **alle** verdeckt sind. |
| EntitySpeed | Boote auf Eis fahren 2 bis 3,6 Blöcke pro Tick, das Limit lag bei 0,84. Außerdem waren Boote über 1 Block pro Tick komplett von der Prüfung ausgenommen, also genau die Cheater. | Eigene Limits für Boot auf Eis (2,3) und Blaueis (3,9), keine Ausnahme mehr für schnelle Boote. |
| FlyCheck | `Player#isOnGround` ist das vom Client gesendete Flag: Ein Fly-Hack setzt es auf true und wurde nie ausgewertet. Die Paket-Zeitabstände wurden auf dem Hauptthread gemessen (Bursts nach Lag, Zeiten wertlos). Schwimmen, Klettern und Gleiten waren erfasst, aber nie benutzt. | Bodenkontakt nur noch aus der Welt, Ankunftszeit wird im Paket-Thread genommen, Flüssigkeit, Leiter und Gleiten zählen als „kein Fall“. Alert statt Kick. |
| EntityFlyCheck | Ein hoher Pferdesprung addierte viele Beweise und wurde als Flug geflaggt. `Entity#isOnGround` meldet bei Fahrzeugen der Client. | Solange das Pferd oder Kamel im Bogen seiner Sprungstärke bleibt, wird nichts bewertet. Bodenkontakt nur aus der Welt. Alert statt Kick. |

Nicht geändert, aber gesehen: In `FlyCheck` und `EntityFlyCheck` stehen etwa 60 bzw. 110 „Evidence“-Methoden, die großteils dasselbe Signal (Hover, zu langsamer Fall, Luftzeit) mehrfach zählen. Das
macht den Score größer, aber nicht verlässlicher. Außerdem werden Spieler, die nur 1 bis 2 Blöcke über dem Boden schweben, nicht erfasst, weil ein Block unter den Füßen im 3×3-Bereich als „gestützt“ gilt.
`FlyEngine` (Grim) deckt beides besser ab. Ungetestet: weder gebaut noch auf einem Server geprüft.

## Fly und Entity-Fly: Heuristik-Module mit Ping-Kompensation (`checks/impl/fly`)

Eigene Module von mir, ohne fremden Code. Sie laufen **als Grim-Checks**, weil nur dort der latenzkompensierte Spielerzustand zur Verfügung steht
(Effekte, Fähigkeiten, Flüssigkeiten und Welt so, wie der Client sie zum Zeitpunkt des Bewegungspakets sah). Das ist die eigentliche Ping-Kompensation.

**Drei Schichten für Fly**, unabhängig voneinander, damit ein Bypass nicht alles öffnet:
1. **Physik:** Grims Vorhersage, gemeldet als `Fly` (siehe FlyOffset).
2. **Muster:** `FlyA` bis `FlyF` messen, wie sich der Spieler in der Luft bewegt, ohne Physikmodell.
3. **Zustand:** `FlyG` vergleicht den gemeldeten Bodenkontakt mit der kompensierten Welt (zählt wie die Muster-Checks mit 2 Punkten).
4. **Handgeschrieben:** dein `FlyCheck`, zusätzlich, Standard aus.
**Punktekonto statt „zwei von drei“:** Jedes Flag zahlt Punkte in ein gemeinsames Konto des Spielers (`FlyScoreBoard`). Standardgewichte: **Grim-Physik 4**, **Muster-Checks FlyA bis FlyG je 2**,
**dein handgeschriebener `FlyCheck` je 1**. Punkte verfallen nach `FlyEngine.score.window-seconds` (Standard 5). Erreicht die Summe `FlyEngine.score.threshold` (Standard 6), meldet `FlyConfirm` mit sehr niedriger
Setback-Schwelle (1), höchstens alle `FlyEngine.score.cooldown-seconds` (Standard 2). Damit reicht ein Grim-Flag plus ein Muster-Flag (4 + 2), zwei Grim-Flags (4 + 4) oder sechs Flags des handgeschriebenen Checks.
Grim allein mit einem Flag (4) und dein Check allein mit einem Flag (1) bestätigen nichts. Die Gewichte stehen in der Grim-Config: `FlyEngine.score.points-physics`, `points-heuristic`, `points-user`.
Der handgeschriebene Check zahlt nur ein, wenn `fly.enabled: true` ist (Standard aus). Die Bestätigung wird immer im Paket-Thread des Spielers ausgelöst, auch wenn der letzte Punkt vom Hauptthread kam.

| Check | Erkennt |
|---|---|
| FlyA | Hover: in der Luft kein Höhenunterschied (`hover.max-dy` 0.035, `hover.min-ticks` 12) |
| FlyB | Steigen schneller, als Gravitation erlaubt (`ascent.tolerance` 0.035, `ascent.min-streak` 4) |
| FlyC | Fallen langsamer, als Gravitation erlaubt (`glide.tolerance` 0.03, `glide.min-streak` 7) |
| FlyD | Höhe über dem letzten Boden größer als jeder Sprung (Apex mit eigener Sprungkraft, plus 0.6 Stufe, plus 0.3 Reserve) |
| FlyE | Auf- und Abpendeln in der Luft (`bobbing.min-flips` 5 in 20 Ticks, Amplitude höchstens 0.12) |
| FlyF | Luftzeit länger als Sprung und Fall vom höchsten Punkt dauern (`airtime.slack-ticks` 14) |
| FlyG | Bodenkontakt gemeldet, aber in der kompensierten Welt kein Block unter dem Spieler (`ground-claim.min-ticks` 4) |

**Entity-Fly** (`EntityFlyA` bis `EntityFlyE`) für Boot, Pferd, Kamel, Schwein und Strider. Ein Fahrzeug hat kein Bodenflag, deshalb gilt es als *gestützt*, wenn
unter einem von neun Messpunkten ein Block liegt oder am Fuß eine Flüssigkeit ist (Boote schwimmen, Strider laufen auf Lava). A Hover, B Steigen, C Höhenbudget
(Pferd und Kamel mit der echten Sprungkraft des Reittiers, die anderen nur Stufenhöhe), D Gleiten (nicht für Boote), E Luftzeit (Boote mit absichtlich schwacher
Gravitation, damit kein legitimer Fall trifft). **Nur Alert, kein Setback**: Grim setzt Fahrzeuge nicht zurück, die Netzcode-Lage ist dafür zu unsicher.
Minecarts, Happy Ghast und Wasserreittiere werden bewusst übersprungen.

**Ping- und Lag-Kompensation:**
- **Ausnahmen aus dem kompensierten Zustand** (`FlyExemptions`): Knockback und Explosionen (ab der Bestätigung des Clients, nicht ab dem Senden), Federn/Levitation/Sprungkraft-Effekte, Flüssigkeiten,
  Leitern, Netz, Elytra, Fluganhänger, Riptide, Slime und Bett, Blasensäulen, Honig, Teleports, Fahrzeugwechsel, ungeladene Chunks, geändertes Gravitationsattribut, die ersten 60 Ticks nach dem Join. Jede
  Ausnahme hat ein Zeitfenster, weil die Bewegung die Ursache überdauert (`FlyEngine.exempt.*`). Pistons, Shulker und Boote unter dem Spieler werden erst beim Melden geprüft.
- **Verbindungswächter** (`LagGuard`): Ankunftszeiten der Flying-Pakete (Pause, danach Paket-Stau) und Sprünge der Transaktions-Latenz. Solange eines davon kürzlich auftrat, werden die Ticks
  übersprungen und alle Serien zurückgesetzt. Bei ruhiger, aber hoher Latenz werden zeitbasierte Grenzen um bis zu 150 % gelockert (`lag.*`).
- **Fortlaufende Serien:** Jeder Detektor wertet nur zusammenhängende, vollständig prüfbare Ticks. Nach jeder Ausnahme beginnt die Luftzeit bei 0 und die Basishöhe wird neu gesetzt (das ist vorsichtig und
  unterschätzt im Zweifel).

**Strafen:** Gruppe `FlyHeuristics` (FlyA bis FlyG, FlyConfirm, EntityFly): nur Alert und Log, **ab dem ersten Verstoß** (zum Testen). Die Schwelle kann in `punishments.yml` angehoben werden. Kein Kick. Die Gruppe wird bei
einer bestehenden `punishments.yml` automatisch ergänzt, die Gruppe `Fly` (Physik) schließt die Heuristiken aus, damit nichts doppelt gemeldet wird.
Abschalten: `FlyEngine.enabled: false` und `EntityFlyEngine.enabled: false` in der Grim-Config.

**Umfang und ehrliche Grenzen:** Das sind etwa 1,4 Tausend (Fly) und 1,3 Tausend Zeilen (Entity-Fly), jeweils mit den gemeinsam genutzten Teilen (rund 560 Zeilen für Ausnahmen, Lag-Wächter,
Verlauf und Hilfsfunktionen). Ich habe nicht aufgefüllt, um 2000 zu erreichen. **Ungetestet:** weder gebaut noch auf einem Server geprüft, die Schwellen sind aus der Vanilla-Physik gerechnet und nicht an
Echtdaten kalibriert. Mit dem Debugging Client prüfen (Fly in allen Modi, Boat-Fly, Horse-Fly) und mit normalem Spielen: Elytra, Wind Charge, Mace, Slime, Pferdesprünge, Boote auf Eis, hoher Ping.

## PvP-Checks aus LightningGrim (WallHit, EntityPierce, Inventory A–E, G)

Quelle: das Grim-Fork **LightningGrim** (GPL-3.0, gleiche Lizenz wie CactusAC und Grim). Dieser Fork baut auf einem älteren Grim-Stand auf als unser
eingebauter Code. Deshalb wurde **nichts wholesale überschrieben**, sondern nur das PvP-Neue per Hand in unseren Stand übertragen. Alles andere, in dem
sich die Stände unterscheiden (Prediction, Stuck-Speed, Check/PunishmentManager u. a.), blieb unseres.

**WallHit und EntityPierce (Treffer durch Blöcke bzw. durch andere Entities):** Beides sind nur Flag-Träger. Die Erkennung läuft in `Reach`: Nach dem
normalen Reach-Test wird von allen möglichen Augenpositionen und Blickrichtungen ein Strahl zum Ziel gelegt (`WorldRayTrace.didRayTraceHit`). Trifft
der Strahl zuerst einen Block, gibt es `WallHit`, zuerst eine andere Entity, `EntityPierce`. Mit `Reach.block-impossible-hits` wird der Treffer auch
verworfen. Schutz vor Fehlalarmen: nahe Blockänderungen dieses Ticks sind ausgenommen, ebenso Bereiche mit Shulkern oder Kolben (`isNearHardEntity`), und es
wird nur geprüft, wenn das Ziel überhaupt in Reichweite liegt. Neu in der Grim-Config: `Reach.ignore-non-player-targets` (Standard `false`).
Dafür wurden die Trefferdaten umgebaut (`HitData` ist jetzt eine Klasse mit `BlockHitData` und `EntityHitData`), dazu `WorldRayTrace`, `Ray`,
`PacketEntity`, `BlockPlace`, `CheckManagerListener` und `GrimPlayer#getPossibleLookVectors`. Das Debug-Werkzeug `HitboxDebugHandler` wurde nicht übernommen.

**Inventory A–E, G (Aktionen bei offenem Inventar):** A Angriff, B Abbau starten, C Block platzieren, D Bewegen oder Springen, E Slotwechsel,
G Entity-Aktion (z. B. Sprint/Sneak starten). Ob das Inventar „offen“ ist, setzt `PacketPlayerWindow` (neu): bei 1.9+ Clients erst, wenn sie im Inventar
klicken, weil für das Spieler-Inventar kein Öffnen-Paket kommt. Das heißt: Wer bei offenem Inventar nie klickt, wird nicht erfasst, dafür gibt es kaum
Fehlalarme. Bei Verstößen wird das Inventar serverseitig geschlossen (`closeInventory`) und der Spieler bekommt Alert und VL.

Beim Übernehmen habe ich den Code **geprüft statt übernommen** und drei Fehler im Original behoben:
- **InventoryB** konnte nie flaggen: Es hatte nur eine Methode `handle(...)`, die nirgends aufgerufen wurde. Jetzt wertet es das Dig-Paket in `onPacketReceive` aus.
- **InventoryE** konnte nie flaggen: Sein Hook für Server-Pakete hing an einer Schnittstelle, die der Check-Manager nie ansteuert. `InventoryCheck` implementiert jetzt `PacketSendListener`.
- **InventoryD** braucht die Bewegungseingabe, die im Original über eine Unterklasse `MoveVectorData` aus einer anderen Prediction kommt. Unsere Prediction trägt dieselbe
  Information im Feld `VectorData#input`; `InventoryD` liest sie von dort, die Prediction blieb unverändert.

Nicht übernommen: **BadPacketsW** (leere Klasse, im Original nirgends angebunden), **InventoryF** (läuft nur auf Servern älter als 1.9, bei uns tot) und der Debug-Handler.

**Strafen:** Neue Gruppen `WallHit` (Alert ab 10 VL), `EntityPierce` (ab 15), `Inventory` (ab 5), jeweils nur Alert und Log, **kein Kick**. Bei bestehender `punishments.yml`
ergänzt die Engine fehlende Gruppen (auch `Fly` und den Kick bei 100 für `Simulation`) beim Start selbst. Die Schwellen für WallHit/EntityPierce stammen vom Fork-Autor und
sind hier nicht getestet.

**Ungetestet:** weder gebaut noch auf einem Server geprüft. Ein Differenz-Compile gegen den Stand davor zeigte keine neuen Fehler an Projektklassen, ohne die
Bibliotheken (PacketEvents, Lombok) lassen sich Methodenaufrufe auf deren Klassen aber nicht prüfen. Mit dem Debugging Client testen: Treffer durch eine Wand und durch einen
Mitspieler, dazu Angreifen, Abbauen, Platzieren und Laufen bei offenem Inventar.

## Kick-Bildschirm, Strafen und Fly ohne Kick

**Kick-Bildschirm (`KickScreen`, `kick-screen:` in der `config.yml`):** Alle Kicks laufen über `punish(...)`. Der Bildschirm
zeigt jetzt Pixel-Art aus eingefärbten Vollblock-Zeichen (`█`, Farben aus `palette`, Zeilen in `art`), eine zufällige
Überschrift aus `headlines`, danach `kicked-by` und den Grund. Standard ist ein Kaktus mit Sonnenbrille. Der Hintergrund ist
absichtlich ein dunkler Block, weil Leerzeichen schmaler sind und das Bild verziehen würden. **Nicht am echten Client geprüft:**
Breite und Zeilenabstand der Blockzeichen hängen von Schrift und GUI-Skalierung ab, bei kleinem Fenster kann der Screen
abgeschnitten werden. Dann Zeilen aus `art` kürzen oder `kick-screen.enabled: false`.

**Angezeigter Grund:** Bei erkannten Clients und Mods steht auf dem Screen **`Reason: <Client>`**, etwa `Reason: Wurst Client`,
`Reason: Meteor Client`, `Reason: LiquidBounce` oder `Reason: Freecam` (Feld `reason` im Theme, Label über `kick-screen.reason-label`).
Passen mehrere Themes (z. B. Meteor und Freecam in einer Probe), stehen alle Namen in der Zeile. Ohne passendes Theme kommt die allgemeine Meldung
(`kick-message`, `client-kick-message`). Der **interne Grund** (`Brand: ...`, `Channel: ...`, `Mod erkannt: ...`, Check-Name) steht nur im
Staff-Alert und wird nie angezeigt: der Screen nennt den erkannten Client, nie **wie** er erkannt wurde (Brand, Kanal, Schild-Probe).
`kick-screen.themes-enabled: false` schaltet Themes und Namenszeile ab. Die Meldung des Paket-Limiters ist absichtlich allgemein
(„Unusual network activity“). Unverändert bleibt `exploitpreventer-kick-message`.

**Themes je Erkennung (`kick-screen.themes`):** Je Erkennung kann ein eigenes Bild und eigene Sprüche gelten. Ein Theme greift, wenn einer
seiner `match`-Begriffe (Kleinschreibung) im Kick-Grund vorkommt, das erste passende von oben gewinnt. Fehlen `art`, `palette` oder
`headlines`, gelten die Standardwerte. Mitgeliefert: `wurst` (Kaktus mit Wurstgabel, "Yummy! I ate your Wurst."), `meteor` (Kaktus, an dem ein Meteor vorbeifliegt),
`liquidbounce` (Kaktus mit Wassertropfen und Pfütze) und `freecam` (nur eigene Sprüche). Weitere Themes nur mit Namenszeile: `bleachhack`, `medved`, `cheatutils`, `seedcrackerx`, `bettermaceswap`. Der Grund kommt aus der Erkennung: bei Brand/Kanal etwa `Brand: meteor-client`, bei der Schild-Probe
`Mod erkannt: <Name aus probe.keys / probe.keybinds>`. `/ac kick <spieler> <grund>` löst einen Kick mit einem frei gewählten Grund aus,
zum Anschauen eines Themes (`/ac kick Name wurst`). Bypass-Spieler werden dabei nicht gekickt.

**Wurst wird aktuell nicht erkannt** (siehe Tabelle unten, kein funktionierender Weg gefunden). Das Wurst-Theme bleibt also so lange
unbenutzt, bis eine Erkennung existiert. Ein Kandidat ist die Keybind-Probe: Im Mod Blocker steht `key.wurst.zoom`, den ich nicht an
einer echten Wurst-Jar geprüft habe. Zum Ausprobieren unter `probe.keybinds` den Eintrag `wurst: "key.wurst.zoom"` setzen und mit
`/ac probe <spieler>` (meldet nur, kickt nicht) an einem Wurst-Client testen. Bei Erfolg kickt die Probe mit dem Grund `Mod erkannt: wurst`.

**Fly getrennt von Speed:** Grim hat keinen Check namens Fly. Flug und Speed landen beide im Prediction-Check `Simulation`
(eine einzige Abweichung, `predicted.distance(actual)`). Deshalb gibt es jetzt den Träger-Check `FlyOffset` (Name `Fly`):
`OffsetHandler` meldet darüber, wenn die Abweichung **überwiegend senkrecht** ist und der Spieler **in der Luft** ist (nicht am
Boden, nicht im Wasser oder in Lava, nicht an einer Leiter, nicht beim Gleiten). Alles andere bleibt `Simulation`.
Schalter in der Grim-Config: `Simulation.fly-separate` (Standard `true`).

- Der Setback (Rubberband) läuft für Fly genauso wie vorher (`Simulation.setback-violation-threshold`, `immediate-setback-threshold`),
  mit den eigenen Verstößen des Fly-Checks.
- **Nebenwirkung:** Alles Senkrechte in der Luft zählt als Fly, also auch Spider (außerhalb von Leitern), HighJump und Step-Ausreißer
  in der Luft. Die flaggen und setzen zurück, **kicken aber nicht**. Kicks gibt es für das Horizontale (Speed, Strafe, LongJump),
  Timer, NoFall und GroundSpoof.

**Strafen (`punishments.yml` von Grim):**
- Gruppe `Simulation` (Simulation, GroundSpoof, Timer, TimerLimit, NoFall): zusätzlich **Kick bei 100 Verstößen** (`100:0 cactusac kick %player%`,
  einmalig). Der Befehl läuft über `/ac kick` und damit über den neuen Kick-Bildschirm. Vorher gab es hier nur Alert und Log.
- Neue Gruppe `Fly`: nur Alert (alle 20 Verstöße ab 20), Log, Webhook, **kein Kick**.
- Die Schwelle 100 ist ein Anfangswert und nicht an Echtdaten geprüft. Erst beobachten, ob Lag-Spitzen Spieler dorthin bringen,
  und bei Bedarf in der Datei anpassen.
- **Wichtig:** Grim legt `punishments.yml` nur an, wenn sie fehlt. Auf einem Server mit bestehender Datei unter
  `plugins/CactusAC/grim/` greifen die neuen Zeilen erst, wenn du die Datei löschst (Neustart erzeugt sie neu) oder die beiden
  Änderungen von Hand einträgst.
- Ungetestet: weder gebaut noch auf einem Server geprüft. Mit dem Debugging Client prüfen (Fly-Module sollen `Fly` flaggen und
  zurücksetzen, Speed-Module `Simulation` und nach 100 Verstößen kicken).

## FastUse (`FastUseCheck`, `fastuse:`)

Prüft Essen, Trinken und Bogen. **Nur Alert** (mit `fastuse.vl-weight` > 0 zusätzlich VL). Der Server zählt die Benutzungsdauer selbst in
Server-Ticks, ein echtes FastEat/FastBow braucht also eine Umgehung dieses Zählers (Tick-Manipulation, Paket-Bug). Der Check ist ein
Sicherheitsnetz dazu und neben Timer und Paket-Limiter nur selten die erste Meldung. Gemessen wird in **Server-Ticks** (`Bukkit.getCurrentTick`)
vom **ersten** Rechtsklick einer Serie bis `PlayerItemConsumeEvent` bzw. `EntityShootBowEvent`.

- **Essen/Trinken:** Alert, wenn die gemessene Zeit kürzer ist als die Vanilla-Dauer minus `tolerance-ticks` (Standard 4). Geprüft werden nur
  Gegenstände aus `fastuse.durations`, Standard sind gängige Nahrung, Tränke, Milch und Honig.
- **Bogen:** Alert, wenn die gemeldete Kraft deutlich über dem liegt, was die Spanndauer hergibt (`bow-force-tolerance` 0.15).
- **Warum kaum Fehlalarme:** Der erste Start zählt (ein erneutes Drücken macht die Zeit nur länger), Items ohne Eintrag werden ignoriert, Bypass und
  Bedrock-Spieler sind ausgenommen.
- **Grenzen:** Die Vanilla-Dauern habe ich nicht gegen deinen Server geprüft. Ändern Datenpakete oder Plugins die Verzehrzeit, das Item aus der
  Liste nehmen. Offhand wird nicht geprüft. Ungetestet: weder gebaut noch auf einem Server geprüft.

## Paket-Limiter (`PacketLimiter`)

Begrenzt **Bewegungspakete** (Position, Rotation, Boden) pro Spieler auf standardmäßig **27 pro Sekunde**. Ein normaler
Client sendet 20, mehr kommt von Timer-Cheats, Blink-Bursts und Paket-Floods. Ein Limit auf *alle* Pakete wäre mit 27/s
zu knapp, weil Schwingen, Klicks, Slot-Wechsel und Keep-Alives dazukommen; deshalb zählt nur die Bewegung.

- **Ablauf:** gleitendes 1-Sekunden-Fenster pro Spieler. Pakete über dem Limit werden verworfen, bevor Paper und die
  Grim-Engine sie sehen (Priorität LOWEST), damit Server und Prediction konsistent bleiben.
- **Kick:** Wer in `kick-after-seconds` (Standard 5) Sekunden innerhalb von `violation-window-seconds` (Standard 10)
  das Limit reißt, wird gekickt; `0` heißt nur verwerfen. Staff bekommt vorher einen Alert (höchstens einen pro Fenster).
- **Ein/Aus:** `/ac limiter on|off|status|reload`, **Standard an**. Der Zustand bleibt über Neustarts erhalten
  (Datei `plugins/CactusAC/packetlimiter.off`, wie beim Raum-Culling). `/ac status` zeigt Zustand, verworfene Pakete und Kicks.
- **Ausnahmen:** Bypass-Spieler und Bedrock-Spieler. Der Bypass-Status wird alle fünf Sekunden im Hauptthread
  aktualisiert, neue Spieler sind also kurz nicht ausgenommen.
- **Braucht die laufende Grim-Engine** (PacketEvents). Ohne Engine meldet das Plugin „nicht verfügbar“ und
  `/ac limiter` sagt es auch.
- **Risiko:** Nach einem Lag-Spike kommen gestaute Pakete gebündelt an. Ein zu knappes Limit verwirft dann auch
  legitime Pakete und der Spieler wird zurückgesetzt. Darunter als 27 würde ich nicht gehen, bei Problemen eher
  `kick-after-seconds` erhöhen oder auf `0` stellen.
- **Ungetestet:** weder gebaut noch auf einem Server geprüft. Mit dem Debugging Client (Timer, Blink) prüfen.

## Eigene Movement-Checks schrittweise an Grim abgeben

Die Grim-Engine (Prediction-Engine, Timer, NoFall, Knockback, Sprint, Elytra, Vehicle) ist schon eingebaut und
läuft mit `engine.enabled: true`. Unsere eigenen Movement-Checks (`SpeedCheck`, `MovementChecks`,
`PacketMovementChecks`) sind einfachere Bukkit-/Paket-Näherungen mit großzügigen Grenzen und überlappen damit.
Statt sie auf einmal zu löschen, gibt `engine.replaces` in der `config.yml` einzelne Checks an Grim ab:

- Ein abgegebener Check läuft nicht mehr, solange die Engine **wirklich läuft**. Fällt die Engine aus oder ist
  `engine.enabled: false`, springt der eigene Check automatisch wieder ein (keine Schutzlücke).
- Schlüssel wie unter `movement.*` und `speed`: `speed, strafe, longjump, highjump, airjump, noweb, noclip, nofall,
  timer, blink, velocity, step, jesus, spider`.
- **Aktuell abgegeben (Standard):** `speed, strafe, longjump, highjump, airjump, jesus, nofall, blink, velocity,
  noweb, noclip, step, spider, timer`. Damit ist die gesamte Liste der eigenen Movement-Checks an Grim übergeben.
  Grims Vorhersage deckt Geschwindigkeit, Luftbewegung, Sprünge, Flüssigkeiten, Netz, Stufen und Wandklettern ab;
  NoFall (`GroundSpoof`), Knockback (`KnockbackHandler`) und Timer (`Timer`, `NegativeTimer`, `TickTimer`) haben
  eigene Grim-Module. Noch eigen laufen nur Crits, ChestAura/BedAura und Strongpearl (haben kein Grim-Gegenstück).
- **Blink ist kein 1:1-Ersatz:** Grim hat keinen eigenen Blink-Check. Eine Pause mit anschließendem Sprung wird über
  Timer-Balance und Prediction-Offset gefangen, nicht über ein eigenes Muster. Mit dem Debugging Client prüfen.
- **NoClip ist ebenfalls kein 1:1-Ersatz:** Grim fängt Bewegung durch Blöcke über die Prediction (`Phase`), nicht über
  ein eigenes Muster wie unser Check. Mit dem Debugging Client prüfen.
- `/ac status` zeigt, was an Grim abgegeben ist.

Die Strafen für Grim-Treffer laufen über `plugins/CactusAC/grim/punishments.yml`, nicht über `kick-vl` und
`movement.alert-only`. Vor jeder weiteren Stufe dort prüfen, dass Setback und Kick so eingestellt sind, wie du
es willst. **Ungetestet:** weder gebaut noch auf einem Server geprüft; ob Grim die abgegebenen Cheats mit
deinen Einstellungen wirklich fängt, zeigt erst ein Test mit dem Debugging Client.

## SignProbe (paketbasierte Mod-Erkennung, experimentell)

`SignProbe` ersetzt die frühere `GhostSignProbe` (ProtocolLib, nie getestet, siehe unten warum) und ist der
Standardweg der Mod-Erkennung, sobald die eingebaute Grim-Engine läuft. Sie nutzt deren PacketEvents, braucht
also kein ProtocolLib. Läuft die Engine nicht oder schlägt das Registrieren fehl, übernimmt `ModProbe`
(echter Block über Bukkit-Events, maximal 8 Keys) wie bisher.

**Ablauf:** Das Schild existiert nur als Paket beim einen Spieler (`BLOCK_CHANGE`, `BLOCK_ENTITY_DATA`,
`OPEN_SIGN_EDITOR`, `CLOSE_WINDOW`). Pro Schild stehen drei Keys und in der vierten Zeile ein zufälliger Marker.
Die Antwort (`UPDATE_SIGN`) wird anhand des Markers dem Schild zugeordnet und abgefangen, Paper sieht sie nie.
Beliebig viele Keys: je drei pro Schild nacheinander. Antwortet der Client nicht, geht es nach
`probe.sign-timeout-ms` mit dem nächsten Schild weiter, verspätete Antworten werden noch ausgewertet.

**Gegenüber dem gelieferten "Blackouts Mini Mod Blocker" geändert:**
- Marker und Fallback-Texte sind pro Probe zufällig, es gibt keinen festen Präfix, auf den ein Cheat filtern könnte.
- **Kontroll-Schild** zuerst: zwei unbekannte Translation-Keys und ein unbekannter Keybind. Löst der Client dort
  etwas auf oder liefert er den Rohtext zurück, werden seine Antworten verworfen. Das verhindert Fehlalarme durch
  Clients, die Schildtext unerwartet behandeln. Im Testbefehl steht das im Ergebnis.
- **Keybind-Probe** (`probe.keybinds`): Registriert eine Mod einen echten Keybind, löst der Client ihn zur Taste
  auf, sonst kommt der rohe Name zurück. Das könnte Mods ohne Lang-Datei fassbar machen (Wurst, Aoba, siehe
  Abschnitt unten). **Es ist noch kein Keybind eingetragen**, weil ich keinen davon an einer echten Jar geprüft habe.
- Block-Entity-Typ über `BlockEntityTypes.SIGN` statt fester Zahl, Schildhöhe wird begrenzt, Zustand pro Spieler
  ist gegen Netty-/Hauptthread-Rennen abgesichert.
- Nur Clients ab 1.21.5 werden geprüft (dort ist Schildtext ein NBT-Textkomponenten-Format), andere werden übersprungen.

**Warum `GhostSignProbe` entfernt wurde:** Sie schrieb die Schildzeilen als JSON-Strings in die NBT-Daten. Ab 1.21.5
erwartet der Client dort Textkomponenten als NBT. Ein String wäre als reiner Text angezeigt worden, also nie als
Übersetzung aufgelöst, und die Auswertung hätte jeden Spieler als "Mod erkannt" gemeldet. Das stand wegen
`ghost-sign: false` nie live, war aber ein echter Fehler. Außerdem wurde das Ghost-Schild nie zurückgesetzt und
jedes beliebige `UPDATE_SIGN` des Spielers als Antwort gewertet.

**Herkunft und Lizenz:** Der Mod Blocker ist ein eigenes Projekt des CactusAC-Autors. Den Paketablauf darin hat er aus
Paragon Anticheat übernommen (laut Autor Apache-2.0, von mir nicht geprüft). `SignProbe` ist neu geschrieben und verändert;
Apache-2.0 ist mit GPL-3.0 vereinbar. Pflichten und offene Punkte stehen in `NOTICE.md`. Die mitgelieferte
PacketEvents-Kopie des Blockers wurde **nicht** übernommen.

**Nicht getestet:** weder kompiliert noch gegen einen laufenden Server geprüft. Erst `/ac probe <spieler>` mit einem
Client mit und ohne Mod ausprobieren (meldet nur das Ergebnis, kickt nicht).

## Meteor zusätzlich über ModProbe (unabhängig von ServerSpoof)

Ergänzung zum ServerSpoof-Fund unten: ServerSpoof fängt nur Pakete ab (`BrandPayload`, Plugin-Kanäle),
nicht die lokale Übersetzungsauflösung des Clients. Meteors eigene `assets/meteor-client/lang/en_us.json`
hat genau drei Keys, einer davon `key.meteor-client.open-gui` = "Open GUI" — direkt in der Jar verifiziert,
nicht geraten. Der steht jetzt zusätzlich unter `probe.keys` als `meteor`. Ein Meteor-Nutzer müsste also
nicht nur ServerSpoof vollständig konfigurieren (inklusive manuellem Eintrag von "meteor" in dessen eigene
Channel-Blockliste, siehe unten), sondern zusätzlich auch noch diesen dritten, unabhängigen Weg kennen und
umgehen können — und dafür gibt es in Meteor selbst keine eingebaute Gegenmaßnahme.

## Die neun Mods aus "Bitte auf dem Server unbrauchbar machen.zip"

Ergebnis pro Mod, jeweils geprüft am echten Code, nicht geraten:

| Mod | Weg | Status |
|---|---|---|
| Meteor | Brand/Kanal | schon vorher abgedeckt |
| LiquidBounce | Brand/Kanal | schon vorher abgedeckt |
| CheatUtils (Freecam) | ModProbe | schon vorher abgedeckt |
| SeedCrackerX | ModProbe | siehe Abschnitt unten |
| **BleachHack** | Brand (best effort) | `bleachhack` in `blocked-brands`, siehe Einschränkung unten |
| **Medved (Grizzly)** | Brand (best effort) | `medved` in `blocked-brands`, siehe Einschränkung unten |
| **Freecam (eigenständig)** | ModProbe | `freecam: "fml.menu.mods.info.description.freecam"` |
| **BetterMaceSwap** | ModProbe | `bettermaceswap: "key.bettermaceswap.trigger_bot_toggle"` |
| **Wurst, Aoba, Baritone(-Meteor)** | — | aktuell nicht fassbar, siehe unten |
| ExploitPreventer | — | kein verlässlicher Weg gefunden, siehe vorheriger Abschnitt |

**BleachHack und Medved — Brand ist einstellbar, kein verlässlicher Schutz.** Beide haben ein eigenes,
im Mod umschaltbares Brand-Modul (BleachHack: Feld `BRAND` über einen `ProtocolScreen`; Medved: Modul
„Client Brand" mit den Optionen `VANILLA`/`CUSTOM`). Der Eintrag in `blocked-brands` fängt nur Spieler,
die dieses Modul nicht aktiv umstellen. Wer es bewusst auf `vanilla` setzt, kommt am Brand-Check vorbei.
Das ist keine Lücke im Plugin, sondern die grundsätzliche Grenze von Brand-Erkennung.

**ModProbe wurde erweitert, um die zwei neuen Mods überhaupt noch einzutragen zu können.** Vorher passten
nur 4 Keys auf ein Schild (eine Seite, vier Zeilen); mit SeedCrackerX, Freecam und BetterMaceSwap war die
Vorderseite voll. `ModProbe` nutzt jetzt zweistufig auch die Rückseite (`Player#openSign(Sign, Side)`,
`SignChangeEvent#getSide()`, beides reale Paper-API), macht bis zu 8 Mods pro Durchlauf statt 4.

**Fund bei BetterMaceSwap:** kein reines "Mace-Tausch-Helferlein", wie der Name suggeriert. Die Keybind-Liste
enthält `trigger_bot_toggle`, `aim_assist_toggle` und `aim_lock_toggle` — eingebauter TriggerBot und Aim-Assist.
Gehört klar in die Kick-Liste, der Probe-Key ist entsprechend gewählt.

**Wurst, Aoba und Baritone(-Meteor): kein Weg gefunden, der aktuell funktioniert.** Alle drei haben
überhaupt keine `assets/<modid>/lang/*.json` — ihre Oberflächen sind komplett eigen gerendert, nicht über
Minecrafts Übersetzungssystem. `ModProbe` hat damit nichts, worauf sie anspringen könnte, unabhängig vom
gewählten Key. Einen eigenen Netzwerk-Kanal oder eine erkennbare Brand-Änderung habe ich bei keinem der
drei gefunden. Das heißt nicht, dass sie unsichtbar bleiben: Fliegt, schlägt oder gräbt jemand damit
tatsächlich auffällig, fangen das weiterhin Grim, MX und die eigenen Verhaltens-Checks (Speed, Scaffold,
KillAura, Xray-Muster) — nur die reine Mod-Erkennung beim Join greift bei diesen dreien nicht.

## SeedCrackerX in der Mod-Erkennung (join → Kick)

Du hast den Quellcode von **SeedCrackerX** hochgeladen (`kaptainwutax/seedcrackerX`, MIT-Lizenz, reiner
Client-Mod, `environment: client`). Wie Cheat Utils hat er keinen eigenen Plugin-Kanal und ändert die
Client-Brand nicht, Erkennung läuft deshalb über dieselbe Translation-Key-Probe wie bei Freecam. In der
`config.yml` unter `probe.keys` steht jetzt zusätzlich:

```yaml
seedcrackerx: "finder.buriedTreasures"
```

Der Key stammt aus `assets/seedcrackerx/lang/en_us.json` und wurde gegen die hochgeladene Version geprüft
(kein Rateschuss wie bei der auskommentierten Meteor-Zeile). Löst der Client ihn auf, ist SeedCrackerX
installiert → Kick mit `No hacked clients are allowed`, genau wie bei Cheat Utils. Kein neuer Code nötig,
`ModProbe` ist dafür bereits generisch, nur die Config-Zeile kam dazu.

**Fund beim Durchsehen, der dich direkt betrifft:** SeedCrackerX hat eine eingebaute Option
`settings.antiXrayMode`. Laut Beschreibung im eigenen Lang-File schickt sie absichtlich zusätzliche Pakete,
wenn ein Dungeon-Boden nicht nur aus Bruchstein besteht, um den Server dazu zu bringen, die echten Blöcke
zurückzusenden — das ist ein gezielter Trick gegen genau den Paper-Anti-Xray-Mechanismus, den du in diesem
Projekt einsetzt. Der Key ist standardmäßig an (laut Kommentar im Original seit Version 2.9.0 fest aktiv).
Das ändert nichts an der Kick-Erkennung oben (die Mod wird so oder so direkt beim Join geblockt, bevor sie
überhaupt etwas tun kann), aber falls jemand über andere Wege Zugriff auf Erz-Pakete sucht, ist das ein
Muster, das ein zusätzlicher Xray-Statistik- oder Paket-Rate-Check erkennen könnte.

## Raum-Culling (`/ac roomcull`)

**Ziel:** Freecam, Xray-Texturepacks und "Hoehlen-/Basefinder" sehen nur, was der Server ihnen schickt. Spieler ohne
Bypass bekommen deshalb unter der Oberflaeche nur den Teil der Welt, den sie von ihrer echten Position aus sehen
koennten. Die Welt auf dem Server bleibt unveraendert (Redstone, Farmen, Mobs laufen normal), nur die Pakete an diesen
einen Spieler sind anders.

**Was sichtbar ist** (je Spieler, unter der Oberflaeche einer Spalte):
1. der zusammenhaengende offene Raum um die Augenposition (Luft, Wasser, Lava, Glas, Laub ... alles, was nicht
   vollstaendig undurchsichtig ist), bis `radius` Bloecke weit;
2. offene Raeume, in die man von draussen durch Oeffnungen hineinsehen kann (Fenster, Tueren, Hoehleneingaenge),
   `window-depth` Bloecke tief;
3. die Bloecke direkt an diesen Raeumen (Waende, Erz in der Wand);
4. Bloecke, die seitlich zur Luft frei liegen (Klippenwaende, Hauswaende von aussen);
5. ein Wuerfel (`margin`) um den Spieler.
Alles andere unter der Oberflaeche geht als Stein (ab y=0) bzw. Deepslate (darunter) raus. Ueber der Oberflaeche
(Himmel, Gebaeude, Baeume) bleibt alles wie es ist. Das schuetzt nebenbei vor Xray (Erz im Fels ist nur Stein).

**Technik:** Chunk-Pakete werden per ProtocolLib in einem asynchronen Thread umgeschrieben (Codec nach dem Vorbild von
Orebfuscator). Block-Change-Pakete in versteckten Bereichen werden verworfen, neu sichtbare Bloecke per Block-Update
nachgeschickt (`reveal-per-tick`). Die Sichtberechnung laeuft in einem eigenen Thread auf einem Welt-Cache, der aus den
gesendeten Chunk- und Block-Change-Paketen gefuellt wird. Auf dem Hauptthread laeuft nur das Nachsenden.

**Sicherheitsnetz:** Jeder Fehler laesst das Original-Paket unveraendert durch. Die ersten 300 umgeschriebenen Chunks
werden zusaetzlich nach dem Schreiben wieder eingelesen und verglichen. Nach `max-failures` Fehlern schaltet sich das
Modul selbst aus. `/ac roomcull off` schaltet es dauerhaft ab (Marker-Datei `roomcull-disabled`), `on` wieder ein;
beim Umschalten werden die Chunks aller Spieler neu gesendet.

**Befehle:** `/ac roomcull status` (Zaehler, Fehler, Rechenzeit), `on`, `off`, `reload` (liest die Config neu).

**Grenzen (bekannt):**
- Nur Overworld-Welten. Nether (Decke) und End sind nicht abgedeckt.
- Entities (Spieler, Mobs) und Lichtdaten werden nicht gefiltert: Freecam sieht weiterhin Spieler in versteckten Raeumen.
- Schilder-Text und andere Block-Entity-Daten in nachtraeglich freigegebenen Bloecken fehlen, bis der Chunk neu geladen
  wird. Block-Entities in versteckten Bereichen werden nicht mitgeschickt.
- Beim Teleport, schnellem Fall oder Elytra kann die Freigabe kurz hinterherhinken (Spieler sieht kurz Stein, Client
  kann kurz zuruecksetzen). `margin` und `recompute-distance` steuern das.
- Sehr grosse Hoehlen werden bei `max-nodes` abgeschnitten (Meldung im Log).
- Spieler mit Bypass (`cactusac.staff`, `cactusac.admin`, Op, `bypass.txt`) bekommen alles unveraendert.

**Tests:** Codec, Flood-Fill und die Versteck-Logik sind reines Java und lassen sich ohne Server pruefen:
`javac -d /tmp/rc src/main/java/dev/cactusac/RoomCullCodec.java src/main/java/dev/cactusac/RoomCullGrid.java src/main/java/dev/cactusac/RoomCullHide.java docs/RoomCullTest.java && java -cp /tmp/rc dev.cactusac.RoomCullTest`
Nicht abgedeckt (und ungetestet) sind die Teile, die Paper und ProtocolLib brauchen (Paketanbindung, Registry-Reflection).

## Movement-Checks (`movement:` in der config.yml)

Alle melden zunaechst nur als Alert (`movement.alert-only: true`); mit `false` zaehlen sie wie die anderen Checks auf
`kick-vl`. Bei einem Treffer wird der Spieler zur letzten sauberen Position zurueckgesetzt (`movement.setback`).
Bedrock-Spieler werden ausgelassen (`movement.skip-bedrock`). Spieler mit Bypass werden nicht geprueft.

### Pro Tick, Bukkit-Variante (Ideen und Schwellen aus LinoAC, MIT) - `MovementChecks`

| Check | Was geprueft wird |
|---|---|
| Step | Aufstieg ueber Stufenhoehe + 0,1 in einem Tick bei gemeldetem `onGround` in zwei Ticks hintereinander |
| Jesus | auf tiefem Wasser/Lava mit `onGround` und Bewegung, konstante Hoehe ueber 8 Ticks, zu schnell im Wasser |
| Spider | Aufwaerts an einer Wand ohne Bodenkontakt laenger als ein Sprung (mit Sprungkraft-Effekt) plus `extra-ticks` |
| Criticals | Crit, obwohl der Spieler exakt auf einem Block steht und vorher am Boden lief; erst ab dem zweiten Treffer |
| ChestAura / BedAura | Behaelter oeffnen oder Betten benutzen/abbauen ausser Reichweite, durch Bloecke hindurch oder zu viele verschiedene Ziele pro Sekunde (`AuraChecks`) |
| StrongPearl | Startgeschwindigkeit einer vom Spieler geworfenen Perle ueber 1,5 + gemessene Eigenbewegung (`PearlGuard`) |

**ChestAura und BedAura:** Der Vanilla-Server prueft bei Interaktionen nur die Entfernung (Reichweite + 1 Block), aber
keine Sichtlinie. `AuraChecks` prueft zusaetzlich (1) die Reichweite von den Augen zur naechsten Stelle des Blocks gegen
`BLOCK_INTERACTION_RANGE` + `reach-tolerance`, (2) die Sichtlinie: von den Augen zu 55 Punkten am Block (Mitte und ein 3x3-Raster je Seite) wird ein
Strahl wie beim Client gezogen (Gras und Blumen blockieren auch); trifft keiner den Block (oder seine andere
Doppelkisten-/Bett-Haelfte) zuerst, liegt etwas dazwischen, und (3) die Rate verschiedener Behaelter bzw. Betten pro
Sekunde. Geprueft werden Rechtsklick auf Kisten, Fässer, Shulkerkisten, Ofen, Trichter, Werfer, Spender, Braustaender,
Crafter und Betten sowie das Abbauen von Betten und Behaeltern. Bett-Bomben von Hand (platzieren, klicken) gehen
durch, solange sie die Rate nicht ueberschreiten (Standard 12 Betten bzw. 8 Behaelter pro Sekunde, nur ein
Nebenschutz). Bei einem Treffer wird die Aktion verhindert (`movement.aura.cancel`, Standard an, unabhaengig von
`alert-only`): der Behaelter bleibt zu, das Bett wird nicht abgebaut. Das ist der eigentliche Schutz, zum Beispiel in
BedWars gegen das Abbauen eines Betts durch Bloecke. Nach mehr als 8 Fehlversuchen pro Sekunde werden weitere Versuche
ohne Strahlen abgelehnt (Schutz vor Flut). Grenzen: kein Rotationsvergleich, Lag kann die Sichtlinie
verfaelschen (das Raster aus 55 Punkten und die Toleranz fangen das meist ab).

**Strongpearl:** Das Modul wirft Perlen bis zu achtmal schneller und weiter als normal. `PearlGuard` begrenzt beim
Wurf (`ProjectileLaunchEvent`) die Geschwindigkeit auf 1,5 + Eigenbewegung des Werfers + `movement.pearl.margin`. Die
Eigenbewegung wird aus den vom Server angenommenen Positionen der letzten Ticks gemessen, nicht aus dem, was der Client
meldet: eine gefaelschte Bewegung erhoeht die Grenze nicht, echte (TNT-Wurf, Elytra, Fallen) schon. Die Begrenzung
gilt immer, die Meldung folgt `movement.alert-only`. Perlen-Kanonen bleiben unberuehrt: Dispenser sind kein Spieler, und
Beschleunigung durch Explosionen oder Wind passiert nach dem Start. Nicht abgedeckt: ein verschobener Startpunkt der
Perle und alles, was die Perle erst im Flug beschleunigt.

### Pro Paket (Ideen und Schwellen aus GuardianSRC, GPL-3.0) - `PacketMovementChecks`, braucht ProtocolLib

Ein ProtocolLib-Listener kopiert die Bewegungsdaten jedes Pakets (Position, `onGround`, Zeit) in eine Warteschlange. Auf
dem Hauptthread werden sie `packet-delay-ms` (80 ms) spaeter der Reihe nach geprueft, damit die Welt vorher gesendete
Aktionen schon abbildet. Die Unterstuetzung ("steht auf einem Block") wird ueber die Kollisionsboxen der Bloecke
bestimmt, Boote und Shulker zaehlen auch. Auffaelligkeiten laufen in einen Puffer, erst mehrere (oder eine schwere)
loesen aus.

| Check | Was geprueft wird |
|---|---|
| NoFall | `onGround` gemeldet nach mehr als 2 Bloecken Fall ohne Boden (oder mehr als 1 Block bei schnellem Fall) |
| Blink | Pause von mehr als 350 ms zwischen Positionspaketen, danach weiter bewegt als moeglich |
| Timer | anhaltend mehr als 24 Bewegungspakete pro Sekunde (drei Sekunden in Folge) |
| HighJump | Aufstieg in der Luft ueber der Sprunghoehe (mit Sprungkraft-Attribut und -Effekt) |
| AirJump | Aufwaertsbewegung nach Fallen oder Beschleunigung mitten in der Luft |
| LongJump | horizontal schneller in der Luft als die Startgeschwindigkeit erlaubt |
| Strafe | Richtungswechsel in der Luft ohne Luftwiderstand-Verlauf |
| NoWeb | Bewegung im Spinnennetz ueber der erlaubten Geschwindigkeit |
| NoClip | Bewegung durch feste Bloecke (ohne Tueren, Zaeune, Stufen u. ae.) |
| Velocity | keine Aufwaertsreaktion auf einen Rueckstoss (nur Anti-Knockback ohne Reaktion) |

Ausnahmen (u. a.): Creative, Spectator, Fliegen, Elytra, Fahrzeuge, Riptide, Fluessigkeiten, Leitern, Ranken, Netze
(ausser bei NoWeb), Levitation, Langsames Fallen, geaenderte Schwerkraft/Groesse, Kolben, Honig, Schleimblock und
Betten, Eis, Bloecke setzen und abbauen (600 ms), Teleport, Join und Respawn, Rueckstoss durch Server-Velocity oder
Schaden.

**Nicht uebernommen:** NoSlow (braucht eine Verfolgung der Item-Nutzung), BoatFly (Fahrzeug-Pakete), WallHit und
CrystalAura (Kampfverlauf). ClickTP gibt es in GuardianSRC nur als leere Huelle ohne Logik. Fly, Mace-Schaden,
Cooldown-Reset und NoHunger sind bewusst nicht angefasst.

**Grenzen:** Einfache Heuristiken, keine Simulation. Die Schwellenwerte stammen aus fremden Projekten und sind auf
diesem Server nicht kalibriert: erst die Alerts beobachten, dann `alert-only` auf `false` stellen. Mit Grim daneben
ueberschneiden sich NoFall, Step, Jesus, Spider, Timer, HighJump, AirJump, Strafe und NoClip.

## Kinetix: Vertikal-Prediction (in Arbeit, noch nicht an Checks angebunden)

`KinetixEngine` ist der erste Baustein einer echten Bewegungs-Simulation (wie bei Grim "PredictionEngine" genannt),
hier unter eigenem Namen und von Grund auf neu geschrieben: reines Java ohne Bukkit, testbar ohne Server (siehe
`docs/KinetixTest.java`). Pro Spieler haelt ein `KinetixEngine.State` (Y-Geschwindigkeit, onGround), und
`KinetixEngine.step(state, input)` rechnet einen Tick vor: Schwerkraft (0.08, in Fluessigkeiten 0.02, bei
langsamem Fallen 0.01), Luftwiderstand (0.98, Wasser 0.8, Lava 0.5), Sprung (0.42 + 0.1 je Sprungkraft-Stufe),
Levitation (konvergiert auf 0.05 je Stufe) sowie Landung und Deckenkontakt. Ausnahmen wie Explosionen oder
Server-Velocity werden ueber `Input.knownVelocityY` fuer einen Tick durchgereicht, statt vorhergesagt zu werden.

Naechste Schritte (noch offen): Mapping von Bukkit/ProtocolLib-Zustand (Bloecke, Effekte, Attribute) auf
`KinetixEngine.Input`, Anbindung an `PacketMovementChecks` als Ersatz fuer die bisherigen Step/NoFall/HighJump/
AirJump/LongJump-Heuristiken, danach ggf. horizontale Bewegung (Sprint, Sneak, Reibung je Blocktyp).

Test: `javac -d /tmp/kt src/main/java/dev/cactusac/KinetixEngine.java docs/KinetixTest.java && java -cp /tmp/kt dev.cactusac.KinetixTest`

## Grim-Engine (eingebaut)

CactusAC enthaelt jetzt die komplette Prediction-Engine und die Checks von GrimAC. Der Start laeuft ueber
`dev.cactusac.host.EngineLoader` (nach dem Vorbild von `GrimACBukkitLoaderPlugin`): `onLoad` laedt, `onEnable` startet,
`onDisable` stoppt. `engine.enabled: false` in der `config.yml` schaltet sie ab. Ist GrimAC zusaetzlich als eigenes
Plugin installiert, bleibt die eingebaute Engine aus (Log-Hinweis).

**Dateien:** Grims Konfiguration, Meldungen und Strafen liegen unter `plugins/CactusAC/grim/` (`config.yml`,
`messages.yml`, `punishments.yml`, `discord.yml`, `database.yml`), getrennt von der `config.yml` von CactusAC. Befehle und
Rechte sind die von Grim (`/grim ...`, `grim.*`).

**Umbenennung:** Beim Bauen (`./gradlew build`, Ergebnis `build/libs/CactusAC-1.0.0.jar`) benennt Shadow alle
eingepackten Pakete um. Im Quellbaum bleibt `ac.grim.grimac`, damit sich Updates von Grim vergleichen lassen.

**Stand:** Nicht gebaut und nicht gestartet. Geprueft habe ich, dass alle 2.764 `ac.grim.grimac`-Importe im Projekt
oder im GrimAPI-Repo (gleiche Version 1.6.0.13) aufloesbar sind und dass es keine Syntaxfehler gibt. Die Abhaengigkeiten
(`maven.grim.ac`, PacketEvents-Snapshot, Cloud, Configuralize ...) konnte ich nicht aufloesen. Beim ersten Bauen sind
Fehler bei Repositories, Lombok oder API-Unterschieden zwischen Paper 1.21.11 und der 1.20.6-API, gegen die Grim
gebaut ist, zu erwarten.

**Offen:** Mapping von Grims Flags auf das Alert- und VL-System von CactusAC (Flag-Ereignisse, `punishments.yml`), Abbau
der Ueberschneidungen mit unseren Checks (NoFall, Step, Jesus, Spider, Timer, Reach u. a.) und Entscheidung, ob
`KinetixEngine` (Vertikal-Prediction) stehen bleibt: sie ist mit Grims Engine ueberfluessig.
**Bundled:** Der Mechanismus `bundled/` (legt Grim- und MX-Jars als eigene Plugins ab) wird fuer Grim nicht mehr
gebraucht und sollte nicht mit der eingebauten Engine kombiniert werden.

