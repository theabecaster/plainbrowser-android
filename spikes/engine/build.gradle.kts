import com.android.build.api.dsl.CommonExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false      // also sets the version of Android's built-in Kotlin
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

// The same levels as the app's (build-logic, PlainSdk).
subprojects {
    pluginManager.withPlugin("com.android.base") {
        extensions.configure<CommonExtension>("android") {
            compileSdk { version = release(37) { minorApiLevel = 2 } }
            defaultConfig.minSdk = 35
        }
    }
    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}

tasks.register("checkSpike") {
    dependsOn(":app:checkLibraries", ":seam:testDebugUnitTest", ":server:test", ":app:assembleWebviewDebug",
        ":app:lintWebviewDebug", ":webview:lintDebug", ":seam:lintDebug", ":eye:assembleDebug", ":eye:lintDebug", ":feel:assembleDebug", ":feel:lintDebug")
}
