plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val ffmpegVersion = providers.gradleProperty("ffmpegVersion").getOrElse("1.0.0-alpha01")
val consumerSources = file("../consumer/src")
kotlin {
    ohosArm64()
    sourceSets {
        commonMain {
            kotlin.srcDir(consumerSources.resolve("commonMain/kotlin"))
            dependencies { implementation("com.zxhhyj:ffmpeg-ohos:$ffmpegVersion") }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        getByName("ohosArm64Test").kotlin.srcDir(consumerSources.resolve("nativeTest/kotlin"))
    }
}
