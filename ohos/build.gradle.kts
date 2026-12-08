plugins {
    `maven-publish`
    alias(libs.plugins.kotlin.multiplatform)
}

group = "com.zxhhyj"
version = providers.gradleProperty("ffmpegVersion").getOrElse("1.0.0-alpha01")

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
