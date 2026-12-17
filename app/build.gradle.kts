import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystorePropsFile = listOf(
    file("keystore.properties"),
    file("keystore/keystore.properties"),
    rootProject.file("keystore.properties")
).firstOrNull { it.exists() }

val keystoreProps = Properties().apply {
    if (keystorePropsFile != null) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.tzerone.tzphotoedit"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tzerone.tzphotoedit"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    base {
        archivesName.set("TZ Photo Edit")
    }

    signingConfigs {
        create("release") {
            val storePath = keystoreProps.getProperty("storeFile")?.trim()
            val resolvedStoreFile = if (!storePath.isNullOrBlank()) {
                listOf(
                    file(storePath),
                    rootProject.file(storePath),
                    file("keystore/$storePath")
                ).firstOrNull { it.exists() }
            } else {
                null
            }
            if (resolvedStoreFile != null) {
                storeFile = resolvedStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        val releaseSigning = signingConfigs.findByName("release")?.takeIf { it.storeFile?.exists() == true }
        getByName("debug") {
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
        }
        release {
            isMinifyEnabled = false
            isDebuggable = false
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "pth"
    }

    buildFeatures {
        viewBinding = true
    }

    lint {
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.google.android.filament:filamat-android:1.75.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
