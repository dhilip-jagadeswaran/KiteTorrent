import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional release keystore loaded from android/keystore.properties (gitignored) or env vars.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun releaseProp(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(propName)?.takeIf { it.isNotBlank() }

val releaseStorePath = releaseProp("RELEASE_STORE_FILE", "storeFile")
val releaseStorePassword = releaseProp("RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = releaseProp("RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = releaseProp("RELEASE_KEY_PASSWORD", "keyPassword")
val hasReleaseKeystore = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() } && file(releaseStorePath!!).isFile

android {
    namespace = "dev.thelinuxdev.kitetorrent"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.thelinuxdev.kitetorrent"
        minSdk = 29
        targetSdk = 35
        versionCode = 10
        versionName = "0.1.9"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = when {
                hasReleaseKeystore -> signingConfigs.getByName("release")
                project.findProperty("allowDebugReleaseSigning") == "true" -> {
                    logger.warn("KiteTorrent: signing release with debug key (allowDebugReleaseSigning=true).")
                    signingConfigs.getByName("debug")
                }
                else -> null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Required by UniFFI-generated Kotlin bindings to load libkitetorrent_core.so
    implementation("net.java.dev.jna:jna:5.15.0@aar")

    // Android platform trust-store support for rustls-platform-verifier inside librqbit
    implementation("org.rustls:rustls-platform-verifier:0.2.0")

    testImplementation("junit:junit:4.13.2")
}
