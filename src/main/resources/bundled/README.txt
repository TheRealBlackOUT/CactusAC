Hier die Plugin-Jars hineinlegen, die in CactusAC eingebettet werden sollen, dann neu bauen.

Beim ersten Start kopiert CactusAC jede Jar aus diesem Ordner nach plugins/,
sofern ein Plugin mit demselben Namen nicht schon vorhanden ist.
Bereits vorhandene Dateien werden nie überschrieben.
Danach muss der Server einmal neu gestartet werden.

Für GrimAC und MX brauchst du je nach Build zusätzliche Abhängigkeiten mit in diesem Ordner:

- GrimAC: entweder die "shaded"/"all"-Variante aus bukkit/build/libs/ (hat PacketEvents schon
  eingebaut, dann reicht eine Datei), oder die normale Variante PLUS packetevents-spigot.jar
  separat daneben legen.
- MX: braucht zusätzlich ProtocolLib.jar (offizielle Spigot-/GitHub-Release von ProtocolLib),
  sonst startet MX gar nicht.

Beispiel-Inhalt dieses Ordners für beide Anticheats:
  GrimAC-shaded.jar
  MX.jar
  ProtocolLib.jar
