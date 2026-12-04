import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    kotlin("kapt")
    alias(libs.plugins.hilt)
    alias(libs.plugins.play.publisher)
}

kapt {
    correctErrorTypes = true
}

/**
 * Release signing config.
 *
 * Resolution order:
 *   1. CI: environment variables VYLEX_KEYSTORE_PATH / _PASSWORD / _KEY_ALIAS / _KEY_PASSWORD
 *   2. Local: `keystore.properties` at the repo root (gitignored)
 *   3. Nothing configured → release builds fall back to the debug signing key
 *      with a visible warning. Lets CI + local dev still produce a release
 *      AAB/APK for smoke tests; production uploads require a real key.
 */
val releaseSigning: (
    com.android.build.api.dsl.SigningConfig
) -> Boolean = fn@{ config ->
    val envPath = System.getenv("VYLEX_KEYSTORE_PATH")
    if (!envPath.isNullOrBlank()) {
        config.storeFile = file(envPath)
        config.storePassword = System.getenv("VYLEX_KEYSTORE_PASSWORD")
        config.keyAlias = System.getenv("VYLEX_KEYSTORE_KEY_ALIAS")
        config.keyPassword = System.getenv("VYLEX_KEYSTORE_KEY_PASSWORD")
        return@fn true
    }
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) {
        val props = Properties().apply { propsFile.inputStream().use(::load) }
        config.storeFile = file(props.getProperty("storeFile"))
        config.storePassword = props.getProperty("storePassword")
        config.keyAlias = props.getProperty("keyAlias")
        config.keyPassword = props.getProperty("keyPassword")
        return@fn true
    }
    false
}

android {
    namespace = "com.vylexai.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vylexai.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "0.1.12"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        // GlitchTip DSN — a client-side ingest key (ships in the APK anyway), so
        // the self-hosted default is committed. Override with VYLEX_SENTRY_DSN.
        buildConfigField(
            "String",
            "SENTRY_DSN",
            "\"${System.getenv("VYLEX_SENTRY_DSN") ?: "https://1d72273318e14768adf53135a0382367@glitchtip.vylexai.com/1"}\""
        )
    }

    signingConfigs {
        create("release") {
            val configured = releaseSigning(this)
            if (!configured) {
                logger.warn(
                    "VylexAI: release signing not configured — using debug key. " +
                        "Set VYLEX_KEYSTORE_* env vars or add keystore.properties (see KEYSTORE.md)."
                )
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isDebuggable = true
            // 10.0.2.2 = the host machine from the Android emulator's POV.
            buildConfigField("String", "COORDINATOR_BASE_URL", "\"http://10.0.2.2:8000/\"")
            // Play Integrity cloud project number (Google Cloud). 0 = unconfigured →
            // PlayIntegrityTokenProvider short-circuits to null. Override via CI.
            buildConfigField(
                "long",
                "PLAY_INTEGRITY_CLOUD_PROJECT",
                (System.getenv("VYLEX_PLAY_INTEGRITY_PROJECT") ?: "0") + "L"
            )
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Bundle native debug symbols so Play symbolicates native crash traces.
            ndk { debugSymbolLevel = "FULL" }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Replaced once Stage 2.9 deploys the coordinator behind a TLS domain.
            buildConfigField("String", "COORDINATOR_BASE_URL", "\"https://api.vylexai.com/\"")
            buildConfigField(
                "long",
                "PLAY_INTEGRITY_CLOUD_PROJECT",
                (System.getenv("VYLEX_PLAY_INTEGRITY_PROJECT") ?: "0") + "L"
            )
            // Attach the release signing if it's configured; fall back to debug otherwise
            // so `./gradlew bundleRelease` always succeeds in CI without secrets.
            signingConfig = signingConfigs.findByName("release")
                ?.takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
        }
    }

    bundle {
        language { enableSplit = true }
        density { enableSplit = true }
        abi { enableSplit = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=kotlin.RequiresOptIn",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

/**
 * Google Play publishing (gradle-play-publisher).
 *
 * Lets us push a signed AAB to a Play track from the CLI / CI instead of the
 * web console:  `./gradlew :app:publishReleaseBundle`  (default track: internal).
 *
 * Credentials (a Google Cloud service-account JSON, granted access in Play
 * Console → Setup → API access) are resolved, never committed:
 *   1. CI:    env var  PLAY_SERVICE_ACCOUNT_JSON  → absolute path to the key
 *   2. Local: `play-service-account.json` at the repo root (gitignored)
 * The file is only read when a publish task actually runs, so normal
 * builds (assembleDebug, bundleRelease) work with no credentials present.
 */
play {
    val credsPath = System.getenv("PLAY_SERVICE_ACCOUNT_JSON")
        ?.takeIf { it.isNotBlank() }
        ?.let { file(it) }
        ?: rootProject.file("play-service-account.json")
    serviceAccountCredentials.set(credsPath)
    defaultToAppBundles.set(true)
    // Ship to the internal-testing track by default; override per-invocation with
    //   ./gradlew :app:publishReleaseBundle --track beta
    track.set("internal")
    // COMPLETED = live to the track's testers immediately (right for internal).
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.COMPLETED)
}

dependencies {
    // AndroidX core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)
    implementation(libs.play.integrity)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Navigation
    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.navigation.compose)

    // Hilt (kapt — more stable than KSP with Hilt on Kotlin 2.1 right now)
    implementation(libs.hilt.android)
    kapt(libs.hilt.compiler)
    implementation(libs.hilt.work)
    kapt("androidx.hilt:hilt-compiler:1.2.0")

    // WorkManager
    implementation(libs.androidx.work.runtime.ktx)

    // Network
    implementation(libs.retrofit)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit.kotlinx.serialization)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // ML runtimes (present but not invoked in Stage 1; keeps architecture primed)
    implementation(libs.onnxruntime.android)
    implementation(libs.tensorflow.lite)
    implementation(libs.tensorflow.lite.support)

    // Observability — crash + ANR reporting (self-hosted GlitchTip / Sentry-compatible)
    implementation(libs.sentry.android)

    // Test
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.mockk.android)

    // Test — network
    testImplementation(libs.okhttp.mockwebserver)
}
