plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.example.personalaigateway"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.personalaigateway"
        minSdk = 29
        targetSdk = 35
        versionCode = 8
        versionName = "1.0.0-poc"
        buildConfigField("String", "DEVICE_ID", "\"android-primary\"")
        // "*" observes all non-system, non-ongoing app notifications. For safer dogfooding,
        // replace this with a comma-separated package allowlist.
        buildConfigField("String", "TRACKED_PACKAGES", "\"com.whatsapp,com.whatsapp.w4b,org.telegram.messenger,com.Slack,com.google.android.gm,com.google.android.apps.messaging,com.samsung.android.messaging\"")
        buildConfigField("long", "ACTION_POLL_WINDOW_MS", "240000L")
        buildConfigField("long", "ACTION_POLL_INTERVAL_MS", "5000L")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
