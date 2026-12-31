import com.zxhhyj.level.rules.coroutines.NoGlobalScopeRule
import com.zxhhyj.level.rules.coroutines.NoSwallowCancellationRule
import com.zxhhyj.level.rules.coroutines.NonCancellableCleanupRule
import com.zxhhyj.level.rules.safety.NoCatchThrowableRule
import com.zxhhyj.level.rules.safety.NoDivByZeroRule
import com.zxhhyj.level.rules.safety.RequireAndCheckRule
import com.zxhhyj.level.gradle.LevelExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPom
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

fun MavenPom.configurePublishedPom(artifactId: Provider<String>) {
    name.set(artifactId)
    description.set(
        "Kotlin Multiplatform binding for FFmpeg: probe containers and decode audio " +
            "to float PCM across JVM, Android, wasmJs and native targets.",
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
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.level)
}

dependencies {
    add("levelImplementation", libs.level.rule.noSwallowCancellation)
    add("levelImplementation", libs.level.rule.noGlobalScope)
    add("levelImplementation", libs.level.rule.nonCancellableCleanup)
    add("levelImplementation", libs.level.rule.noCatchThrowable)
    add("levelImplementation", libs.level.rule.noDivByZero)
    add("levelImplementation", libs.level.rule.requireAndCheck)
}

extensions.configure<LevelExtension>("level") {
    rules {
        enable(NoSwallowCancellationRule.noSwallowCancellation)
        enable(NoGlobalScopeRule.noGlobalScope)
        enable(NonCancellableCleanupRule.nonCancellableCleanup)
        enable(NoCatchThrowableRule.noCatchThrowable)
        enable(NoDivByZeroRule.noDivByZero)
        enable(RequireAndCheckRule.requireAndCheck)
    }
}

group = "com.zxhhyj"
version = providers.gradleProperty("ffmpegVersion").orNull
    ?: providers.gradleProperty("releaseVersion").orNull
    ?: providers.environmentVariable("GITHUB_REF_NAME").orNull
        ?.takeIf { providers.environmentVariable("GITHUB_REF_TYPE").orNull == "tag" && it.startsWith("v") }
        ?.removePrefix("v")
    ?: providers.environmentVariable("CNB_BRANCH").orNull
        ?.takeIf { providers.environmentVariable("CNB_IS_TAG").orNull == "true" && it.startsWith("v") }
        ?.removePrefix("v")
    ?: "0.0.0"

val jvmNativeResources = layout.buildDirectory.dir("generated/jvmNativeResources")
val jvmNativeFiles = mapOf(
    "linux-x86_64/libffmpeg_bridge_jni.so" to layout.buildDirectory.file("native/jvm/linuxX64/libffmpeg_bridge_jni.so"),
    "windows-x86_64/ffmpeg_bridge_jni.dll" to layout.buildDirectory.file("native/jvm/mingwX64/ffmpeg_bridge_jni.dll"),
)
val prepareJvmNativeResources = tasks.register<Sync>("prepareJvmNativeResources") {
    into(jvmNativeResources)
    jvmNativeFiles.forEach { (resource, binary) ->
        from(binary) { into("natives/${resource.substringBeforeLast('/')}") }
    }
}
val verifyJvmNativeResources = tasks.register("verifyJvmNativeResources") {
    dependsOn(prepareJvmNativeResources)
    inputs.dir(jvmNativeResources)
    doLast {
        jvmNativeFiles.keys.forEach { resource ->
            check(jvmNativeResources.get().file("natives/$resource").asFile.length() > 0) {
                "Missing packaged JVM native library: $resource"
            }
        }
    }
}

val withAndroid = providers.gradleProperty("ffmpegAndroid").map(String::toBooleanStrict).getOrElse(true)
val withNative = providers.gradleProperty("ffmpegNative").map(String::toBooleanStrict).getOrElse(true)
val nativeTarget = providers.gradleProperty("ffmpegNativeTarget").getOrElse("all")
require(nativeTarget in setOf("all", "linuxX64", "mingwX64")) { "Unsupported FFmpeg native target: $nativeTarget" }

if (withAndroid) {
    apply(plugin = "com.android.kotlin.multiplatform.library")
}

@OptIn(ExperimentalWasmDsl::class)
kotlin {
    explicitApi()

    if (withAndroid) {
        extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
            namespace = "com.zxhhyj.ffmpeg"
            compileSdk = libs.versions.android.compile.sdk.get().toInt()
            minSdk = libs.versions.android.min.sdk.get().toInt()
            compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
            withHostTest {}
        }
    }

    jvm()

    wasmJs { browser() }

    val nativeTargets = if (withNative) {
        listOfNotNull(
            if (nativeTarget == "all" || nativeTarget == "linuxX64") linuxX64() else null,
            if (nativeTarget == "all" || nativeTarget == "mingwX64") mingwX64() else null,
        )
    } else emptyList()

    nativeTargets.forEach { target ->
        target.compilations.getByName("main").cinterops.create("ffmpegbridge") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/ffmpeg_bridge.def"))
            includeDirs(project.file("src/nativeInterop/c"))
            extraOpts("-libraryPath", layout.buildDirectory.dir("native/${target.name}/lib").get().asFile.absolutePath)
        }
    }

    applyDefaultHierarchyTemplate()
    sourceSets {
        commonTest.dependencies { implementation(libs.kotlin.test) }
        val audioTest = create("audioTest") { dependsOn(commonTest.get()) }
        jvmTest { dependsOn(audioTest) }
        if (withNative) getByName("nativeTest").dependsOn(audioTest)
        val jvmAndroidMain = create("jvmAndroidMain") { dependsOn(commonMain.get()) }
        jvmMain {
            dependsOn(jvmAndroidMain)
            resources.srcDir(prepareJvmNativeResources)
        }
        if (withAndroid) {
            getByName("androidMain") {
                dependsOn(jvmAndroidMain)
                dependencies { implementation(projects.jniAndroid) }
            }
        }
    }
}

mapOf("LinuxX64" to "linuxX64", "MingwX64" to "mingwX64").forEach { (taskSuffix, target) ->
    tasks.matching { it.name == "cinteropFfmpegbridge$taskSuffix" }.configureEach {
        inputs.files(layout.buildDirectory.dir("native/$target/lib").map {
            listOf("libffmpeg_bridge_core.a", "libavformat.a", "libavcodec.a", "libswresample.a", "libavutil.a").map(it::file)
        })
    }
}

tasks.matching { it.name.startsWith("publishJvmPublicationTo") }.configureEach {
    dependsOn(verifyJvmNativeResources)
}

tasks.withType<Test>().configureEach {
    providers.gradleProperty("ffmpegNativeDir").orNull?.let {
        systemProperty("ffmpegNativeDir", it)
        inputs.files(fileTree(it) {
            include("libffmpeg_bridge_jni.so", "ffmpeg_bridge_jni.dll", "libffmpeg_bridge_jni.dylib")
        })
    }
}

allprojects {
    tasks.withType<org.gradle.jvm.tasks.Jar>().configureEach {
        if (name.endsWith("SourcesJar", ignoreCase = true) || name == "sourceReleaseJar") {
            from(rootProject.file("src/commonMain/resources/META-INF")) { into("META-INF") }
            if (name == "jvmSourcesJar") {
                from(rootProject.file("src/jvmMain/resources/META-INF")) { into("META-INF") }
            }
        }
    }
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom { configurePublishedPom(provider { artifactId }) }
            }
            repositories {
                maven {
                    name = "staging"
                    url = uri(providers.gradleProperty("stagingRepoUrl").getOrElse(
                        rootProject.layout.buildDirectory.dir("maven-staging").get().asFile.toURI().toString(),
                    ))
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
    }
}