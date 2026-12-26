import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "com.jmcomic.kmp.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jmcomic.kmp.android"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "1.2.1"
    }

    val localProps = Properties().apply {
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.isFile) {
            localPropsFile.inputStream().use { load(it) }
        }
    }

    fun signingProp(propKey: String, envKey: String): String? =
        localProps.getProperty(propKey)?.takeIf { it.isNotBlank() }
            ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

    val releaseStorePath = signingProp("jm.signing.storeFile", "JM_SIGNING_STORE_FILE")
    val releaseStorePassword = signingProp("jm.signing.storePassword", "JM_SIGNING_STORE_PASSWORD")
    val releaseKeyAlias = signingProp("jm.signing.keyAlias", "JM_SIGNING_KEY_ALIAS")
    val releaseKeyPassword = signingProp("jm.signing.keyPassword", "JM_SIGNING_KEY_PASSWORD")
    val releaseStoreFile = releaseStorePath?.let { path ->
        file(path).takeIf { it.isFile } ?: rootProject.file(path).takeIf { it.isFile }
    }
    val hasReleaseSigning = releaseStoreFile != null &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}
