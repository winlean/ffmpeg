import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPom

fun MavenPom.configurePublishedPom(artifactId: Provider<String>) {
    name.set(artifactId)
    description.set(
        "Kotlin Multiplatform binding for FFmpeg on HarmonyOS (ohosArm64), sharing the common FFmpeg source set."
    )
    url.set("https://github.com/winlean/ffmpeg")
    inceptionYear.set("2026")
    licenses {
        license {
            name.set("MIT License")
            url.set("https://opensource.org/licenses/MIT")
        }
    }
    developers {
        developer {
            id.set("zxhhyj")
            name.set("zxhhyj")
        }
    }
    scm {
        url.set("https://github.com/winlean/ffmpeg")
        connection.set("scm:git:https://github.com/winlean/ffmpeg.git")
        developerConnection.set("scm:git:ssh://git@github.com/winlean/ffmpeg.git")
    }
}
plugins {
    `maven-publish`
    alias(libs.plugins.kotlin.multiplatform)
}

group = "com.zxhhyj"
version = providers.gradleProperty("ffmpegVersion").orNull
    ?: providers.gradleProperty("releaseVersion").orNull
    ?: providers.environmentVariable("GITHUB_REF_NAME").orNull
        ?.takeIf { providers.environmentVariable("GITHUB_REF_TYPE").orNull == "tag" && it.startsWith("v") }
        ?.removePrefix("v")
    ?: "0.0.0"

val shared = project.file("..")
val bridgeHeaders = shared.resolve("src/nativeInterop/c")
val nativeOutput = layout.buildDirectory.dir("native/ohosArm64/lib")
val nativeLibraries = nativeOutput.map { dir ->
    listOf("libffmpeg_bridge_core.a", "libavformat.a", "libavcodec.a", "libswresample.a", "libavutil.a").map(dir::file)
}

kotlin {
    explicitApi()

    ohosArm64 {
        compilations.getByName("main").cinterops.create("ffmpegbridge") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/ffmpeg_bridge.def"))
            includeDirs(bridgeHeaders)
            extraOpts("-libraryPath", nativeOutput.get().asFile.absolutePath)
        }
    }
    sourceSets {
        commonMain {
            kotlin.srcDir(shared.resolve("src/commonMain/kotlin"))
            resources.srcDir(shared.resolve("src/commonMain/resources"))
        }
        commonTest {
            kotlin.srcDir(shared.resolve("src/commonTest/kotlin"))
            dependencies { implementation(libs.kotlin.test) }
        }
        getByName("ohosArm64Main").kotlin.srcDir(shared.resolve("src/nativeMain/kotlin"))
        getByName("ohosArm64Test").kotlin.srcDir(shared.resolve("src/audioTest/kotlin"))
    }
}

tasks.matching { it.name == "cinteropFfmpegbridgeOhosArm64" }.configureEach {
    inputs.files(nativeLibraries)
}

tasks.withType<org.gradle.jvm.tasks.Jar>().configureEach {
    if (name.endsWith("SourcesJar", ignoreCase = true)) {
        from(shared.resolve("src/commonMain/resources/META-INF")) { into("META-INF") }
    }
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom { configurePublishedPom(provider { artifactId }) }
    }
    repositories {
        maven {
            name = "staging"
            url = uri(providers.gradleProperty("stagingRepoUrl").getOrElse(shared.resolve("build/maven-staging").toURI().toString()))
        }
        maven {
            name = "cnb"
            url = uri(providers.gradleProperty("publishRepoUrl").getOrElse("https://maven.cnb.cool/zxhhyj.com/maven/-/packages/"))
            credentials {
                username = "cnb"
                password = providers.environmentVariable("CNB_TOKEN").orNull
            }
        }
    }
}
