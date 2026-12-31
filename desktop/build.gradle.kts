import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

val versionPropsProvider = providers
    .fileContents(rootProject.layout.projectDirectory.file("version.properties"))
    .asText
    .map { text ->
        Properties().apply { load(text.byteInputStream()) }
    }

val versionNameProp = versionPropsProvider
    .map { props ->
        val desktopVer = props.getProperty("DESKTOP_VERSION_NAME")?.trim().orEmpty()
        desktopVer.ifBlank { props.getProperty("VERSION_NAME", "1.0.0").trim() }
    }
    .orElse("1.0.0")

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
    }
}

dependencies {
    implementation(project(":shared-core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        mainClass = "com.par9uet.jm.desktop.MainKt"

        val isMacOs = System.getProperty("os.name").lowercase().contains("mac")
        jvmArgs(
            *(listOf(
                "-Xmx2g",
                "-Dfile.encoding=UTF-8",
                "-Dsun.awt.noerasebackground=true",
                "-Djava.net.preferIPv4Stack=true",
                "-Djava.net.useSystemProxies=true",
                "-Dapple.awt.application.appearance=NSAppearanceNameDarkAqua",
            ) + if (isMacOs) listOf("--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED") else emptyList()).toTypedArray()
        )

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Hitonsee"
            packageVersion = versionNameProp.get()
            description = "Hitonsee Desktop Manga Reader"
            vendor = "Hitonsee"
            licenseFile.set(rootProject.file("LICENSE"))

            modules(
                "java.desktop",
                "java.logging",
                "java.naming",
                "java.net.http",
                "java.prefs",
                "java.sql",
                "jdk.crypto.ec",
                "jdk.unsupported",
            )

            macOS {
                bundleID = "app.hitonsee.desktop"
                iconFile.set(project.file("src/main/resources/icon.icns"))
            }

            windows {
                menuGroup = "Hitonsee"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7e41d9a6-3f1c-4b88-a731-62c0e5f21d90"
                iconFile.set(project.file("src/main/resources/icon.ico"))
            }
        }
    }
}
