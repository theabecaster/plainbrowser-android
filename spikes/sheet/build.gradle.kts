plugins {
    alias(libs.plugins.kotlin.jvm) apply false      // also sets the version of Android's built-in Kotlin
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val modules = listOf("core/browser-core", "core/signposts", "ui/design-system", "ui/design-system-compose")

android {
    // The design system's own name, because its sources are compiled here and look for their `R` there.
    namespace = "com.plainbrowser.ui.designsystem"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.plainbrowser.spike.sheet"
        minSdk = 35
        targetSdk = 37
        versionCode = 1
        versionName = "SP-11"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main") {
        modules.forEach { kotlin.directories.add("../../$it/src/main/kotlin") }
        res.directories.add("../../ui/design-system/src/main/res")
    }
    buildTypes {
        // What times are taken from: shrunk, not debuggable, signed with the machine's debug key.
        create("measure") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

kotlin { compilerOptions { optIn.add("androidx.compose.material3.ExperimentalMaterial3Api") } }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity)
    implementation(libs.coroutines.core)
}
