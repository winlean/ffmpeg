import java.util.zip.ZipFile
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.multiplatform) apply false
}

val ffmpegVersion = providers.gradleProperty("ffmpegVersion").getOrElse("1.0.0-alpha01")

android {
    namespace = "com.zxhhyj.ffmpeg.verification"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()
    buildToolsVersion = libs.versions.android.build.tools.get()
    defaultConfig {
        applicationId = "com.zxhhyj.ffmpeg.verification"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.compile.sdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").kotlin.directories.add("../consumer/src/commonMain/kotlin")
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation("com.zxhhyj:ffmpeg:$ffmpegVersion")
}

tasks.register("verifyNativePackaging") {
    group = "verification"
    description = "Verifies Maven dependencies, ABI and JNI binding entries in debug and minified release APKs."
    dependsOn("assembleDebug", "assembleRelease")
    val apkDirectory = layout.buildDirectory.dir("outputs/apk")
    val releaseMapping = layout.buildDirectory.file("outputs/mapping/release/mapping.txt")
    inputs.dir(apkDirectory)
    inputs.file(releaseMapping)
    doLast {
        val abis = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        val expectedLibraries = abis.map { "lib/$it/libffmpeg_bridge_jni.so" }.toSet()
        val expectedDependencies = setOf("ffmpeg", "ffmpeg-android", "ffmpeg-jni-android")
            .map { "com.zxhhyj:$it:$ffmpegVersion" }.toSet()
        for (variant in listOf("debug", "release")) {
            val graph = configurations.getByName("${variant}RuntimeClasspath").incoming.resolutionResult
            val modules = graph.allComponents.filter { (it.id as? ModuleComponentIdentifier)?.group == "com.zxhhyj" }
            val actualDependencies = modules.map { component ->
                val id = component.id as ModuleComponentIdentifier
                "${id.group}:${id.module}:${id.version}"
            }.toSet()
            check(actualDependencies == expectedDependencies) {
                "$variant: expected $expectedDependencies, found $actualDependencies"
            }
            check(modules.single { (it.id as ModuleComponentIdentifier).module == "ffmpeg-android" }
                .variants.any { it.displayName == "androidRuntimeElements-published" }) {
                "$variant: FFmpeg did not resolve its published Android runtime variant"
            }
            val apk = apkDirectory.get().dir(variant).asFile.listFiles { file -> file.extension == "apk" }!!.single()
            ZipFile(apk).use { archive ->
                val actualLibraries = archive.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("lib/") && it.endsWith(".so") }
                    .toSet()
                check(actualLibraries == expectedLibraries) {
                    "$apk: expected only $expectedLibraries (without libc++_shared.so), found $actualLibraries"
                }
                check(archive.entries().asSequence()
                    .filter { it.name.matches(Regex("classes[0-9]*\\.dex")) }
                    .any { archive.getInputStream(it).use { input -> input.readBytes().toString(Charsets.ISO_8859_1) }
                        .contains("Lcom/zxhhyj/ffmpeg/NativeFfmpegBindings;") }) {
                    "$apk: JNI Kotlin binding missing or obfuscated"
                }
            }
            logger.lifecycle("Verified $apk: $actualDependencies, all four ABIs and JNI binding")
        }
        val binding = "com.zxhhyj.ffmpeg.NativeFfmpegBindings"
        check(releaseMapping.get().asFile.useLines { lines -> lines.any { it == "$binding -> $binding:" } }) {
            "R8 mapping did not preserve the JNI binding class name"
        }
    }
}
