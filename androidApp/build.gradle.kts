plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// CI passes -Pmedos.build=<GitHub run number>; local builds default to 1.
val buildNumber = (project.findProperty("medos.build") as String?)?.toIntOrNull() ?: 1
// CI generates a throwaway keystore and passes these so the release APK can be signed.
// No signing key is committed to the repository.
val releaseKeystore = project.findProperty("medos.keystore") as String?

android {
    namespace = "com.medos.mobile"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.medos.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        // Ship English resources only; Compose/AndroidX pull in many locales we never use.
        resourceConfigurations += listOf("en")
        // The bundled SQLite native library is ~1.8 MB per ABI. Only the two ARM ABIs are
        // shipped: the x86/x86_64 copies exist for emulators and would otherwise add ~1.2 MB
        // of dead weight to every install.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = project.findProperty("medos.storePassword") as String?
                keyAlias = project.findProperty("medos.keyAlias") as String?
                keyPassword = project.findProperty("medos.keyPassword") as String?
            }
        }
    }
    buildTypes {
        release {
            // The CI publishes this build type. R8 strips the unused icons from
            // material-icons-extended, which is where most of the APK size lives.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        // Build metadata that no runtime reads; dropping it keeps the APK lean without touching code.
        resources.excludes += setOf(
            "META-INF/*.kotlin_module",
            "META-INF/*.version",
            "META-INF/{AL2.0,LGPL2.1}",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
        )
    }
}
dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
}
