import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.publish.PublishingExtension

if (providers.gradleProperty("ffmpegAndroid").map(String::toBooleanStrict).getOrElse(true)) {
    apply(plugin = "com.android.library")
    apply(plugin = "maven-publish")

    group = rootProject.group
    version = rootProject.version

    extensions.configure<LibraryExtension> {
        namespace = "com.zxhhyj.ffmpeg.nativebridge"
        compileSdk = libs.versions.android.compile.sdk.get().toInt()
        buildToolsVersion = libs.versions.android.build.tools.get()
        ndkVersion = libs.versions.android.ndk.get()
        defaultConfig {
            minSdk = libs.versions.android.min.sdk.get().toInt()
            consumerProguardFiles("consumer-rules.pro")
            ndk { abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) }
        }
        publishing { singleVariant("release") { withSourcesJar() } }
    }

    extensions.configure<LibraryAndroidComponentsExtension> {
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

    extensions.configure<PublishingExtension> {
        publications {
            register<MavenPublication>("release") {
                artifactId = "ffmpeg-jni-android"
                afterEvaluate { from(components["release"]) }
            }
        }
    }
}
