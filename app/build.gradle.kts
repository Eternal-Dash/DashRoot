import java.security.KeyStore
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val updateDebugKeystore = rootProject.file(".build-isolation/android/debug.keystore")
val updateDebugCertificate = "a442bbc1f231b5cf538deaca9a99ace9d5dfa3ec8d4d7e2567658b35dc81be31"

android {
    namespace = "com.dashroot.ui"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.eternal.root"
        minSdk = 26
        targetSdk = 35
        versionCode = 106
        versionName = "1.2.0"
        ndk { abiFilters += "arm64-v8a" }
        resourceConfigurations += listOf("zh-rCN", "zh", "en")
    }
    // 版本号只有一个来源：defaultConfig.versionName；界面通过 BuildConfig.VERSION_NAME 读取，不在代码里另写死。
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        getByName("debug") { storeFile = updateDebugKeystore }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    // libextract.so / libghostlock.so 实际是可执行体（不是 JNI），必须真实解包到 nativeLibraryDir 才能 exec。
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

// AGP can regenerate a missing debug keystore. Validate before it runs to keep upgrades compatible.
val verifyUpdateSigning by tasks.registering {
    group = "verification"
    description = "Checks that DashRoot debug APKs will use the existing update certificate."
    doLast {
        check(updateDebugKeystore.isFile) {
            "DashRoot signing key is missing at $updateDebugKeystore. Restore the original keystore before building an update."
        }
        val keystore = KeyStore.getInstance(updateDebugKeystore, "android".toCharArray())
        val alias = "androiddebugkey"
        val certificate = keystore.getCertificate(alias)
        check(keystore.isKeyEntry(alias) && certificate != null) { "DashRoot signing key is missing from $updateDebugKeystore." }
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
        check(fingerprint == updateDebugCertificate) {
            "DashRoot signing certificate mismatch. Expected $updateDebugCertificate, found $fingerprint."
        }
        logger.lifecycle("DashRoot update signing certificate verified: $fingerprint")
    }
}
tasks.configureEach {
    if (name == "validateSigningDebug" || name == "validateSigningRelease") dependsOn(verifyUpdateSigning)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}


