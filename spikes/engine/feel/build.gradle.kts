plugins { alias(libs.plugins.android.application) }

// SP-21 and SP-9 (docs/plan/03): whose a touch is beside the system's gestures, and what the motor does. No library, no engine.
android {
    namespace = "com.plainbrowser.spike.feel"
    defaultConfig { applicationId = "com.plainbrowser.spike.feel"; targetSdk = 37 }
}
