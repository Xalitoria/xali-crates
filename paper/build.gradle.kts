import mc.xalitoria.gradle.repo.mavenCodeMC
import mc.xalitoria.gradle.repo.mavenCodeMCPublic
import mc.xalitoria.gradle.repo.mavenDmulloy2
import mc.xalitoria.gradle.repo.mavenHelpChat
import mc.xalitoria.gradle.repo.mavenJitpack
import mc.xalitoria.gradle.repo.mavenNexo
import mc.xalitoria.gradle.repo.mavenPaperMC
import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    alias(libs.plugins.shadow)
}

repositories {
    mavenPaperMC()
    mavenCodeMC()
    mavenCodeMCPublic()
    mavenDmulloy2()
    mavenHelpChat()
    mavenJitpack()
    mavenNexo()
}

dependencies {
    implementation(sibling("api"))
    // Libraries the server downloads when the plugin loads (see loader.json); nothing declared here is shaded.
    api(libs.xali.util.paper)
    api(libs.xali.util.database)
    api(libs.bundles.exposed)

    // Folia's API is Paper's plus the regionised scheduler, so it covers both platforms.
    compileOnly(libs.folia.api)
    compileOnly(libs.xali.menu.api)
    compileOnly(libs.xali.redeem.api)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.vaultunlocked)
    compileOnly(libs.itemsadder)
    compileOnly(libs.nexo)
    compileOnly(libs.headdatabase)
    // Hologram hosts and packet libraries, picked at run time (hologram.provider); a class of one is touched only after its plugin is found.
    compileOnly(libs.decentholograms)
    compileOnly(libs.cmi.api)
    compileOnly(libs.holographicdisplays.api)
    compileOnly(libs.packetevents)
    compileOnly(libs.protocollib)

    testImplementation(libs.xali.util.paper)
    testImplementation(libs.folia.api)
    testImplementation(libs.xali.menu.api)
    testImplementation(libs.xali.redeem.api)
    testImplementation(libs.xali.util.database)
    testImplementation(libs.bundles.exposed)
    testImplementation(libs.packetevents)
}

tasks.test {
    useJUnitPlatform()
}

tasks {
    jar { enabled = false }
    shadowJar {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        minimize {
            exclude(project(sibling("api").path))
        }
    }
    build {
        dependsOn(shadowJar)
    }
}
