plugins {
    id("com.android.library")
    `maven-publish`
}

group = rootProject.group
version = rootProject.version

android {
    namespace = "com.zxhhyj.ffmpeg.nativebridge"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()
    buildToolsVersion = libs.versions.androidBuildTools.get()
    ndkVersion = libs.versions.androidNdk.get()
    defaultConfig {
        minSdk = libs.versions.androidMinSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) }
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(layout.buildDirectory.dir("generated/ffmpeg-jni").get().asFile.absolutePath)
    }
}

val verifyNativeLibraries = tasks.register("verifyNativeLibraries") {
    val directory = layout.buildDirectory.dir("generated/ffmpeg-jni")
    inputs.dir(directory)
    doLast {
        for (abi in listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) {
            check(directory.get().file("$abi/libffmpeg_bridge_jni.so").asFile.length() > 0) { "Missing FFmpeg Android JNI library for $abi" }
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyNativeLibraries) }

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "ffmpeg-jni-android"
            afterEvaluate { from(components["release"]) }
        }
    }
}
