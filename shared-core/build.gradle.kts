import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
    }
}

dependencies {
    api(libs.okhttp)
    api(libs.okhttp.urlconnection)
    api(libs.gson)
    api(libs.kotlinx.coroutines.core)
    api(libs.jsoup)
    api(libs.jmcomic.api)
    api(libs.jmcomic.core) {
        exclude(group = "io.github.darkxanter", module = "webp-imageio")
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
