import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
}
compose.desktop {
    application {
        mainClass = "com.medos.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "MedOS"
            packageVersion = "1.0.0"
            macOS { iconFile.set(project.file("src/main/resources/icon.icns")) }
            windows {
                iconFile.set(project.file("src/main/resources/icon.ico"))
                menu = true
                shortcut = true
                menuGroup = "MedOS"
                upgradeUuid = "E7C7F1C1-DC1A-4B67-8A9A-3CCE57087072"
            }
            linux { iconFile.set(project.file("src/main/resources/icon.png")) }
        }
    }
}
