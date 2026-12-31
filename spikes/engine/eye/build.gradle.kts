plugins { alias(libs.plugins.android.application) }

// Not installed: the driver puts the file on the phone, and the shell runs its one class (driver/run.py, Eye).
android {
    namespace = "com.plainbrowser.spike.eye"
    defaultConfig { applicationId = "com.plainbrowser.spike.eye"; targetSdk = 37 }
}
