import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvmToolchain(21)

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    androidLibrary {
        namespace = "com.jmcomic.kmp.shared"
        compileSdk = 37
        minSdk = 29

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                api(project(":core"))
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.ui)
                implementation(libs.compose.ui.tooling.preview)
                implementation(libs.compose.material3)
                implementation(libs.androidx.lifecycle.runtime.compose)
            }
        }

        val desktopMain by getting {
            dependencies {
                implementation(libs.compose.desktop.windows.x64)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }

        val androidMain by getting {
            dependencies {
                implementation(libs.androidx.core.ktx)
                implementation(libs.androidx.activity.compose)
                implementation(libs.kotlinx.coroutines.android)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.jmcomic.kmp.desktop.MainKt"

        jvmArgs(
            "-Dfile.encoding=UTF-8",
            "-Dsun.stdout.encoding=UTF-8",
            "-Dsun.stderr.encoding=UTF-8",
        )

        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "JMComic"
            packageVersion = "1.2.1"
            description = "JMComic KMP Downloader & Reader"
            vendor = "JMComicKmp"

            modules(
                "java.sql",
                "java.naming",
                "jdk.crypto.ec",
                "jdk.unsupported",
                "java.desktop",
                "java.logging",
                "java.xml",
            )

            windows {
                menuGroup = "JMComic"
            }
        }
    }
}
