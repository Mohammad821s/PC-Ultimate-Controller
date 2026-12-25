// The game streaming core: Moonlight for Android 12.2 (GPLv3), trimmed to what a player needs.
// See README.md in this folder for what was changed.
plugins { id("com.android.library") }

android {
    namespace = "com.limelight"
    compileSdk = 36
    ndkVersion = System.getenv("PCU_NDK") ?: "27.3.13750724"

    defaultConfig {
        minSdk = 29
        ndk { abiFilters += (System.getenv("PCU_ABI") ?: "arm64-v8a,armeabi-v7a").split(",") }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        encoding = "UTF-8"
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
    lint { abortOnError = false }
}

dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("org.jcodec:jcodec:0.2.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
