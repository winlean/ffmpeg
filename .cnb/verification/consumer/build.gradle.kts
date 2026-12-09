import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val ffmpegVersion = providers.gradleProperty("ffmpegVersion").getOrElse("1.0.0-alpha01")

@OptIn(ExperimentalWasmDsl::class)
kotlin {
    jvm()
    linuxX64()
    mingwX64()
    wasmJs { browser() }
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies {
            implementation("com.zxhhyj:ffmpeg:$ffmpegVersion")
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
