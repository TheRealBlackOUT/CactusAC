plugins {
    java
    id("com.gradleup.shadow") version "9.3.0"
    id("io.freefair.lombok") version "9.0.0"
}

group = "dev.cactusac"
version = "1.0.0"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

// Versionen der uebernommenen Grim-Engine (aus Grims libs.versions.toml, Stand der Quellen im Projekt)
val grimApiVersion = "1.6.0.13"
val packetEventsVersion = "2.14.1+addb80e-SNAPSHOT"
val adventureVersion = "4.26.1"
val cloudVersion = "2.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.dmulloy2.net/repository/public/") // ProtocolLib

    // Grim-API, PacketEvents (Release und Snapshot)
    exclusiveContent {
        forRepositories(
            maven("https://maven.grim.ac/public/releases") { mavenContent { releasesOnly() } },
            maven("https://maven.grim.ac/public/snapshots") { mavenContent { snapshotsOnly() } },
            maven("https://repo.grim.ac/snapshots")
        )
        filter {
            includeGroup("ac.grim.grimac")
            includeGroup("com.github.retrooper")
        }
    }
    exclusiveContent {
        forRepository { maven("https://repo.viaversion.com") { mavenContent { releasesOnly() } } }
        filter { includeGroup("com.viaversion") }
    }
    exclusiveContent {
        forRepository { maven("https://nexus.scarsz.me/content/repositories/releases") { mavenContent { releasesOnly() } } }
        filter { includeGroup("github.scarsz") }
    }
    exclusiveContent {
        forRepository { maven("https://repo.opencollab.dev/maven-releases/") { mavenContent { releasesOnly() } } }
        filter { includeGroup("org.geysermc.api") }
    }
    exclusiveContent {
        forRepository { maven("https://repo.opencollab.dev/maven-snapshots/") { mavenContent { snapshotsOnly() } } }
        filter {
            includeGroup("org.geysermc.floodgate")
            includeGroup("org.geysermc.cumulus")
            includeModule("org.geysermc", "common")
            includeModule("org.geysermc", "geyser-parent")
        }
    }
    exclusiveContent {
        forRepository { maven("https://repo.extendedclip.com/content/repositories/placeholderapi/") }
        filter { includeGroup("me.clip") }
    }
    exclusiveContent {
        forRepository { maven("https://libraries.minecraft.net") { mavenContent { releasesOnly() } } }
        filter { includeModule("com.mojang", "brigadier") }
    }
}

dependencies {
    // --- Server und optionale Plugins (nicht eingepackt) ---
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    // Optional: Versionsnummer vor dem Bauen gegen die aktuelle ProtocolLib-Release pruefen.
    compileOnly("net.dmulloy2:ProtocolLib:5.3.0")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("org.jetbrains:annotations:24.1.0")
    compileOnly("org.mongodb:mongodb-driver-sync:5.3.1")
    compileOnly("org.geysermc.api:base-api:1.0.2") { isTransitive = false }
    compileOnly("org.geysermc.floodgate:api:2.0-SNAPSHOT:shaded") { isTransitive = false }
    compileOnly("com.viaversion:viaversion:5.9.0")
    compileOnly("com.viaversion:viabackwards:5.9.0")
    compileOnly("io.netty:netty-all:4.1.85.Final")
    compileOnly("ac.grim.grimac:grim-internal-shims:$grimApiVersion")

    // --- Grim-Engine (wird eingepackt und umbenannt, siehe shadowJar) ---
    implementation("com.github.retrooper:packetevents-spigot:$packetEventsVersion")
    implementation("org.incendo:cloud-core:$cloudVersion")
    implementation("org.incendo:cloud-processors-requirements:1.0.0-rc.1")
    implementation("org.incendo:cloud-paper:2.0.1")
    implementation("github.scarsz:configuralize:1.4.1:slim") { exclude(group = "org.yaml", module = "snakeyaml") }
    implementation("org.yaml:snakeyaml:2.2")
    implementation("it.unimi.dsi:fastutil:8.5.15")
    implementation("net.kyori:adventure-text-minimessage:$adventureVersion")
    implementation("net.kyori:adventure-platform-bukkit:4.4.0")
    implementation("com.zaxxer:HikariCP:7.0.2")
    implementation("ac.grim.grimac:GrimAPI:$grimApiVersion")
    implementation("ac.grim.grimac:grim-internal:$grimApiVersion")
    implementation("ac.grim.grimac:grim-bukkit-internal:$grimApiVersion")
    runtimeOnly("org.slf4j:slf4j-jdk14:2.0.17")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
    // Grim liest nur build.version; die uebrigen Platzhalter bekommen feste Werte
    filesMatching("grimac.properties") {
        expand(
            "timestamp" to System.currentTimeMillis().toString(),
            "git_commit" to "cactusac",
            "git_branch" to "main",
            "git_org" to "cactusac",
            "git_repo" to "CactusAC",
            "version" to project.version,
            "build_shade_pe" to "true",
            "build_relocate" to "true",
            "build_release" to "true"
        )
    }
}

tasks.jar {
    archiveBaseName.set("CactusAC")
    archiveClassifier.set("plain")
}

tasks.shadowJar {
    archiveBaseName.set("CactusAC")
    archiveClassifier.set("")
    mergeServiceFiles()

    // Alle eingepackten Pakete umbenennen: die uebernommene Grim-Engine und ihre Bibliotheken liegen danach unter
    // dev.cactusac.*, damit sie nicht mit einem separat installierten GrimAC, PacketEvents usw. kollidieren.
    relocate("ac.grim.grimac", "dev.cactusac.engine")
    relocate("com.github.retrooper.packetevents", "dev.cactusac.libs.packetevents.api")
    relocate("io.github.retrooper.packetevents", "dev.cactusac.libs.packetevents.impl")
    relocate("net.kyori", "dev.cactusac.libs.kyori")
    relocate("org.incendo.cloud", "dev.cactusac.libs.cloud")
    relocate("github.scarsz.configuralize", "dev.cactusac.libs.configuralize")
    relocate("com.zaxxer.hikari", "dev.cactusac.libs.hikari")
    relocate("it.unimi.dsi.fastutil", "dev.cactusac.libs.fastutil")
    relocate("org.yaml.snakeyaml", "dev.cactusac.libs.snakeyaml")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
